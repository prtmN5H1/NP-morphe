package app.morphe.manager.domain.repository

import android.app.Application
import android.content.pm.PackageInfo
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import app.morphe.manager.domain.installer.InstallerFileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

enum class ApkDownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED }

data class ApkDownloadRecord(
    val id: String,
    val fileName: String,
    val filePath: String,
    val packageName: String?,
    val versionName: String?,
    val sourceUrl: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val status: ApkDownloadStatus,
    val timestamp: Long,
    val userAgent: String,
    val cookie: String?,
    val referer: String?,
    val error: String? = null,
    val bytesPerSecond: Long = 0L,
    val appLabel: String? = null,
    val versionCode: Long? = null,
    val appIconPath: String? = null
)

/** Application-scoped private APK vault and resumable, three-slot HTTP downloader. */
class ApkDownloadManager(
    private val app: Application,
    private val client: OkHttpClient
) {
    private val root = File(app.filesDir, "downloaded_apks").apply { mkdirs() }
    private val legacyBaseApkRoot = File(app.filesDir, "downloaded_base_apks")
    private val metadataFile = File(root, "downloads.json")
    private val gate = Any()
    private val slots = Semaphore(3)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, okhttp3.Call>()
    private val pausing = ConcurrentHashMap<String, AtomicBoolean>()
    private val _downloads = MutableStateFlow(readAndReconcile())
    val downloads: StateFlow<List<ApkDownloadRecord>> = _downloads.asStateFlow()

    init {
        publish(_downloads.value)
        cleanStaleInstallerCache()
    }

    fun enqueue(
        url: String,
        fileName: String,
        packageName: String? = null,
        versionName: String? = null,
        userAgent: String,
        cookie: String? = null,
        referer: String? = null,
        id: String = UUID.randomUUID().toString()
    ): String {
        val name = safeName(fileName)
        val uniqueName = uniqueDownloadName(name, id)
        val record = ApkDownloadRecord(
            id, uniqueName, File(root, uniqueName).absolutePath, packageName, versionName, url,
            0L, -1L, ApkDownloadStatus.QUEUED, System.currentTimeMillis(), userAgent, cookie, referer
        )
        synchronized(gate) { publish(_downloads.value + record) }
        launch(record)
        return id
    }

    fun pause(id: String) {
        pausing[id]?.set(true)
        update(id) { it.copy(status = ApkDownloadStatus.PAUSED) }
        calls[id]?.cancel()
        jobs[id]?.cancel()
    }

    fun resume(id: String) {
        val record = _downloads.value.firstOrNull { it.id == id } ?: return
        if (record.status !in setOf(ApkDownloadStatus.PAUSED, ApkDownloadStatus.FAILED)) return
        val queued = record.copy(status = ApkDownloadStatus.QUEUED, error = null)
        update(id) { queued }
        val previous = jobs[id]
        scope.launch {
            previous?.join()
            if (_downloads.value.any { it.id == id && it.status == ApkDownloadStatus.QUEUED }) launch(queued)
        }
    }

    fun retry(id: String) = resume(id)

    fun cancel(id: String, deleteFile: Boolean = true) {
        pausing.remove(id)
        calls[id]?.cancel()
        val job = jobs[id]
        if (deleteFile) job?.invokeOnCompletion { File(root, "$id.part").delete() }
        job?.cancel()
        val record = _downloads.value.firstOrNull { it.id == id } ?: return
        File(root, "$id.part").delete()
        if (deleteFile) File(record.filePath).delete()
        if (deleteFile) record.appIconPath?.let { File(it).delete() }
        synchronized(gate) { publish(_downloads.value.filterNot { it.id == id }) }
    }

    fun delete(id: String) {
        val fileName = _downloads.value.firstOrNull { it.id == id }?.fileName
        cancel(id, deleteFile = true)
        fileName?.let { removeInstallerCopies(setOf(it)) }
    }

    fun deleteByPath(path: String) {
        val target = runCatching { File(path).canonicalPath }.getOrNull() ?: return
        val record = _downloads.value.firstOrNull { runCatching { File(it.filePath).canonicalPath == target }.getOrDefault(false) }
        if (record != null) delete(record.id) else {
            val allowedRoots = listOf(root, legacyBaseApkRoot).mapNotNull { runCatching { it.canonicalPath + File.separator }.getOrNull() }
            File(target).takeIf { file -> allowedRoots.any { allowedRoot -> file.canonicalPath.startsWith(allowedRoot) } }?.delete()
        }
    }

    fun clearCompleted() {
        val completed = _downloads.value.filter { it.status == ApkDownloadStatus.COMPLETED }
        completed.forEach { delete(it.id) }
        removeOrphanedPartFiles()
    }

    fun clearAll() {
        val fileNames = _downloads.value.map { it.fileName }.toSet()
        _downloads.value.toList().forEach { cancel(it.id, deleteFile = true) }
        root.listFiles().orEmpty().filterNot { it == metadataFile }.forEach { it.deleteRecursively() }
        removeInstallerCopies(fileNames)
        removeOrphanedPartFiles()
        synchronized(gate) { publish(emptyList()) }
    }

    fun completedForPackage(packageName: String): List<ApkDownloadRecord> =
        _downloads.value.filter { it.status == ApkDownloadStatus.COMPLETED && it.packageName == packageName && File(it.filePath).isFile }

    fun deleteCompletedForPackage(packageName: String) {
        completedForPackage(packageName).forEach { delete(it.id) }
    }

    fun completedBytes(): Long {
        removeOrphanedPartFiles()
        return _downloads.value
            .filter { it.status == ApkDownloadStatus.COMPLETED }
            .sumOf { File(it.filePath).takeIf(File::isFile)?.length() ?: 0L }
    }

    private fun removeOrphanedPartFiles() {
        val retained = _downloads.value.filter { it.status != ApkDownloadStatus.COMPLETED }.mapTo(mutableSetOf()) { "${it.id}.part" }
        root.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".part") && it.name !in retained }.forEach { it.delete() }
    }

    private fun removeInstallerCopies(fileNames: Set<String>) {
        if (fileNames.isEmpty()) return
        val shareDirectory = File(app.cacheDir, InstallerFileProvider.SHARE_DIR)
        shareDirectory.listFiles().orEmpty().filter { it.name in fileNames }.forEach { it.delete() }
    }

    private fun cleanStaleInstallerCache() {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        File(app.cacheDir, InstallerFileProvider.SHARE_DIR).listFiles().orEmpty()
            .filter { it.isFile && it.lastModified() < cutoff }
            .forEach { it.delete() }
    }

    fun activeCount(): Int = _downloads.value.count {
        it.status == ApkDownloadStatus.QUEUED || it.status == ApkDownloadStatus.DOWNLOADING
    }

    private fun launch(record: ApkDownloadRecord) {
        if (jobs[record.id]?.isActive == true) return
        pausing[record.id] = AtomicBoolean(false)
        jobs[record.id] = scope.launch {
            try {
                slots.withPermit { download(record) }
            } catch (cancelled: CancellationException) {
                if (pausing[record.id]?.get() == true) {
                    if (_downloads.value.any { it.id == record.id && it.status != ApkDownloadStatus.QUEUED }) {
                        update(record.id) { old -> old.copy(status = ApkDownloadStatus.PAUSED, error = null) }
                    }
                } else if (_downloads.value.any { it.id == record.id }) {
                    update(record.id) { old -> old.copy(status = ApkDownloadStatus.FAILED, error = "Download cancelled") }
                }
            } catch (error: Exception) {
                if (pausing[record.id]?.get() == true && !coroutineContext.isActive) {
                    if (_downloads.value.any { it.id == record.id && it.status != ApkDownloadStatus.QUEUED }) {
                        update(record.id) { old -> old.copy(status = ApkDownloadStatus.PAUSED, error = null) }
                    }
                } else {
                    update(record.id) { old -> old.copy(status = ApkDownloadStatus.FAILED, error = error.message ?: "Download failed") }
                }
            } finally {
                calls.remove(record.id)
                jobs.remove(record.id)
                pausing.remove(record.id)
                if (_downloads.value.none { it.id == record.id }) File(root, "${record.id}.part").delete()
            }
        }
    }

    private suspend fun download(initial: ApkDownloadRecord) {
        val part = File(root, "${initial.id}.part")
        var offset = part.length()
        val builder = Request.Builder().url(initial.sourceUrl).get()
            .header("User-Agent", initial.userAgent)
            .header("Accept", "*/*")
        initial.cookie?.takeIf(String::isNotBlank)?.let { builder.header("Cookie", it) }
        initial.referer?.takeIf(String::isNotBlank)?.let { builder.header("Referer", it) }
        if (offset > 0L) builder.header("Range", "bytes=$offset-")
        val call = client.newCall(builder.build())
        calls[initial.id] = call
        update(initial.id) { it.copy(status = ApkDownloadStatus.DOWNLOADING, downloadedBytes = offset) }
        call.execute().use { response ->
            coroutineContext.ensureActive()
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body ?: error("The server returned no file")
            if (body.contentType()?.subtype?.contains("html", ignoreCase = true) == true) {
                error("The server returned a web page instead of an APK")
            }
            val append = offset > 0L && response.code == 206
            if (!append) {
                offset = 0L
                part.delete()
            }
            val bodyLength = body.contentLength()
            val total = if (append) {
                response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                    ?: (offset + bodyLength).takeIf { bodyLength >= 0L } ?: -1L
            } else bodyLength
            val disposition = response.header("Content-Disposition").orEmpty()
            val downloadedName = contentName(disposition) ?: Uri.parse(response.request.url.toString()).lastPathSegment
            val finalName = uniqueDownloadName(
                safeName(downloadedName?.takeIf(String::isNotBlank) ?: initial.fileName),
                initial.id
            )
            val destination = File(root, finalName)
            var count = offset
            var lastAt = System.nanoTime()
            var lastCount = count
            body.byteStream().use { input ->
                FileOutputStream(part, append).buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 16)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        count += read
                        val now = System.nanoTime()
                        if (now - lastAt >= 350_000_000L) {
                            val speed = ((count - lastCount) * 1_000_000_000L / (now - lastAt)).coerceAtLeast(0L)
                            update(initial.id) { it.copy(fileName = finalName, filePath = destination.absolutePath, downloadedBytes = count, totalBytes = total, bytesPerSecond = speed, status = ApkDownloadStatus.DOWNLOADING) }
                            lastAt = now
                            lastCount = count
                        }
                    }
                }
            }
            coroutineContext.ensureActive()
            if (count <= 0L) error("The downloaded file is empty")
            if (!part.hasZipHeader()) error("The downloaded file is not a valid APK or Android app bundle")
            if (!part.renameTo(destination)) error("Could not save the downloaded file")
            val packageMetadata = inspectDownloadedPackage(destination, initial.id)
            update(initial.id) {
                it.copy(fileName = finalName, filePath = destination.absolutePath, downloadedBytes = count,
                    totalBytes = if (total > 0L) total else count, status = ApkDownloadStatus.COMPLETED,
                    error = null, bytesPerSecond = 0L,
                    packageName = it.packageName ?: packageMetadata.packageName,
                    versionName = it.versionName ?: packageMetadata.versionName,
                    appLabel = packageMetadata.appLabel,
                    versionCode = packageMetadata.versionCode,
                    appIconPath = packageMetadata.appIconPath)
            }
        }
    }

    private data class PackageMetadata(
        val packageName: String? = null,
        val versionName: String? = null,
        val versionCode: Long? = null,
        val appLabel: String? = null,
        val appIconPath: String? = null
    )

    private fun inspectDownloadedPackage(file: File, id: String): PackageMetadata {
        var packageName: String? = null
        var versionName: String? = null
        var versionCode: Long? = null
        var appLabel: String? = null
        var apkFile = file
        var extractedBase: File? = null
        val extension = file.extension.lowercase()
        if (extension in setOf("apkm", "apks", "xapk")) {
            runCatching {
                ZipFile(file).use { zip ->
                    val entries = zip.entries().asSequence().toList()
                    val metadataEntry = entries.firstOrNull {
                        it.name.substringAfterLast('/').lowercase() in setOf("info.json", "manifest.json")
                    }
                    metadataEntry?.let { entry ->
                        val json = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                        runCatching { org.json.JSONObject(json) }.getOrNull()?.let { root ->
                            packageName = root.findString("packageName", "package_name", "package", "applicationId")
                            versionName = root.findString("versionName", "version_name", "version")
                            versionCode = root.findString("versionCode", "version_code")?.toLongOrNull()
                            appLabel = root.findString("appName", "app_name", "appLabel", "name", "title")
                        }
                    }
                    val baseEntry = entries.firstOrNull { it.name.substringAfterLast('/').equals("base.apk", true) }
                    if (baseEntry != null && baseEntry.size in 1..(512L * 1024L * 1024L)) {
                        val temp = File(app.cacheDir, "download-base-$id.apk")
                        zip.getInputStream(baseEntry).use { input ->
                            temp.outputStream().use { output -> input.copyTo(output) }
                        }
                        extractedBase = temp
                        apkFile = temp
                    }
                }
            }
        }
        val archiveInfo = packageInfo(apkFile)
        archiveInfo?.let { info ->
            packageName = packageName ?: info.packageName
            versionName = versionName ?: info.versionName
            versionCode = versionCode ?: runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            }.getOrNull()
            val applicationInfo = info.applicationInfo
            if (applicationInfo != null) {
                applicationInfo.sourceDir = apkFile.absolutePath
                applicationInfo.publicSourceDir = apkFile.absolutePath
                appLabel = appLabel ?: runCatching { app.packageManager.getApplicationLabel(applicationInfo).toString() }.getOrNull()
                val iconPath = runCatching {
                    val drawable = app.packageManager.getApplicationIcon(applicationInfo)
                    saveIcon(drawable, id)
                }.getOrNull()
                extractedBase?.delete()
                return PackageMetadata(packageName, versionName, versionCode, appLabel, iconPath)
            }
        }
        extractedBase?.delete()
        if (packageName.isNullOrBlank()) {
            packageName = Regex("(?i)([a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*){1,})")
                .find(file.nameWithoutExtension)?.groupValues?.getOrNull(1)
        }
        return PackageMetadata(packageName, versionName, versionCode, appLabel, null)
    }

    @Suppress("DEPRECATION")
    private fun packageInfo(file: File): PackageInfo? =
        runCatching { app.packageManager.getPackageArchiveInfo(file.absolutePath, 0) }.getOrNull()

    private fun saveIcon(drawable: Drawable, id: String): String? = runCatching {
        val width = drawable.intrinsicWidth.coerceIn(1, 256)
        val height = drawable.intrinsicHeight.coerceIn(1, 256)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
        val iconDirectory = File(root, "icons").apply { mkdirs() }
        val iconFile = File(iconDirectory, "$id.png")
        iconFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        iconFile.absolutePath
    }.getOrNull()

    private fun org.json.JSONObject.findString(vararg names: String): String? {
        val target = names.map { it.lowercase().replace("_", "") }.toSet()
        keys().forEach { key ->
            val value = opt(key)
            if (key.lowercase().replace("_", "") in target && value is String && value.isNotBlank()) return value
            if (key.lowercase().replace("_", "") in target && value is Number) return value.toLong().toString()
            if (value is org.json.JSONObject) value.findString(*names)?.let { return it }
            if (value is org.json.JSONArray) {
                for (index in 0 until value.length()) {
                    val child = value.opt(index)
                    if (child is org.json.JSONObject) child.findString(*names)?.let { return it }
                }
            }
        }
        return null
    }

    private fun update(id: String, transform: (ApkDownloadRecord) -> ApkDownloadRecord) {
        synchronized(gate) {
            publish(_downloads.value.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun publish(records: List<ApkDownloadRecord>) {
        _downloads.value = records.sortedByDescending(ApkDownloadRecord::timestamp)
        runCatching { metadataFile.writeText(JSONArray().apply { _downloads.value.forEach { put(it.toJson()) } }.toString()) }
    }

    private fun readAndReconcile(): List<ApkDownloadRecord> = runCatching {
        val array = JSONArray(metadataFile.takeIf(File::isFile)?.readText().orEmpty())
        val records = (0 until array.length()).mapNotNull { index ->
            val json = array.optJSONObject(index) ?: return@mapNotNull null
            val record = json.toRecord() ?: return@mapNotNull null
            val file = File(record.filePath)
            if (!file.canonicalPath.startsWith(root.canonicalPath + File.separator)) return@mapNotNull null
            val allowedIconRoot = File(root, "icons").canonicalPath + File.separator
            val safeIconPath = record.appIconPath?.takeIf { path ->
                runCatching { File(path).canonicalPath.startsWith(allowedIconRoot) && File(path).isFile }.getOrDefault(false)
            }
            val partial = File(root, "${record.id}.part")
            when {
                record.status == ApkDownloadStatus.COMPLETED && !file.isFile -> null
                record.status in setOf(ApkDownloadStatus.DOWNLOADING, ApkDownloadStatus.QUEUED) -> record.copy(
                    status = ApkDownloadStatus.PAUSED,
                    downloadedBytes = partial.length(),
                    error = null,
                    appIconPath = safeIconPath
                )
                else -> record.copy(appIconPath = safeIconPath)
            }
        }
        val retainedFiles = records.filter { it.status == ApkDownloadStatus.COMPLETED }.map { File(it.filePath).canonicalPath }.toSet()
        val retainedIcons = records.mapNotNull { it.appIconPath?.let { path -> runCatching { File(path).canonicalPath }.getOrNull() } }.toSet()
        val retainedPartIds = records.filter { it.status != ApkDownloadStatus.COMPLETED }.map(ApkDownloadRecord::id).toSet()
        root.listFiles().orEmpty().filter { it != metadataFile }.forEach { file ->
            val keepCompleted = file.isFile && file.canonicalPath in retainedFiles
            val keepPartial = file.isFile && file.name.endsWith(".part") && file.name.removeSuffix(".part") in retainedPartIds
            val keepIcon = file.isFile && file.canonicalPath in retainedIcons
            val keepIconDirectory = file.isDirectory && file.name == "icons" && file.listFiles().orEmpty().any { it.canonicalPath in retainedIcons }
            if (!keepCompleted && !keepPartial && !keepIcon && !keepIconDirectory) file.deleteRecursively()
        }
        records
    }.getOrDefault(emptyList())

    private fun ApkDownloadRecord.toJson() = JSONObject().apply {
        put("id", id); put("fileName", fileName); put("filePath", filePath); put("packageName", packageName)
        put("versionName", versionName); put("sourceUrl", sourceUrl); put("downloadedBytes", downloadedBytes)
        put("totalBytes", totalBytes); put("status", status.name); put("timestamp", timestamp)
        put("userAgent", userAgent); put("cookie", cookie); put("referer", referer); put("error", error)
        put("bytesPerSecond", bytesPerSecond)
        put("appLabel", appLabel); put("versionCode", versionCode); put("appIconPath", appIconPath)
    }

    private fun JSONObject.toRecord(): ApkDownloadRecord? = runCatching {
        ApkDownloadRecord(
            getString("id"), getString("fileName"), getString("filePath"), optString("packageName").takeIf(String::isNotBlank),
            optString("versionName").takeIf(String::isNotBlank), getString("sourceUrl"), optLong("downloadedBytes"),
            optLong("totalBytes", -1L), ApkDownloadStatus.valueOf(getString("status")), optLong("timestamp"),
            optString("userAgent"), optString("cookie").takeIf(String::isNotBlank), optString("referer").takeIf(String::isNotBlank),
            optString("error").takeIf(String::isNotBlank), optLong("bytesPerSecond"),
            optString("appLabel").takeIf(String::isNotBlank), optLong("versionCode").takeIf { has("versionCode") },
            optString("appIconPath").takeIf(String::isNotBlank)
        )
    }.getOrNull()

    private fun contentName(disposition: String): String? =
            Regex("filename\\*?=(?:UTF-8''|\\\")?([^;\\\"]+)", RegexOption.IGNORE_CASE)
            .find(disposition)?.groupValues?.getOrNull(1)?.trim()?.let { Uri.decode(it) }

    private fun safeName(value: String): String {
        val clean = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().take(140)
        return clean.takeIf(String::isNotBlank) ?: "download.apk"
    }

    private fun uniqueDownloadName(name: String, id: String): String {
        val extension = name.substringAfterLast('.', "").takeIf(String::isNotBlank)?.let { ".$it" }.orEmpty()
        val stem = if (extension.isBlank()) name else name.removeSuffix(extension)
        return safeName("$stem-${id.take(8)}$extension")
    }

    private fun File.hasZipHeader(): Boolean = runCatching {
        inputStream().use { input ->
            input.read() == 0x50 && input.read() == 0x4B && input.read() in setOf(0x03, 0x05, 0x07)
        }
    }.getOrDefault(false)
}
