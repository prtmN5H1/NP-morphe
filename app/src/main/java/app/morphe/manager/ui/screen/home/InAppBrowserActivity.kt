/*
 * Copyright 2026 Morphe.
 */
package app.morphe.manager.ui.screen.home

import androidx.compose.material.icons.rounded.BookmarkBorder
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import app.morphe.manager.R
import app.morphe.manager.domain.installer.InstallerFileProvider
import app.morphe.manager.domain.manager.APK_BROWSER_APP_DEFAULT_URL_SEPARATOR
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.ApkDownloadManager
import app.morphe.manager.domain.repository.ApkDownloadStatus
import app.morphe.manager.domain.repository.BrowserBookmark
import app.morphe.manager.domain.repository.BrowserDataRepository
import app.morphe.manager.domain.repository.BrowserDataSnapshot
import app.morphe.manager.domain.repository.BrowserHistoryEntry
import app.morphe.manager.domain.repository.BrowserUserScript
import app.morphe.manager.domain.repository.UserScriptRunAt
import app.morphe.manager.service.ApkDownloadService
import app.morphe.manager.ui.theme.ManagerTheme
import app.morphe.manager.ui.theme.Theme
import app.morphe.manager.ui.theme.ThemeStyle
import app.morphe.manager.ui.theme.ThemeTraits
import app.morphe.manager.ui.theme.resolveThemeStyle
import app.morphe.manager.util.APK_BROWSER_DEFAULT_URL
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DownloadedBaseApk(val file: File, val requestedVersion: String?, val sourceUrl: String?)
private enum class NpwebPage { HOME, BROWSER, TABS, BOOKMARKS, HISTORY, SCRIPTS }
private class NpwebTab(val id: String, val webView: WebView) {
    var title by mutableStateOf("")
    var url by mutableStateOf("about:blank")
    var favicon by mutableStateOf<Bitmap?>(null)
}

/** NPweb: a Compose-owned browser shell around Android System WebView. */
class InAppBrowserActivity : ComponentActivity() {
    private val preferences: PreferencesManager by inject()
    private val downloadManager: ApkDownloadManager by inject()
    private val browserData: BrowserDataRepository by inject()
    private val tabs = mutableStateListOf<NpwebTab>()
    private val downloadsInProgress = mutableStateListOf<String>()
    private var downloadJob: Job? = null
    private var activeDownloadId: String? = null
    private var webHost: FrameLayout? = null
    private var webView: WebView? = null
    private var activeTabId by mutableStateOf<String?>(null)
    private var page by mutableStateOf(NpwebPage.HOME)
    private var address by mutableStateOf("")
    private var editor by mutableStateOf(TextFieldValue(""))
    private var editingAddress by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var progress by mutableIntStateOf(0)
    private var pulling by mutableFloatStateOf(0f)
    private var refreshing by mutableStateOf(false)
    private var toolbarHidden by mutableStateOf(false)
    private var toolbarPosition by mutableStateOf("BOTTOM")
    private var showUrlBar by mutableStateOf(true)
    private var showTabStrip by mutableStateOf(true)
    private var showNavigationBar by mutableStateOf(true)
    private var autoHide by mutableStateOf(false)
    private var pullToRefresh by mutableStateOf(true)
    private var desktop by mutableStateOf(false)
    private var userAgentMode by mutableStateOf("MOBILE")
    private var customUserAgent by mutableStateOf("")
    private var startupPage by mutableStateOf("DEFAULT_APK")
    private var customHomepage by mutableStateOf("")
    private var startupUrl = ""
    private var packageName: String? = null
    private var appName: String? = null
    private var requestedVersion: String? = null
    private var returnOnDownload = false
    private var safePreviousUrl: String? = null
    private var recoveringCacheMiss = false
    private lateinit var mobileUserAgent: String
    private val downloadUrls = linkedSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        packageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        appName = intent.getStringExtra(EXTRA_APP_NAME)
        requestedVersion = intent.getStringExtra(EXTRA_REQUESTED_VERSION)
        returnOnDownload = intent.getBooleanExtra(EXTRA_RETURN_ON_DOWNLOAD, false)

        setContent {
            val theme by preferences.theme.getAsState()
            val style by preferences.themeStyle.getAsState()
            val pureBlack by preferences.pureBlackTheme.getAsState()
            val colorAccents by preferences.colorAccents.getAsState()
            val outlines by preferences.outlines.getAsState()
            val blur by preferences.blur.getAsState()
            val accent by preferences.customAccentColor.getAsState()
            val themeColor by preferences.customThemeColor.getAsState()
            val dark = when (theme) {
                Theme.LIGHT -> false
                Theme.DARK -> true
                Theme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            val resolved = resolveThemeStyle(style, android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S)
            ManagerTheme(
                darkTheme = dark,
                dynamicColor = resolved == ThemeStyle.MATERIAL_YOU,
                pureBlackTheme = pureBlack,
                traits = ThemeTraits(monochrome = resolved == ThemeStyle.MONOCHROME, colorAccents = colorAccents, outlines = outlines, blur = blur),
                accentColorHex = accent.takeUnless(String::isBlank),
                themeColorHex = themeColor.takeUnless(String::isBlank)
            ) { NpwebRoot() }
        }

        lifecycleScope.launch {
            readSettings()
            val appDefault = packageName?.let { findAppDefaultUrl(preferences.apkBrowserAppDefaultUrls.get(), it) }
            val defaultUrl = appDefault ?: preferences.apkBrowserDefaultUrl.get().takeIf(String::isNotBlank)
            val supplied = intent.getStringExtra(EXTRA_INITIAL_URL).orEmpty().takeIf(::isHttpAddress)
            val builtIn = normalizeBrowserAddress(expandBrowserTemplate(APK_BROWSER_DEFAULT_URL, appName, packageName, requestedVersion))
            startupUrl = resolveStartupUrl(defaultUrl ?: supplied ?: builtIn)
            if (startupPage == "HOME") page = NpwebPage.HOME else addTab(startupUrl)
            downloadJob = lifecycleScope.launch {
                downloadManager.downloads.collect { records ->
                    val tracked = records.filter { it.id in downloadsInProgress }
                    tracked.filter { it.status == ApkDownloadStatus.FAILED }.forEach { record ->
                        downloadsInProgress.remove(record.id)
                        Toast.makeText(this@InAppBrowserActivity, record.error ?: getString(R.string.npmorphe_browser_download_failed), Toast.LENGTH_LONG).show()
                    }
                    tracked.filter { it.status == ApkDownloadStatus.COMPLETED }.forEach { record ->
                        downloadsInProgress.remove(record.id)
                        val file = File(record.filePath)
                        rememberDownloadedBase(file, record.sourceUrl)
                        if (returnOnDownload && !isFinishing && !isDestroyed) {
                            setResult(RESULT_OK, Intent().apply {
                                putExtra(EXTRA_RESULT_URI, InstallerFileProvider.getUriForFile(this@InAppBrowserActivity, file).toString())
                                putExtra(EXTRA_RESULT_FILE_PATH, file.absolutePath)
                                putExtra(EXTRA_RESULT_URL, record.sourceUrl)
                                putExtra(EXTRA_RESULT_DOWNLOAD_ID, NO_DOWNLOAD_MANAGER_ID)
                                putExtra(EXTRA_RESULT_PERMANENT, false)
                            })
                            finish()
                        } else Toast.makeText(this@InAppBrowserActivity, R.string.npmorphe_downloaded_apk_saved, Toast.LENGTH_SHORT).show()
                    }
                    activeDownloadId = downloadsInProgress.lastOrNull()
                }
            }
        }
    }

    private suspend fun readSettings() {
        toolbarPosition = preferences.browserToolbarPosition.get().ifBlank { "BOTTOM" }
        showUrlBar = preferences.browserShowUrlBar.get()
        showTabStrip = preferences.browserShowTabStrip.get()
        showNavigationBar = preferences.browserShowNavigationBar.get()
        autoHide = preferences.browserAutoHideToolbar.get()
        pullToRefresh = preferences.browserPullToRefresh.get()
        userAgentMode = preferences.browserUserAgentMode.get()
        customUserAgent = preferences.browserCustomUserAgent.get()
        desktop = preferences.browserDesktopModeDefault.get() || userAgentMode == "DESKTOP"
        startupPage = preferences.browserStartupPage.get()
        customHomepage = preferences.browserCustomHomepage.get()
    }

    private fun resolveStartupUrl(fallback: String): String = when (startupPage) {
        "HOME", "BLANK" -> "about:blank"
        "LAST_VISITED" -> browserData.lastVisitedUrl()?.takeIf(::isHttpAddress) ?: fallback
        "CUSTOM" -> customHomepage.takeIf(::isHttpAddress)?.let(::normalizeBrowserAddress) ?: fallback
        else -> normalizeBrowserAddress(fallback)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || isDestroyed) return
        val sessionPreferences = getSharedPreferences(SESSION_PREFERENCES, Context.MODE_PRIVATE)
        if (sessionPreferences.getBoolean(CLEAR_TABS_ON_RESUME, false)) {
            sessionPreferences.edit().remove(CLEAR_TABS_ON_RESUME).apply()
            closeAllTabs()
        }
        if (tabs.isEmpty()) return
        lifecycleScope.launch {
            val oldMode = userAgentMode
            val oldDesktop = desktop
            readSettings()
            if (oldMode != userAgentMode || oldDesktop != desktop) tabs.forEach {
                setUserAgent(it.webView)
                it.webView.url?.let { url -> it.webView.loadUrl(stripMobileHost(url, desktop)) }
            }
            if (!autoHide) toolbarHidden = false
        }
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
    @Composable
    private fun NpwebRoot() {
        val data by browserData.state.collectAsState()
        val tabSnapshot = tabs.toList()
        val active = tabSnapshot.firstOrNull { it.id == activeTabId }
        val quickActions by preferences.browserQuickActions.getAsState()
        val quickOrder by preferences.browserQuickActionOrder.getAsState()
        val context = LocalContext.current
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val scope = rememberCoroutineScope()
        var menu by rememberSaveable { mutableStateOf(false) }
        var clearDialog by remember { mutableStateOf(false) }
        var clearHistory by remember { mutableStateOf(true) }
        var clearCookies by remember { mutableStateOf(true) }
        var clearCache by remember { mutableStateOf(true) }
        var clearStorage by remember { mutableStateOf(true) }
        var clearTabs by remember { mutableStateOf(false) }
        var tabSelection by remember { mutableStateOf<Set<String>>(emptySet()) }
        var historySelection by remember { mutableStateOf<Set<String>>(emptySet()) }
        var bookmarkSelection by remember { mutableStateOf<Set<String>>(emptySet()) }
        var historyQuery by rememberSaveable { mutableStateOf("") }
        var folderId by rememberSaveable { mutableStateOf<String?>(null) }
        var bookmarkDialog by remember { mutableStateOf(false) }
        var folderDialog by remember { mutableStateOf(false) }
        var folderPicker by remember { mutableStateOf(false) }
        var editingBookmark by remember { mutableStateOf<BrowserBookmark?>(null) }
        var bookmarkTitle by remember { mutableStateOf("") }
        var bookmarkUrl by remember { mutableStateOf("") }
        var bookmarkParent by remember { mutableStateOf<String?>(null) }
        var folderName by remember { mutableStateOf("") }
        var scriptDialog by remember { mutableStateOf(false) }
        var scriptId by remember { mutableStateOf<String?>(null) }
        var scriptSource by remember { mutableStateOf("") }
        var scriptUrl by remember { mutableStateOf("") }
        val scriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("Unable to read script")
            }.onSuccess { browserData.addUserScript(it, uri.lastPathSegment.orEmpty()) }
                .onFailure { Toast.makeText(context, it.message ?: "Could not import userscript", Toast.LENGTH_LONG).show() }
        }
        val statusBarColor = MaterialTheme.colorScheme.background.toArgb()
        val navigationBarColor = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
        val lightStatusBar = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect {
            window.statusBarColor = statusBarColor
            window.navigationBarColor = navigationBarColor
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = lightStatusBar
        }
        BackHandler(enabled = !menu && (page != NpwebPage.HOME || active?.webView?.canGoBack() == true)) {
            when {
                page == NpwebPage.BROWSER && active?.webView?.canGoBack() == true -> active.webView.goBack()
                page != NpwebPage.HOME -> page = NpwebPage.HOME
                else -> finish()
            }
        }

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            AndroidView(
                factory = { ctx -> FrameLayout(ctx).also { webHost = it } },
                modifier = Modifier.fillMaxSize().zIndex(-1f),
                update = { host ->
                    webHost = host
                    host.visibility = if (page == NpwebPage.BROWSER) View.VISIBLE else View.INVISIBLE
                    val live = tabSnapshot.map { it.webView }.toSet()
                    for (i in host.childCount - 1 downTo 0) if (host.getChildAt(i) !in live) host.removeViewAt(i)
                    tabSnapshot.forEach { tab ->
                        if (tab.webView.parent !== host) {
                            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
                            host.addView(tab.webView, FrameLayout.LayoutParams(-1, -1))
                        }
                        tab.webView.visibility = if (tab.id == activeTabId && page == NpwebPage.BROWSER) View.VISIBLE else View.GONE
                    }
                }
            )

            if (page == NpwebPage.BROWSER) BrowserChrome(
                active, data, { navigate(it, focusManager, keyboard) },
                { editingAddress = true; editor = TextFieldValue(address, selection = TextRange(0, address.length)) },
                { editor = TextFieldValue("") },
                { if (active?.webView?.canGoBack() == true) active.webView.goBack() else page = NpwebPage.HOME },
                { if (active?.webView?.canGoForward() == true) active.webView.goForward() },
                { if (loading) active?.webView?.stopLoading() else active?.webView?.reload() },
                { page = NpwebPage.HOME }, { page = NpwebPage.TABS }, { menu = true },
                ::toggleBookmark, data.bookmarks.any { !it.isFolder && it.url == address }, editingAddress, editor, { editor = it },
                loading, progress, refreshing || pulling > 0, downloadsInProgress.size, toolbarPosition,
                showUrlBar, showTabStrip, showNavigationBar, toolbarHidden, tabSnapshot, activeTabId, ::switchTab, ::closeTab
            ) else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (page) {
                            NpwebPage.HOME -> HomePage(::openUrl) { navigate(it, focusManager, keyboard) }
                            NpwebPage.TABS -> TabsPage(tabSnapshot, activeTabId, tabSelection,
                            onTap = { id -> if (tabSelection.isEmpty()) switchTab(id) else tabSelection = toggleBrowserSelection(tabSelection, id) },
                                onLong = { tabSelection = tabSelection + it },
                                onNew = ::openNewTab, onClose = ::closeTab, onCloseAll = ::closeAllTabs,
                                onShare = { shareUrls(tabSnapshot.filter { it.id in tabSelection }.map { it.url }) },
                                onCloseSelected = { tabSelection.toList().forEach(::closeTab); tabSelection = emptySet() },
                                onClear = { tabSelection = emptySet() })
                            NpwebPage.BOOKMARKS -> BookmarksPage(data, folderId, bookmarkSelection,
                                onFolder = { folderId = it },
                                onTap = { item ->
                                    if (bookmarkSelection.isNotEmpty()) bookmarkSelection = toggleBrowserSelection(bookmarkSelection, item.id)
                                    else if (item.isFolder) folderId = item.id else openUrl(item.url)
                                },
                                onLong = { bookmarkSelection = bookmarkSelection + it },
                                onAdd = { editingBookmark = null; bookmarkTitle = ""; bookmarkUrl = address; bookmarkParent = folderId; bookmarkDialog = true },
                                onAddFolder = { folderName = ""; folderDialog = true },
                                onEdit = { editingBookmark = it; bookmarkTitle = it.title; bookmarkUrl = it.url; bookmarkParent = it.parentFolderId; bookmarkDialog = true },
                                onDelete = browserData::deleteBookmark,
                                onShare = { shareUrls(data.bookmarks.filter { it.id in bookmarkSelection && !it.isFolder }.map { it.url }) },
                                onDeleteSelected = { bookmarkSelection.toList().forEach(browserData::deleteBookmark); bookmarkSelection = emptySet() })
                            NpwebPage.HISTORY -> HistoryPage(data.history, historyQuery, { historyQuery = it }, historySelection,
                                onTap = { entry -> if (historySelection.isNotEmpty()) historySelection = toggleBrowserSelection(historySelection, entry.id) else openUrl(entry.url) },
                                onLong = { historySelection = historySelection + it },
                                onShare = { shareUrls(data.history.filter { it.id in historySelection }.map { it.url }) },
                                onDelete = { historySelection.forEach(browserData::deleteHistoryEntry); historySelection = emptySet() },
                                onClear = { clearDialog = true })
                            NpwebPage.SCRIPTS -> ScriptsPage(data.userScripts,
                                onAdd = { scriptId = null; scriptSource = ""; scriptUrl = ""; scriptDialog = true },
                                onImport = { scriptPicker.launch(arrayOf("application/javascript", "text/javascript", "text/plain")) },
                                onToggle = browserData::setUserScriptEnabled,
                                onEdit = { scriptId = it.id; scriptSource = it.source; scriptDialog = true },
                                onDelete = browserData::deleteUserScript)
                            NpwebPage.BROWSER -> Unit
                        }
                    }
                    BrowserBottomNavigation(page) { selected ->
                        when (selected) {
                            NpwebPage.HOME -> page = NpwebPage.HOME
                            NpwebPage.TABS -> page = NpwebPage.TABS
                            NpwebPage.BOOKMARKS -> page = NpwebPage.BOOKMARKS
                            else -> startActivity(BrowserSettingsActivity.intent(this@InAppBrowserActivity, address, BrowserSettingsActivity.PAGE_SETTINGS))
                        }
                    }
                }
            }

            if (menu) ModalBottomSheet(onDismissRequest = { menu = false }) {
                BrowserMenu(data, quickActions, quickOrder.split(','), downloadsInProgress.size,
                    data.bookmarks.any { !it.isFolder && it.url == address }) { action ->
                    menu = false
                    when (action) {
                        "new" -> openNewTab()
                        "close" -> closeTab(activeTabId.orEmpty())
                        "bookmark" -> toggleBookmark()
                        "desktop" -> toggleDesktop()
                        "forward" -> webView?.takeIf { it.canGoForward() }?.goForward()
                        "reload" -> webView?.reload()
                        "copy" -> copyLink()
                        "share" -> shareUrls(listOf(address))
                        "save" -> savePage()
                        "default" -> saveDefault()
                        "external" -> openExternal()
                        "downloads" -> startActivity(DownloadedApksActivity.intent(this@InAppBrowserActivity))
                        "bookmarks" -> page = NpwebPage.BOOKMARKS
                        "history" -> page = NpwebPage.HISTORY
                        "scripts" -> page = NpwebPage.SCRIPTS
                        "clear" -> clearDialog = true
                        "settings" -> startActivity(BrowserSettingsActivity.intent(this@InAppBrowserActivity, address, BrowserSettingsActivity.PAGE_SETTINGS))
                    }
                }
            }

            if (bookmarkDialog) AlertDialog(
                onDismissRequest = { bookmarkDialog = false },
                title = { Text(stringResource(if (editingBookmark == null) R.string.npweb_add_bookmark else R.string.npweb_edit_bookmark)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(bookmarkTitle, { bookmarkTitle = it }, label = { Text(stringResource(R.string.npmorphe_browser_bookmark_title)) }, singleLine = true)
                        OutlinedTextField(bookmarkUrl, { bookmarkUrl = it }, label = { Text(stringResource(R.string.npmorphe_browser_bookmark_url)) }, singleLine = true)
                        TextButton(onClick = { folderPicker = true }) {
                            Text(stringResource(R.string.npweb_choose_folder) + ": " + (data.bookmarks.firstOrNull { it.id == bookmarkParent }?.title ?: stringResource(R.string.npweb_root_folder)))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val old = editingBookmark
                        if (old?.isFolder == true) browserData.updateBookmark(old.copy(title = bookmarkTitle, parentFolderId = bookmarkParent))
                        else if (isHttpAddress(bookmarkUrl)) {
                            if (old == null) browserData.addBookmark(bookmarkTitle, bookmarkUrl, parentFolderId = bookmarkParent)
                            else browserData.updateBookmark(old.copy(title = bookmarkTitle, url = bookmarkUrl, parentFolderId = bookmarkParent))
                        }
                        bookmarkDialog = false
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { bookmarkDialog = false }) { Text(stringResource(android.R.string.cancel)) } }
            )

            if (folderDialog) AlertDialog(
                onDismissRequest = { folderDialog = false },
                title = { Text(stringResource(R.string.npweb_add_folder)) },
                text = { OutlinedTextField(folderName, { folderName = it }, label = { Text(stringResource(R.string.npweb_folder_name)) }, singleLine = true) },
                confirmButton = { TextButton(onClick = { browserData.addBookmarkFolder(folderName, folderId); folderDialog = false }) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onClick = { folderDialog = false }) { Text(stringResource(android.R.string.cancel)) } }
            )

            if (folderPicker) AlertDialog(
                onDismissRequest = { folderPicker = false },
                title = { Text(stringResource(R.string.npweb_choose_folder)) },
                text = {
                    LazyColumn(Modifier.height(300.dp)) {
                        item { TextButton(onClick = { bookmarkParent = null; folderPicker = false }) { Text(stringResource(R.string.npweb_root_folder)) } }
                        items(data.bookmarks.filter { it.isFolder && it.id != editingBookmark?.id }, key = { it.id }) { folder ->
                            TextButton(onClick = { bookmarkParent = folder.id; folderPicker = false }) { Text(folder.title) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { folderPicker = false }) { Text(stringResource(R.string.close)) } }
            )

            if (scriptDialog) AlertDialog(
                onDismissRequest = { scriptDialog = false },
                title = { Text(stringResource(R.string.npweb_add_script)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(scriptUrl, { scriptUrl = it }, label = { Text(stringResource(R.string.npweb_script_url)) }, singleLine = true)
                        OutlinedTextField(scriptSource, { scriptSource = it }, label = { Text(stringResource(R.string.npweb_paste_script)) }, minLines = 5)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (scriptUrl.startsWith("http://") || scriptUrl.startsWith("https://")) scope.launch {
                            runCatching { browserData.installUserScript(scriptUrl) }
                                .onFailure { Toast.makeText(context, it.message ?: "Could not install userscript", Toast.LENGTH_LONG).show() }
                            scriptDialog = false
                        } else if (scriptSource.isNotBlank()) runCatching {
                            if (scriptId == null) browserData.addUserScript(scriptSource) else browserData.updateUserScript(scriptId!!, scriptSource)
                        }.onSuccess { scriptDialog = false }
                            .onFailure { Toast.makeText(context, it.message ?: "Invalid userscript", Toast.LENGTH_LONG).show() }
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { scriptDialog = false }) { Text(stringResource(android.R.string.cancel)) } }
            )

            if (clearDialog) AlertDialog(
                onDismissRequest = { clearDialog = false },
                title = { Text(stringResource(R.string.npweb_clear_data)) },
                text = {
                    Column {
                        ClearDataRow(stringResource(R.string.npmorphe_browser_clear_history_data), clearHistory) { clearHistory = it }
                        ClearDataRow(stringResource(R.string.npmorphe_browser_clear_cookies), clearCookies) { clearCookies = it }
                        ClearDataRow(stringResource(R.string.npmorphe_browser_clear_cache), clearCache) { clearCache = it }
                        ClearDataRow(stringResource(R.string.npmorphe_browser_clear_storage), clearStorage) { clearStorage = it }
                        ClearDataRow(stringResource(R.string.npmorphe_browser_clear_tabs), clearTabs) { clearTabs = it }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (clearHistory) browserData.clearHistory()
                        if (clearCookies) { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
                        if (clearCache) tabs.forEach { it.webView.clearCache(true) }
                        if (clearStorage) { WebStorage.getInstance().deleteAllData(); tabs.forEach { it.webView.clearFormData() } }
                        if (clearTabs) closeAllTabs()
                        clearDialog = false
                    }) { Text(stringResource(R.string.npweb_confirm_clear)) }
                },
                dismissButton = { TextButton(onClick = { clearDialog = false }) { Text(stringResource(android.R.string.cancel)) } }
            )
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun BrowserChrome(
        active: NpwebTab?, data: BrowserDataSnapshot, onNavigate: (String) -> Unit, onEdit: () -> Unit,
        onClearAddress: () -> Unit, onBack: () -> Unit, onForward: () -> Unit, onReload: () -> Unit,
        onHome: () -> Unit, onTabs: () -> Unit, onMenu: () -> Unit, onBookmark: () -> Unit,
        bookmarked: Boolean, editing: Boolean, field: TextFieldValue, onField: (TextFieldValue) -> Unit,
        isLoading: Boolean, percent: Int, pull: Boolean, downloadCount: Int, position: String,
        showUrl: Boolean, showTabs: Boolean, showNav: Boolean, hidden: Boolean, tabList: List<NpwebTab>,
        activeId: String?, onSwitch: (String) -> Unit, onClose: (String) -> Unit
    ) {
        val top = position == "TOP"
        Column(Modifier.fillMaxSize()) {
            if (top) {
                AnimatedVisibility(!hidden || editing, enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it }) {
                    BrowserToolbar(active, data, onNavigate, onEdit, onClearAddress, onBack, onForward, onReload, onHome, onTabs, onMenu,
                        onBookmark, bookmarked, editing, field, onField, isLoading, percent, downloadCount, showUrl, showTabs, showNav,
                        tabList, activeId, onSwitch, onClose, Modifier.statusBarsPadding())
                }
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
                if (pull) Box(Modifier.fillMaxWidth().padding(6.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp) }
                AnimatedVisibility(!hidden || editing, enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
                    BrowserToolbar(active, data, onNavigate, onEdit, onClearAddress, onBack, onForward, onReload, onHome, onTabs, onMenu,
                        onBookmark, bookmarked, editing, field, onField, isLoading, percent, downloadCount, showUrl, showTabs, showNav,
                        tabList, activeId, onSwitch, onClose, Modifier.navigationBarsPadding().imePadding())
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun BrowserToolbar(
        active: NpwebTab?, data: BrowserDataSnapshot, navigate: (String) -> Unit, edit: () -> Unit,
        clear: () -> Unit, back: () -> Unit, forward: () -> Unit, reload: () -> Unit, home: () -> Unit,
        showTabsPage: () -> Unit, menu: () -> Unit, bookmark: () -> Unit, bookmarked: Boolean, editing: Boolean,
        field: TextFieldValue, onField: (TextFieldValue) -> Unit, loading: Boolean, progress: Int, downloads: Int,
        showUrl: Boolean, showTabStrip: Boolean, showNav: Boolean, tabs: List<NpwebTab>, activeId: String?,
        switch: (String) -> Unit, close: (String) -> Unit, insets: Modifier
    ) {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)).then(insets)) {
            if (showUrl) Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BrowserIcon(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.npweb_back), back)
                Row(Modifier.weight(1f).height(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!editing && active?.url?.startsWith("https://") == true) Icon(MaterialSymbols.Rounded.Lock, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(field, onField, Modifier.weight(1f).onFocusChanged { if (it.isFocused) edit() }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigate(field.text) }),
                        decorationBox = { inner -> Box { if (field.text.isBlank()) Text(stringResource(R.string.npweb_search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant); inner() } })
                    if (editing) BrowserIcon(MaterialSymbols.Rounded.Close, stringResource(R.string.clear), clear, 40)
                    else BrowserIcon(if (loading) MaterialSymbols.Rounded.Close else MaterialSymbols.Rounded.Refresh, stringResource(R.string.npweb_reload), reload, 40)
                }
                BrowserIcon(if (bookmarked) MaterialSymbols.Rounded.Bookmark else MaterialSymbols.Rounded.BookmarkBorder,
                    stringResource(if (bookmarked) R.string.npweb_bookmarked else R.string.npweb_bookmark), bookmark)
                if (downloads > 0) Box {
                    BrowserIcon(MaterialSymbols.Rounded.Download, stringResource(R.string.npmorphe_downloads_title), onClick = { startActivity(DownloadedApksActivity.intent(this@InAppBrowserActivity)) })
                    Badge(Modifier.align(Alignment.TopEnd)) { Text(downloads.toString()) }
                }
                BrowserIcon(MaterialSymbols.Rounded.More_vert, stringResource(R.string.npmorphe_browser_more_options), menu)
            }
            if (loading && showUrl) LinearProgressIndicator(progress = progress.coerceIn(0, 100) / 100f, Modifier.fillMaxWidth().height(2.dp))
            if (showTabStrip) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                tabs.forEach { tab ->
                    val selected = tab.id == activeId
                    Row(Modifier.width(128.dp).height(36.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .combinedClickable(onClick = { switch(tab.id) }, onLongClick = showTabsPage).padding(start = 7.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Favicon(tab.favicon, 18)
                        Text(tab.title.ifBlank { cleanBrowserAddress(tab.url).ifBlank { getString(R.string.npweb_new_tab) } },
                            Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        IconButton(onClick = { close(tab.id) }, Modifier.size(32.dp)) { Icon(MaterialSymbols.Rounded.Close, stringResource(R.string.npweb_close_tab), Modifier.size(16.dp)) }
                    }
                }
                IconButton(onClick = ::openNewTab, Modifier.size(34.dp)) { Icon(MaterialSymbols.Rounded.Add, stringResource(R.string.npweb_new_tab)) }
            }
            if (showNav) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                ChromeAction(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.npweb_back), back)
                ChromeAction(MaterialSymbols.Rounded.Arrow_forward, stringResource(R.string.npweb_forward), forward)
                ChromeAction(MaterialSymbols.Rounded.Home, stringResource(R.string.npweb_home), home)
                ChromeAction(MaterialSymbols.Rounded.Tab, stringResource(R.string.npweb_tabs) + " " + tabs.size, showTabsPage)
                ChromeAction(MaterialSymbols.Rounded.More_vert, stringResource(R.string.npmorphe_browser_more_options), menu)
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun HomePage(onOpen: (String) -> Unit, onSearch: (String) -> Unit) {
        var query by rememberSaveable { mutableStateOf("") }
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(38.dp))
            Text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now)), fontSize = 60.sp, fontWeight = FontWeight.ExtraLight)
            Text(SimpleDateFormat(getString(R.string.npweb_clock_date_format), Locale.getDefault()).format(Date(now)), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(26.dp))
            Row(Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape).padding(start = 14.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(MaterialSymbols.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                BasicTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onSearch(query) }),
                    decorationBox = { inner -> Box { if (query.isBlank()) Text(stringResource(R.string.npweb_search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant); inner() } })
                Button(onClick = { onSearch(query) }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp)) { Text(stringResource(R.string.npweb_go)) }
            }
            Text(stringResource(R.string.npweb_quick_links), Modifier.align(Alignment.Start).padding(top = 28.dp, bottom = 10.dp),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            val links = listOf(
                "APKMirror" to "https://www.apkmirror.com/", "GitHub" to "https://github.com/",
                "Google" to "https://www.google.com/", "YouTube" to "https://www.youtube.com/",
                "Wikipedia" to "https://www.wikipedia.org/", "Reddit" to "https://www.reddit.com/",
                "Morphe" to "https://morphe-patches.software/", "DuckDuckGo" to "https://duckduckgo.com/"
            )
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                links.chunked(4).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        group.forEach { (label, url) ->
                            Card(Modifier.weight(1f).height(76.dp).combinedClickable(onClick = { onOpen(url) }, onLongClick = { onOpen(url) }),
                                shape = RoundedCornerShape(15.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                                Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Icon(MaterialSymbols.Rounded.Public, null, tint = MaterialTheme.colorScheme.primary)
                                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                        repeat(4 - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
    @Composable
    private fun TabsPage(
        tabList: List<NpwebTab>, activeId: String?, selected: Set<String>, onTap: (String) -> Unit,
        onLong: (String) -> Unit, onNew: () -> Unit, onClose: (String) -> Unit, onCloseAll: () -> Unit,
        onShare: () -> Unit, onCloseSelected: () -> Unit, onClear: () -> Unit
    ) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text(if (selected.isEmpty()) stringResource(R.string.npweb_tabs) else stringResource(R.string.npweb_selected, selected.size)) },
                navigationIcon = { BrowserIcon(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.back), onClick = { page = NpwebPage.BROWSER }) },
                actions = {
                    if (selected.isNotEmpty()) {
                        BrowserIcon(MaterialSymbols.Rounded.Share, stringResource(R.string.npweb_share), onShare)
                        BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_close_tab), onCloseSelected)
                        BrowserIcon(MaterialSymbols.Rounded.Close, stringResource(android.R.string.cancel), onClear)
                    } else {
                        BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_close_all), onCloseAll)
                        BrowserIcon(MaterialSymbols.Rounded.Add, stringResource(R.string.npweb_new_tab), onNew)
                    }
                })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabList, key = { it.id }) { tab ->
                    val isActive = tab.id == activeId
                    Card(Modifier.fillMaxWidth().combinedClickable(
                        onClick = { if (selected.isNotEmpty()) onTap(tab.id) else { switchTab(tab.id); page = NpwebPage.BROWSER } },
                        onLongClick = { onLong(tab.id) }
                    ), shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (isActive || tab.id in selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        colors = CardDefaults.cardColors(containerColor = if (isActive || tab.id in selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selected.isNotEmpty()) Checkbox(tab.id in selected, { onTap(tab.id) }) else Favicon(tab.favicon, 28)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(tab.title.ifBlank { cleanBrowserAddress(tab.url).ifBlank { getString(R.string.npweb_new_tab) } }, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(cleanBrowserAddress(tab.url), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            BrowserIcon(MaterialSymbols.Rounded.Close, stringResource(R.string.npweb_close_tab), onClick = { onClose(tab.id) })
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
    @Composable
    private fun BookmarksPage(
        data: BrowserDataSnapshot, folderId: String?, selected: Set<String>, onFolder: (String?) -> Unit,
        onTap: (BrowserBookmark) -> Unit, onLong: (String) -> Unit, onAdd: () -> Unit, onAddFolder: () -> Unit,
        onEdit: (BrowserBookmark) -> Unit, onDelete: (String) -> Unit, onShare: () -> Unit, onDeleteSelected: () -> Unit
    ) {
        val folder = data.bookmarks.firstOrNull { it.id == folderId && it.isFolder }
        val visible = data.bookmarks.filter { it.parentFolderId == folderId }
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text(folder?.title ?: stringResource(R.string.npweb_saved)) },
                navigationIcon = { BrowserIcon(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.back), onClick = { if (folder != null) onFolder(folder.parentFolderId) else page = NpwebPage.HOME }) },
                actions = {
                    if (selected.isNotEmpty()) {
                        Text(stringResource(R.string.npweb_selected, selected.size))
                        BrowserIcon(MaterialSymbols.Rounded.Share, stringResource(R.string.npweb_share), onShare)
                        BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_delete), onDeleteSelected)
                    } else {
                        BrowserIcon(MaterialSymbols.Rounded.Folder, stringResource(R.string.npweb_add_folder), onAddFolder)
                        BrowserIcon(MaterialSymbols.Rounded.Add, stringResource(R.string.npweb_add_bookmark), onAdd)
                    }
                })
            if (folder != null) TextButton(onClick = { onFolder(folder.parentFolderId) }, Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.npweb_root_folder) + "  /  " + folder.title)
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.id }) { item ->
                    val chosen = item.id in selected
                    Card(Modifier.fillMaxWidth().combinedClickable(onClick = { onTap(item) }, onLongClick = { onLong(item.id) }),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        colors = CardDefaults.cardColors(containerColor = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (item.isFolder) MaterialSymbols.Rounded.Folder else MaterialSymbols.Rounded.Bookmark, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(item.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                if (!item.isFolder) Text(item.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            BrowserIcon(MaterialSymbols.Rounded.Edit, stringResource(R.string.rename), onClick = { onEdit(item) })
                            BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_delete), onClick = { onDelete(item.id) })
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
    @Composable
    private fun HistoryPage(
        records: List<BrowserHistoryEntry>, query: String, onQuery: (String) -> Unit, selected: Set<String>,
        onTap: (BrowserHistoryEntry) -> Unit, onLong: (String) -> Unit, onShare: () -> Unit,
        onDelete: () -> Unit, onClear: () -> Unit
    ) {
        val filtered = records.filter { query.isBlank() || it.title.contains(query, true) || it.url.contains(query, true) }
        val byDate = filtered.groupBy { browserDateHeader(it.visitedAt) }
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text(if (selected.isEmpty()) stringResource(R.string.npmorphe_browser_history_title) else stringResource(R.string.npweb_selected, selected.size)) },
                navigationIcon = { BrowserIcon(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.back), onClick = { page = NpwebPage.BROWSER }) },
                actions = {
                    if (selected.isNotEmpty()) {
                        BrowserIcon(MaterialSymbols.Rounded.Share, stringResource(R.string.npweb_share), onShare)
                        BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_delete), onDelete)
                    } else BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_clear_data), onClear)
                })
            OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, label = { Text(stringResource(R.string.npmorphe_browser_history_search)) })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                byDate.forEach { (date, entries) ->
                    item(key = "date_" + date) { Text(date, Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                    items(entries, key = { it.id }) { entry ->
                        Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onTap(entry) }, onLongClick = { onLong(entry.id) }).padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(MaterialSymbols.Rounded.Public, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(entry.title.ifBlank { cleanBrowserAddress(entry.url) }, maxLines = 1, fontWeight = FontWeight.Medium)
                                Text(entry.url + " · " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(entry.visitedAt)),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            if (entry.id in selected) Checkbox(true, { onLong(entry.id) })
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ScriptsPage(
        scripts: List<BrowserUserScript>, onAdd: () -> Unit, onImport: () -> Unit,
        onToggle: (String, Boolean) -> Unit, onEdit: (BrowserUserScript) -> Unit, onDelete: (String) -> Unit
    ) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(title = { Text(stringResource(R.string.npmorphe_browser_userscripts_title)) },
                navigationIcon = { BrowserIcon(MaterialSymbols.Rounded.Arrow_back, stringResource(R.string.back), onClick = { page = NpwebPage.BROWSER }) },
                actions = {
                    BrowserIcon(MaterialSymbols.Rounded.Download, stringResource(R.string.npmorphe_browser_import_script), onImport)
                    BrowserIcon(MaterialSymbols.Rounded.Add, stringResource(R.string.npweb_add_script), onAdd)
                })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(scripts, key = { it.id }) { script ->
                    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(script.name, fontWeight = FontWeight.SemiBold)
                                Text(script.matches.joinToString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                            Switch(script.enabled, { onToggle(script.id, it) })
                            BrowserIcon(MaterialSymbols.Rounded.Edit, stringResource(R.string.rename), onClick = { onEdit(script) })
                            BrowserIcon(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_delete), onClick = { onDelete(script.id) })
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun BrowserMenu(
        data: BrowserDataSnapshot, quickActions: Set<String>, order: List<String>, downloads: Int,
        bookmarked: Boolean, onAction: (String) -> Unit
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp, bottom = 14.dp).size(width = 32.dp, height = 3.dp)
                .clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceEvenly) {
                order.filter { it in quickActions }.forEach { key ->
                    val symbol = when (key) {
                        "FORWARD" -> MaterialSymbols.Rounded.Arrow_forward
                        "BOOKMARK" -> MaterialSymbols.Rounded.Bookmark
                        "DOWNLOADS" -> MaterialSymbols.Rounded.Download
                        "REFRESH" -> MaterialSymbols.Rounded.Refresh
                        else -> MaterialSymbols.Rounded.Share
                    }
                    BrowserIcon(symbol, key.lowercase().replaceFirstChar(Char::uppercase), onClick = {
                        onAction(when (key) { "BOOKMARK" -> "bookmark"; "DOWNLOADS" -> "downloads"; "REFRESH" -> "reload"; "SHARE" -> "share"; else -> "forward" })
                    })
                }
            }
            MenuGroup(stringResource(R.string.npweb_section_tabs)) {
                MenuAction(MaterialSymbols.Rounded.Add, stringResource(R.string.npweb_new_tab)) { onAction("new") }
                MenuAction(MaterialSymbols.Rounded.Close, stringResource(R.string.npweb_close_tab)) { onAction("close") }
            }
            MenuGroup(stringResource(R.string.npweb_section_page)) {
                MenuAction(if (bookmarked) MaterialSymbols.Rounded.Bookmark else MaterialSymbols.Rounded.BookmarkBorder,
                    stringResource(if (bookmarked) R.string.npweb_bookmarked else R.string.npweb_bookmark)) { onAction("bookmark") }
                ListItem(headlineContent = { Text(stringResource(R.string.npweb_desktop_site)) },
                    leadingContent = { Icon(MaterialSymbols.Rounded.Desktop_windows, null) },
                    trailingContent = { Switch(desktop, { onAction("desktop") }) })
                MenuAction(MaterialSymbols.Rounded.Content_copy, stringResource(R.string.npweb_copy_link)) { onAction("copy") }
                MenuAction(MaterialSymbols.Rounded.Share, stringResource(R.string.npweb_share_page)) { onAction("share") }
                MenuAction(MaterialSymbols.Rounded.Save, stringResource(R.string.npweb_save_page)) { onAction("save") }
                MenuAction(MaterialSymbols.Rounded.Check, stringResource(R.string.npweb_set_default)) { onAction("default") }
                MenuAction(MaterialSymbols.Rounded.Open_in_new, stringResource(R.string.npweb_open_external)) { onAction("external") }
            }
            MenuGroup(stringResource(R.string.npweb_section_tools)) {
                MenuAction(MaterialSymbols.Rounded.Download, stringResource(R.string.npweb_downloads_count, downloads)) { onAction("downloads") }
                MenuAction(MaterialSymbols.Rounded.Bookmark, stringResource(R.string.npmorphe_browser_bookmarks_title)) { onAction("bookmarks") }
                MenuAction(MaterialSymbols.Rounded.History, stringResource(R.string.npweb_history_count, data.history.size)) { onAction("history") }
                MenuAction(MaterialSymbols.Rounded.Extension, stringResource(R.string.npweb_scripts_count, data.userScripts.size)) { onAction("scripts") }
                MenuAction(MaterialSymbols.Rounded.Delete, stringResource(R.string.npweb_clear_data)) { onAction("clear") }
                MenuAction(MaterialSymbols.Rounded.Settings, stringResource(R.string.npweb_settings)) { onAction("settings") }
            }
        }
    }

    @Composable
    private fun MenuGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
            Text(label, Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(content = content)
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun MenuAction(icon: ImageVector, label: String, onClick: () -> Unit) {
        ListItem(headlineContent = { Text(label) }, leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onClick))
    }

    @Composable
    private fun BottomNav(selected: NpwebPage, onSelect: (NpwebPage) -> Unit) {
        NavigationBar(windowInsets = WindowInsets.navigationBars) {
            NavigationBarItem(selected == NpwebPage.HOME, { onSelect(NpwebPage.HOME) }, icon = { Icon(MaterialSymbols.Rounded.Home, null) }, label = { Text(stringResource(R.string.npweb_home)) })
            NavigationBarItem(selected == NpwebPage.TABS, { onSelect(NpwebPage.TABS) }, icon = { Icon(MaterialSymbols.Rounded.Tab, null) }, label = { Text(stringResource(R.string.npweb_tabs)) })
            NavigationBarItem(selected == NpwebPage.BOOKMARKS, { onSelect(NpwebPage.BOOKMARKS) }, icon = { Icon(MaterialSymbols.Rounded.Bookmark, null) }, label = { Text(stringResource(R.string.npweb_saved)) })
            NavigationBarItem(selected == NpwebPage.SCRIPTS || selected == NpwebPage.HISTORY, {
                startActivity(BrowserSettingsActivity.intent(this@InAppBrowserActivity, address, BrowserSettingsActivity.PAGE_SETTINGS))
            }, icon = { Icon(MaterialSymbols.Rounded.Settings, null) }, label = { Text(stringResource(R.string.npweb_settings)) })
        }
    }

    @Composable
    private fun BrowserIcon(icon: ImageVector, label: String, onClick: () -> Unit, target: Int = 48) {
        IconButton(onClick, Modifier.sizeIn(minWidth = target.dp, minHeight = target.dp)) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun ChromeAction(icon: ImageVector, label: String, onClick: () -> Unit) {
        Column(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).combinedClickable(onClick = onClick, onLongClick = onClick).padding(vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), maxLines = 1)
        }
    }

    @Composable
    private fun Favicon(bitmap: Bitmap?, sizeDp: Int) {
        if (bitmap != null) androidx.compose.foundation.Image(bitmap.asImageBitmap(), null, Modifier.size(sizeDp.dp).clip(RoundedCornerShape(4.dp)))
        else Icon(MaterialSymbols.Rounded.Public, null, Modifier.size(sizeDp.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    @Composable
    private fun ClearDataRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onChange(!checked) }, onLongClick = { onChange(!checked) }), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, onChange)
            Text(label)
        }
    }

    private fun addTab(url: String, load: Boolean = true): NpwebTab {
        val view = WebView(this)
        val tab = NpwebTab(UUID.randomUUID().toString(), view)
        configure(tab)
        tabs.add(tab)
        activeTabId = tab.id
        webView = view
        address = url
        editor = TextFieldValue(url)
        page = NpwebPage.BROWSER
        if (load && url.isNotBlank()) view.loadUrl(url)
        return tab
    }

    private fun configure(tab: NpwebTab) {
        val view = tab.webView
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
            if (!::mobileUserAgent.isInitialized) mobileUserAgent = userAgentString.replace("; wv", "", true).replace("Version/4.0 ", "", true)
        }
        setUserAgent(view)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                tab.url = url
                if (view === webView) {
                    if (isHttpAddress(address)) safePreviousUrl = address
                    address = url
                    editor = TextFieldValue(url)
                    editingAddress = false
                    loading = true
                    refreshing = false
                    pulling = 0f
                    hideKeyboard()
                }
                browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_START).forEach { view.evaluateJavascript(it.source, null) }
            }
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                tab.url = url
                tab.title = view.title.orEmpty()
                if (url !in downloadUrls) browserData.recordVisit(url, view.title.orEmpty())
                browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_END).forEach { view.evaluateJavascript(it.source, null) }
                if (view === webView) {
                    address = url
                    editor = TextFieldValue(url)
                    loading = false
                    progress = 100
                    refreshing = false
                    pulling = 0f
                }
            }
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (url != null) {
                    tab.url = url
                    if (view === webView && displayable(url)) {
                        address = url
                        if (!editingAddress) editor = TextFieldValue(url)
                    }
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = handleScheme(request.url)
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handleScheme(Uri.parse(url))
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (browserData.shouldBlockRequest(request.url.toString())) return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                return super.shouldInterceptRequest(view, request)
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                super.onReceivedError(view, request, error)
                val cacheMiss = error.description?.toString()?.contains("ERR_CACHE_MISS", true) == true
                if (!request.isForMainFrame || !cacheMiss || recoveringCacheMiss) return
                recoveringCacheMiss = true
                view.post {
                    val history = view.copyBackForwardList()
                    if (history.currentIndex >= 2) view.goBackOrForward(-2)
                    else safePreviousUrl?.takeIf(::isHttpAddress)?.let(view::loadUrl) ?: view.reload()
                    view.postDelayed({ recoveringCacheMiss = false }, 600)
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, value: Int) {
                if (view === webView) { progress = value; loading = value < 100; if (value == 100) refreshing = false }
            }
            override fun onReceivedTitle(view: WebView, title: String?) { tab.title = title.orEmpty() }
            override fun onReceivedIcon(view: WebView, icon: Bitmap?) { tab.favicon = icon }
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val popup = addTab("about:blank", load = false)
                transport.webView = popup.webView
                resultMsg.sendToTarget()
                return true
            }
        }
        view.setDownloadListener(DownloadListener { url, agent, disposition, mime, _ -> download(url, agent, disposition, mime, view.url.orEmpty()) })
        view.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (view === webView && autoHide && kotlin.math.abs(y - oldY) > 4) toolbarHidden = y > oldY && y > 28
        }
        var downY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> downY = event.y
                MotionEvent.ACTION_MOVE -> if (pullToRefresh && view.scrollY == 0 && event.y - downY > 20) {
                    pulling = ((event.y - downY) / 2f).coerceAtMost(64f)
                    hideKeyboard()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (pullToRefresh && view.scrollY == 0 && pulling >= 56f) { refreshing = true; view.reload() }
                    pulling = 0f
                }
            }
            false
        }
    }

    private fun setUserAgent(view: WebView) {
        val mobile = if (::mobileUserAgent.isInitialized) mobileUserAgent else view.settings.userAgentString
        view.settings.userAgentString = when {
            desktop || userAgentMode == "DESKTOP" -> DESKTOP_UA
            userAgentMode == "IOS" -> IOS_UA
            userAgentMode == "TABLET" -> TABLET_UA
            userAgentMode == "CUSTOM" -> customUserAgent.takeIf(String::isNotBlank) ?: mobile
            else -> mobile
        }
        val desktopLayout = desktop || userAgentMode == "DESKTOP"
        view.settings.useWideViewPort = desktopLayout
        view.settings.loadWithOverviewMode = desktopLayout
    }

    private fun toggleDesktop() {
        desktop = !desktop
        tabs.forEach { tab -> setUserAgent(tab.webView); tab.webView.url?.let { tab.webView.loadUrl(stripMobileHost(it, desktop)) } }
    }

    private fun stripMobileHost(url: String, useDesktop: Boolean): String {
        if (!useDesktop) return url
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        val host = uri.host ?: return url
        return if (host.startsWith("m.")) uri.buildUpon().encodedAuthority(host.removePrefix("m.")).build().toString() else url
    }

    private fun navigate(value: String, focus: androidx.compose.ui.focus.FocusManager, keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?) {
        val text = value.trim()
        if (text.isBlank()) return
        val url = if (isHttpAddress(text)) normalizeBrowserAddress(text) else browserData.state.value.searchUrl(text)
        editingAddress = false
        address = url
        editor = TextFieldValue(url)
        focus.clearFocus(force = true)
        keyboard?.hide()
        hideKeyboard()
        if (webView == null) addTab(url) else { page = NpwebPage.BROWSER; webView?.loadUrl(url) }
    }

    private fun openUrl(url: String) {
        address = url
        editor = TextFieldValue(url)
        if (webView == null) addTab(url) else { page = NpwebPage.BROWSER; webView?.loadUrl(url) }
    }

    private fun switchTab(id: String) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        activeTabId = id
        webView = tab.webView
        address = tab.url
        editor = TextFieldValue(tab.url)
        loading = tab.webView.progress < 100
        page = NpwebPage.BROWSER
    }

    private fun closeTab(id: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val active = tabs[index].id == activeTabId
        dispose(tabs.removeAt(index).webView)
        if (tabs.isEmpty()) { activeTabId = null; webView = null; page = NpwebPage.HOME }
        else if (active) switchTab(tabs[index.coerceAtMost(tabs.lastIndex)].id)
    }

    private fun closeAllTabs() {
        tabs.toList().forEach { dispose(it.webView) }
        tabs.clear()
        activeTabId = null
        webView = null
        page = NpwebPage.HOME
    }

    private fun startPageForNewTab(): String = when (startupPage) {
        "BLANK" -> "about:blank"
        "LAST_VISITED" -> browserData.lastVisitedUrl() ?: startupUrl
        "CUSTOM" -> customHomepage.takeIf(::isHttpAddress)?.let(::normalizeBrowserAddress) ?: startupUrl
        else -> startupUrl.ifBlank { normalizeBrowserAddress(APK_BROWSER_DEFAULT_URL) }
    }

    private fun openNewTab() {
        if (startupPage == "HOME") {
            editingAddress = false
            page = NpwebPage.HOME
        } else addTab(startPageForNewTab())
    }

    private fun download(url: String, agent: String?, disposition: String?, mime: String?, referer: String) {
        downloadUrls.add(url)
        if (downloadUrls.size > 64) downloadUrls.remove(downloadUrls.first())
        val fileName = runCatching { resolveBrowserDownloadName(url, disposition, mime) }.getOrDefault("download.apk")
        val id = ApkDownloadService.enqueue(
            context = this, url = url, fileName = fileName, packageName = packageName, versionName = requestedVersion,
            userAgent = agent?.takeIf(String::isNotBlank) ?: if (::mobileUserAgent.isInitialized) mobileUserAgent else "Mozilla/5.0",
            cookie = CookieManager.getInstance().getCookie(url), referer = referer
        )
        activeDownloadId = id
        downloadsInProgress.add(id)
        Toast.makeText(this, R.string.npmorphe_browser_download_preparing, Toast.LENGTH_SHORT).show()
    }

    private fun rememberDownloadedBase(file: File, sourceUrl: String) {
        val app = packageName?.takeIf(String::isNotBlank) ?: return
        getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE).edit()
            .putString(downloadKey(app, "file"), file.absolutePath)
            .putString(downloadKey(app, "version"), requestedVersion)
            .putString(downloadKey(app, "url"), sourceUrl).apply()
    }

    private fun toggleBookmark() {
        if (!isHttpAddress(address)) return
        val current = browserData.state.value.bookmarks.firstOrNull { !it.isFolder && it.url == address }
        if (current == null) browserData.addBookmark(webView?.title.orEmpty(), address) else browserData.deleteBookmark(current.id)
    }

    private fun saveDefault() {
        if (!isHttpAddress(address)) return
        lifecycleScope.launch {
            val app = packageName
            if (app.isNullOrBlank()) preferences.apkBrowserDefaultUrl.update(address)
            else {
                val prefix = app + APK_BROWSER_APP_DEFAULT_URL_SEPARATOR
                val urls = preferences.apkBrowserAppDefaultUrls.get()
                preferences.apkBrowserAppDefaultUrls.update((urls.filterNot { it.startsWith(prefix) } + (prefix + address)).toSet())
            }
            Toast.makeText(this@InAppBrowserActivity, R.string.home_apk_browser_default_saved, Toast.LENGTH_SHORT).show()
        }
    }

    private fun savePage() {
        val view = webView ?: return
        val out = File(cacheDir, "npweb_page_" + System.currentTimeMillis() + ".mht")
        view.saveWebArchive(out.absolutePath, false) { path ->
            if (path.isNullOrBlank()) return@saveWebArchive
            runOnUiThread {
                runCatching {
                    val uri = InstallerFileProvider.getUriForFile(this, File(path))
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/x-mimearchive"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(share, null))
                }.onFailure { Toast.makeText(this, it.message ?: getString(R.string.npmorphe_browser_page_saved), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun copyLink() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("NPweb", address))
        Toast.makeText(this, R.string.npmorphe_browser_link_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareUrls(urls: List<String>) {
        val text = urls.filter(String::isNotBlank).distinct().joinToString("\n")
        if (text.isNotBlank()) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
        }, null))
    }

    private fun openExternal() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }
            .onFailure { Toast.makeText(this, R.string.npmorphe_browser_external_failed, Toast.LENGTH_SHORT).show() }
    }

    private fun handleScheme(uri: Uri): Boolean {
        if (uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https", "about", "data", "javascript")) return false
        return runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)); true }.getOrDefault(true)
    }

    private fun hideKeyboard() {
        editingAddress = false
        val token = window.decorView.windowToken ?: return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(token, 0)
    }

    private fun displayable(url: String): Boolean {
        if (!isHttpAddress(url)) return false
        val fragment = runCatching { Uri.parse(url).fragment.orEmpty() }.getOrDefault("")
        return !fragment.matches(Regex("[A-Fa-f0-9]{20,}"))
    }

    private fun dispose(view: WebView) {
        runCatching { view.stopLoading() }
        runCatching { view.setDownloadListener(null) }
        runCatching { view.webChromeClient = WebChromeClient() }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.destroy() }
        if (webView === view) webView = null
    }

    override fun onDestroy() {
        downloadJob?.cancel()
        tabs.toList().forEach { dispose(it.webView) }
        tabs.clear()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INITIAL_URL = "npmorphe.browser.initial_url"
        const val EXTRA_PACKAGE_NAME = "npmorphe.browser.package_name"
        const val EXTRA_APP_NAME = "npmorphe.browser.app_name"
        const val EXTRA_REQUESTED_VERSION = "npmorphe.browser.requested_version"
        const val EXTRA_STANDALONE = "npmorphe.browser.standalone"
        const val EXTRA_RESULT_URI = "npmorphe.browser.result_uri"
        const val EXTRA_RESULT_FILE_PATH = "npmorphe.browser.result_file_path"
        const val EXTRA_RESULT_URL = "npmorphe.browser.result_url"
        const val EXTRA_RESULT_DOWNLOAD_ID = "npmorphe.browser.result_download_id"
        const val EXTRA_RESULT_PERMANENT = "npmorphe.browser.result_permanent"
        const val EXTRA_RETURN_ON_DOWNLOAD = "npmorphe.browser.return_on_download"
        const val NO_DOWNLOAD_MANAGER_ID = -1L
        const val SESSION_PREFERENCES = "npmorphe_browser_session"
        const val CLEAR_TABS_ON_RESUME = "clear_tabs_on_resume"
        private const val DOWNLOAD_PREFS = "npmorphe_downloaded_base_apks"
        private const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val IOS_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        private const val TABLET_UA = "Mozilla/5.0 (Linux; Android 14; Tablet) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun intent(context: Context, initialUrl: String, packageName: String?, appName: String?, requestedVersion: String?,
                   isStandalone: Boolean, returnOnDownload: Boolean = false) =
            Intent(context, InAppBrowserActivity::class.java).apply {
                putExtra(EXTRA_INITIAL_URL, initialUrl)
                putExtra(EXTRA_PACKAGE_NAME, packageName)
                putExtra(EXTRA_APP_NAME, appName)
                putExtra(EXTRA_REQUESTED_VERSION, requestedVersion)
                putExtra(EXTRA_STANDALONE, isStandalone)
                putExtra(EXTRA_RETURN_ON_DOWNLOAD, returnOnDownload)
            }

        fun findLatestDownloadedBaseApk(context: Context, packageName: String?, requestedVersion: String?): DownloadedBaseApk? {
            val app = packageName?.takeIf(String::isNotBlank) ?: return null
            val prefs = context.getSharedPreferences(DOWNLOAD_PREFS, Context.MODE_PRIVATE)
            val path = prefs.getString(downloadKey(app, "file"), null) ?: return null
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) {
                prefs.edit().remove(downloadKey(app, "file")).remove(downloadKey(app, "version")).remove(downloadKey(app, "url")).apply()
                return null
            }
            val version = prefs.getString(downloadKey(app, "version"), null)
            if (!requestedVersion.isNullOrBlank() && !version.isNullOrBlank() && normalizeVersion(requestedVersion) != normalizeVersion(version)) return null
            return DownloadedBaseApk(file, version, prefs.getString(downloadKey(app, "url"), null))
        }

        private fun downloadKey(app: String, field: String) = app + ":" + field
        private fun normalizeVersion(value: String) = value.trim().removePrefix("v").lowercase(Locale.ROOT)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserBottomNavigation(selected: NpwebPage, onRoute: (NpwebPage) -> Unit) {
    NavigationBar(windowInsets = WindowInsets.navigationBars) {
        NavigationBarItem(selected == NpwebPage.HOME, { onRoute(NpwebPage.HOME) }, icon = { Icon(MaterialSymbols.Rounded.Home, null) }, label = { Text(stringResource(R.string.npweb_home)) })
        NavigationBarItem(selected == NpwebPage.TABS, { onRoute(NpwebPage.TABS) }, icon = { Icon(MaterialSymbols.Rounded.Tab, null) }, label = { Text(stringResource(R.string.npweb_tabs)) })
        NavigationBarItem(selected == NpwebPage.BOOKMARKS, { onRoute(NpwebPage.BOOKMARKS) }, icon = { Icon(MaterialSymbols.Rounded.Bookmark, null) }, label = { Text(stringResource(R.string.npweb_saved)) })
        NavigationBarItem(selected == NpwebPage.SCRIPTS || selected == NpwebPage.HISTORY, { onRoute(NpwebPage.SCRIPTS) }, icon = { Icon(MaterialSymbols.Rounded.Settings, null) }, label = { Text(stringResource(R.string.npweb_settings)) })
    }
}

@Composable
private fun BrowserAction(icon: ImageVector, label: String, onClick: () -> Unit, size: Int = 48) {
    IconButton(onClick, Modifier.sizeIn(minWidth = size.dp, minHeight = size.dp)) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserNavAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).combinedClickable(onClick = onClick, onLongClick = onClick).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), maxLines = 1)
    }
}

@Composable
private fun BrowserFavicon(bitmap: Bitmap?, size: Int) {
    if (bitmap != null) androidx.compose.foundation.Image(bitmap.asImageBitmap(), null, Modifier.size(size.dp).clip(RoundedCornerShape(4.dp)))
    else Icon(MaterialSymbols.Rounded.Public, null, Modifier.size(size.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserClearRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onChange(!checked) }, onLongClick = { onChange(!checked) }), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(label)
    }
}

@Composable
private fun BrowserMenuGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
        Text(label, Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) { Column(content = content) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowserMenuAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(headlineContent = { Text(label) }, leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onClick))
}

private fun findAppDefaultUrl(values: Collection<String>, packageName: String): String? =
    values.firstNotNullOfOrNull { row ->
        val split = row.indexOf(APK_BROWSER_APP_DEFAULT_URL_SEPARATOR)
        if (split > 0 && row.substring(0, split) == packageName) row.substring(split + 1) else null
    }

private fun isHttpAddress(value: String): Boolean {
    val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
    return (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
}

private fun expandBrowserTemplate(template: String, appName: String?, packageName: String?, version: String?): String {
    val query = appName?.takeIf(String::isNotBlank) ?: packageName?.takeIf(String::isNotBlank) ?: "Android apps"
    return template.replace("{app}", Uri.encode(query)).replace("{package}", Uri.encode(packageName.orEmpty()))
        .replace("{version}", Uri.encode(version.orEmpty())).replace("{query}", Uri.encode(query))
}

private fun normalizeBrowserAddress(value: String): String {
    val input = value.trim()
    if (input.isBlank()) return APK_BROWSER_DEFAULT_URL.replace("{query}", "Android%20apps")
    val candidate = when {
        Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(input) -> input
        !input.any(Char::isWhitespace) && input.contains('.') -> "https://" + input
        else -> "https://www.google.com/search?q=" + Uri.encode(input)
    }
    return if (isHttpAddress(candidate)) candidate else "https://www.google.com/search?q=" + Uri.encode(input)
}

private fun resolveBrowserDownloadName(url: String, disposition: String?, mimeType: String?): String {
    val guessed = cleanBrowserDownloadName(URLUtil.guessFileName(url, disposition, mimeType))
    if (isApkFileName(guessed)) return guessed
    val pathName = cleanBrowserDownloadName(Uri.parse(url).lastPathSegment.orEmpty())
    if (isApkFileName(pathName)) return pathName
    if (mimeType?.contains("text/html", true) == true) throw IOException("The site returned a web page rather than an APK.")
    val extension = when {
        mimeType?.contains("apkm", true) == true -> ".apkm"
        mimeType?.contains("apks", true) == true -> ".apks"
        mimeType?.contains("xapk", true) == true -> ".xapk"
        else -> ".apk"
    }
    return guessed.substringBeforeLast('.', guessed) + extension
}

private fun cleanBrowserDownloadName(name: String) =
    name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"), "_").take(150).ifBlank { "download.apk" }

private fun isApkFileName(name: String): Boolean =
    listOf(".apk", ".apkm", ".apks", ".xapk").any { name.lowercase(Locale.ROOT).endsWith(it) }

private fun cleanBrowserAddress(url: String): String =
    runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull() ?: url

private fun browserDateHeader(timestamp: Long): String {
    val date = Calendar.getInstance().apply { timeInMillis = timestamp }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    return when {
        date.get(Calendar.YEAR) == today.get(Calendar.YEAR) && date.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) -> "Today"
        date.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) && date.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR) -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(timestamp))
    }
}

private fun toggleBrowserSelection(items: Set<String>, id: String): Set<String> =
    if (id in items) items - id else items + id
