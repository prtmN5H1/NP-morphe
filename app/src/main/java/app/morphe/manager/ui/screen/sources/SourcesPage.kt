/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.screen.sources

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.BuildConfig
import app.morphe.manager.R
import app.morphe.manager.domain.bundles.*
import app.morphe.manager.domain.installer.InstallerFileProvider
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.hasPrereleaseChannel
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isDefault
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.isHeldBack
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.sourceType
import app.morphe.manager.domain.bundles.PatchBundleSource.Extensions.usesPrerelease
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.SourceBundleSortMode
import app.morphe.manager.domain.repository.BlocklistRepository
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.domain.repository.SourceMuteRepository
import app.morphe.manager.domain.repository.appsBrought
import app.morphe.manager.ui.screen.home.*
import app.morphe.manager.ui.screen.patcher.IncompatiblePatcherVersionDialog
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.ui.viewmodel.HomeViewModel
import app.morphe.manager.ui.viewmodel.ImportExportViewModel
import app.morphe.manager.ui.viewmodel.SourceImportReport
import app.morphe.manager.ui.viewmodel.SourceImportReportItem
import app.morphe.manager.ui.viewmodel.SourceImportStatus
import app.morphe.manager.util.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import com.composables.icons.materialsymbols.roundedfilled.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import org.koin.androidx.compose.koinViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.util.Locale

/** Enough placeholder rows to fill the page on open without implying a count. */
private val SourceShimmerRows = (0 until 4).toList()

private data class CustomSourceGroup(val id: String, val name: String, val sourceUids: Set<Int>)

private fun readCustomSourceGroups(raw: String): List<CustomSourceGroup> = runCatching {
    val array = org.json.JSONArray(raw)
    (0 until array.length()).mapNotNull { index ->
        val item = array.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
        val name = item.optString("name").trim().takeIf(String::isNotBlank) ?: return@mapNotNull null
        val sourceIds = item.optJSONArray("sourceUids") ?: org.json.JSONArray()
        CustomSourceGroup(id, name, (0 until sourceIds.length()).mapNotNull { sourceIds.optInt(it, Int.MIN_VALUE).takeIf { uid -> uid != Int.MIN_VALUE } }.toSet())
    }
}.getOrDefault(emptyList())

private fun writeCustomSourceGroups(groups: List<CustomSourceGroup>): String = org.json.JSONArray().apply {
    groups.forEach { group ->
        put(org.json.JSONObject().put("id", group.id).put("name", group.name).put("sourceUids", org.json.JSONArray(group.sourceUids.toList())))
    }
}.toString()

/**
 * The sources page of the main screen: every patch source as a card folding out its details and
 * actions, searched from the page's header, sorted and filtered from a panel docked under the list,
 * and long-pressed into a selection acted on at once or dragged into order.
 *
 * @param bottomBarHeight Height of the navigation floating over the page, which the list ends clear of.
 * @param state The panels docked under the list, held by the screen, whose navigation gives way to them.
 * @param onboardingState Set while the tour runs, which points into the first source.
 * @param alertsHeight How far down the alerts reach under the header, which the list starts below.
 * @param onHeaderHeightChange Told the header's height, for the alerts floating over the page below it.
 * @param onSourceAdded Called once sources are submitted from the add source panel.
 */
@Composable
fun SourcesPage(
    homeViewModel: HomeViewModel,
    bottomBarHeight: Dp,
    state: SourcesPageState,
    onboardingState: OnboardingState? = null,
    alertsHeight: () -> Dp = { 0.dp },
    onHeaderHeightChange: (Dp) -> Unit = {},
    onSourceAdded: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val repository = homeViewModel.patchBundleRepository
    val installedSources by repository.sources.collectAsStateWithLifecycle()
    val installedRemoteSourceUrls = remember(installedSources) {
        installedSources.filterIsInstance<RemotePatchBundle>().map { it.endpoint }
    }
    val importExportViewModel: ImportExportViewModel = koinViewModel()
    val pendingArchiveExportUids = remember { mutableStateOf<Set<Int>?>(null) }
    val sourceImportReport = importExportViewModel.sourceImportReport
    val context = LocalContext.current
    val saveSourceArchive = rememberDocumentSaver(SOURCE_ARCHIVE_MIMETYPE) { uri ->
        // Set by the selection action before the document picker is launched.
        pendingArchiveExportUids.value?.let { importExportViewModel.exportSourcesArchive(it, uri) }
        pendingArchiveExportUids.value = null
    }

    // Replacing the file of a local source keeps its uid, so the patch selection and options
    // stay attached instead of being stranded on a freshly added second source
    val openLocalBundleUpdatePicker = rememberAdaptiveFilePicker(
        mimeTypes = MPP_FILE_MIME_TYPES,
        onResult = { uri ->
            val uid = homeViewModel.localBundleUpdateUid
            homeViewModel.localBundleUpdateUid = null
            if (uri != null && uid != null) homeViewModel.updateLocalSource(uid, uri)
        }
    )

    val sourceFileMimeTypes = remember {
        (MPP_FILE_MIME_TYPES + arrayOf(SOURCE_ARCHIVE_MIMETYPE, "application/zip", "application/x-zip-compressed"))
            .distinct().toTypedArray()
    }
    val openSourceFilesPicker = rememberAdaptiveMultiFilePicker(
        mimeTypes = sourceFileMimeTypes,
        customPickerMimeTypes = sourceFileMimeTypes,
        onResult = { uris ->
            val archives = mutableListOf<android.net.Uri>()
            val bundles = mutableListOf<android.net.Uri>()
            uris.forEach { uri ->
                val displayName = uri.displayName(context.contentResolver).orEmpty()
                val type = context.contentResolver.getType(uri)
                val isMpp = displayName.endsWith(".mpp", ignoreCase = true)
                val archiveExtensions = setOf("nps", "np", "dnp", "morphe", "zip", "json", "txt", "gz", "tgz", "tar")
                val isArchive = !isMpp && (uri.hasSourceArchiveExtension(context.contentResolver) ||
                        displayName.substringAfterLast('.', "").lowercase(Locale.ROOT) in archiveExtensions ||
                        type in setOf(SOURCE_ARCHIVE_MIMETYPE, "application/zip", "application/x-zip-compressed", "application/gzip", "application/octet-stream"))
                if (isArchive) archives += uri else bundles += uri
            }
            bundles.takeIf { it.isNotEmpty() }?.let(homeViewModel::pickBundles)
            archives.forEach(importExportViewModel::importSourcesArchive)
        }
    )

    // The files picked are held outside for the picker's round trip, so they go once the panel does
    LaunchedEffect(state.isAddingSource) {
        if (!state.isAddingSource) homeViewModel.clearPickedBundles()
    }

    SourcesPageContent(
        bottomBarHeight = bottomBarHeight,
        state = state,
        onboardingState = onboardingState,
        alertsHeight = alertsHeight,
        onHeaderHeightChange = onHeaderHeightChange,
        importExportViewModel = importExportViewModel,
        onExportArchive = { uids ->
            if (uids.isNotEmpty()) {
                pendingArchiveExportUids.value = uids
                saveSourceArchive("NPmorphe-source.${SOURCE_ARCHIVE_EXTENSION}")
            }
        },
        addSourcePanel = {
            AddSourcePanel(
                visible = state.isAddingSource,
                onClose = state::closeAddSource,
                onSubmit = { urls, options ->
                    state.closeAddSource()
                    onSourceAdded()
                    val selectedLocal = homeViewModel.pickedBundleImports
                    val before = repository.sources.value.filterIsInstance<RemotePatchBundle>()
                        .map { runCatching { SourceUrl.normalizeBundleUrl(it.endpoint) }.getOrDefault(it.endpoint).lowercase(Locale.ROOT) }
                        .toSet()
                    val addJob = homeViewModel.addSources(urls, options)
                    addJob.invokeOnCompletion { failure ->
                        scope.launch {
                        val after = repository.sources.value.filterIsInstance<RemotePatchBundle>()
                            .map { runCatching { SourceUrl.normalizeBundleUrl(it.endpoint) }.getOrDefault(it.endpoint).lowercase(Locale.ROOT) }
                            .toSet()
                        val items = urls.map { url ->
                            val key = runCatching { SourceUrl.normalizeBundleUrl(url) }.getOrDefault(url).lowercase(Locale.ROOT)
                            val status = when {
                                key in before -> SourceImportStatus.DUPLICATE
                                key in after -> SourceImportStatus.IMPORTED
                                else -> SourceImportStatus.FAILED
                            }
                            SourceImportReportItem(
                                Uri.parse(url).lastPathSegment.orEmpty().ifBlank { Uri.parse(url).host.orEmpty() },
                                url,
                                status,
                                failure?.message ?: "Could not add this source"
                            )
                        } + selectedLocal.map { picked ->
                            val status = when (picked.check) {
                                is PatchBundleRepository.LocalFileCheck.Duplicate -> SourceImportStatus.DUPLICATE
                                is PatchBundleRepository.LocalFileCheck.New,
                                is PatchBundleRepository.LocalFileCheck.Update -> if (failure == null) SourceImportStatus.IMPORTED else SourceImportStatus.FAILED
                                else -> SourceImportStatus.FAILED
                            }
                            SourceImportReportItem(
                                picked.bundleName ?: picked.name,
                                picked.uri.toString(),
                                status,
                                picked.check?.let { if (it is PatchBundleRepository.LocalFileCheck.NotBundle) "File is not a patch bundle" else null }
                                    ?: failure?.message
                            )
                        }
                        if (items.isNotEmpty()) importExportViewModel.publishSourceImportReport(items)
                        }
                    }
                },
                onPickFiles = openSourceFilesPicker,
                onRemoveFile = homeViewModel::unpickBundle,
                localFiles = homeViewModel.pickedBundleImports,
                onCheckUrl = repository::checkRemoteUrl,
                installedSourceUrls = installedRemoteSourceUrls,
                modifier = Modifier.fillMaxWidth()
            )
        },
        onDelete = { bundles -> scope.launch { repository.remove(*bundles.toTypedArray()) } },
        onCreateSourceShareText = { bundles, pinInstalledVersions ->
            importExportViewModel.createSourceShareText(bundles.mapTo(mutableSetOf()) { it.uid }, pinInstalledVersions)
        },
        onToggleEnabled = { bundles -> scope.launch { repository.disable(*bundles.toTypedArray()) } },
        onUpdate = { bundles ->
            // A local source has nothing to fetch from, so it asks for a replacement file instead,
            // which can only be picked for one at a time
            val local = bundles.singleOrNull()?.takeUnless { it is RemotePatchBundle }
            if (local != null) {
                homeViewModel.localBundleUpdateUid = local.uid
                openLocalBundleUpdatePicker()
            } else {
                scope.launch {
                    repository.updateOrRepair(bundles.filterIsInstance<RemotePatchBundle>(), showMessage = true)
                }
            }
        },
        onRename = { bundle ->
            homeViewModel.bundleToRename = bundle
            homeViewModel.showRenameBundleDialog = true
        },
        onReorder = { orderedUids -> scope.launch { repository.reorderBundles(orderedUids) } }
    )

    DialogHost(target = sourceImportReport) { report ->
        SourceImportReportDialog(report, onDismiss = importExportViewModel::clearSourceImportReport)
    }
}

@Composable
private fun DialogHostScope.SourceImportReportDialog(report: SourceImportReport, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val summary = stringResource(R.string.npmorphe_import_report_summary, report.imported, report.duplicates, report.failed)
    val statusLabels = report.items.map { item ->
        when (item.status) {
            SourceImportStatus.IMPORTED -> stringResource(R.string.npmorphe_import_status_imported)
            SourceImportStatus.DUPLICATE -> stringResource(R.string.npmorphe_import_status_duplicate)
            SourceImportStatus.FAILED -> stringResource(R.string.npmorphe_import_status_failed, item.reason ?: "Import failed")
        }
    }
    val reportText = remember(report, statusLabels) {
        report.items.mapIndexed { index, item ->
            "${index + 1}. ${item.name}\n${item.url}\n${statusLabels[index]}"
        }.joinToString("\n\n").ifBlank { context.getString(R.string.npmorphe_import_report_empty) }
    }
    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.npmorphe_import_report_title),
        description = summary,
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.npmorphe_import_copy_report),
                onPrimaryClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("NPmorphe import report", "$summary\n\n$reportText"))
                    Toast.makeText(context, R.string.npmorphe_import_report_copied, Toast.LENGTH_SHORT).show()
                },
                secondaryText = stringResource(R.string.close),
                onSecondaryClick = onDismiss
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
        ) {
            report.items.forEachIndexed { index, item ->
                val statusLabel = statusLabels[index]
                SurfaceCard(cornerRadius = Defaults.CornerMedium, showBorder = true, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(Defaults.SpaceMedium), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${index + 1}. ${item.name}", style = MaterialTheme.typography.titleSmall)
                        Text(item.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            statusLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (item.status == SourceImportStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesPageContent(
    bottomBarHeight: Dp,
    state: SourcesPageState,
    onboardingState: OnboardingState?,
    alertsHeight: () -> Dp,
    onHeaderHeightChange: (Dp) -> Unit,
    importExportViewModel: ImportExportViewModel,
    onExportArchive: (Set<Int>) -> Unit,
    addSourcePanel: @Composable () -> Unit,
    onDelete: (List<PatchBundleSource>) -> Unit,
    onCreateSourceShareText: suspend (List<RemotePatchBundle>, Boolean) -> String,
    // Flips each source, on or off
    onToggleEnabled: (List<PatchBundleSource>) -> Unit,
    onUpdate: (List<PatchBundleSource>) -> Unit,
    onRename: (PatchBundleSource) -> Unit,
    onReorder: (List<Int>) -> Unit
) {
    val patchBundleRepository: PatchBundleRepository = koinInject()
    val prefs: PreferencesManager = koinInject()
    val sourceMuteRepository: SourceMuteRepository = koinInject()
    val messages: UserMessages = koinInject()
    val scope = rememberCoroutineScope()

    val sources by patchBundleRepository.sources.collectAsStateWithLifecycle()
    val bundleState by patchBundleRepository.bundleState.collectAsStateWithLifecycle()
    val isLoadingSources = bundleState is PatchBundleRepository.BundleState.Loading
    val patchCounts by patchBundleRepository.patchCountsFlow.collectAsStateWithLifecycle(emptyMap())
    val activeUpdateUids by patchBundleRepository.activeUpdateUidsFlow.collectAsStateWithLifecycle(emptySet())
    val metadataFetchErrors by patchBundleRepository.metadataFetchErrors.collectAsStateWithLifecycle(emptyMap())
    val experimentalVersionsEnabled by prefs.bundleExperimentalVersionsEnabled.getAsState()
    val sourceFilterPreference by prefs.sourceFilterMode.getAsState()
    val sourceGroupsPreference by prefs.customSourceGroups.getAsState()
    val sourceGroupFilter by prefs.sourceGroupFilter.getAsState()
    val storedSourceGroups = remember(sourceGroupsPreference) { readCustomSourceGroups(sourceGroupsPreference) }
    var editedSourceGroups by remember { mutableStateOf<List<CustomSourceGroup>?>(null) }
    val sourceGroups = editedSourceGroups ?: storedSourceGroups
    LaunchedEffect(sourceGroupsPreference) { editedSourceGroups = null }
    val activeSourceGroup = remember(sourceGroups, sourceGroupFilter) {
        sourceGroups.firstOrNull { it.id == sourceGroupFilter }
    }
    LaunchedEffect(sourceGroupFilter, sourceGroups) {
        if (sourceGroupFilter != "ALL" && activeSourceGroup == null) prefs.sourceGroupFilter.update("ALL")
    }
    var showSourceGroupEditor by rememberSaveable { mutableStateOf(false) }
    var editingSourceGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceGroupName by rememberSaveable { mutableStateOf("") }
    var sourceGroupUids by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var sourceGroupQuery by rememberSaveable { mutableStateOf("") }
    var showGroupMembershipPicker by remember { mutableStateOf(false) }
    var membershipSourceUids by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var quickEditGroupId by remember { mutableStateOf<String?>(null) }
    var quickEditGroupName by rememberSaveable { mutableStateOf("") }
    val autoUpdatesDisabled by prefs.bundleAutoUpdatesDisabled.getAsState()
    val loadingPausedUids by prefs.bundleLoadingPaused.getAsState()
    val versionPins by prefs.bundleVersionPins.getAsState()
    // Every source, not only the enabled ones: a disabled source still answers a patch search
    // and still declares whether it carries experimental targets
    val bundleInfo by patchBundleRepository.allBundlesInfoFlow.collectAsStateWithLifecycle(emptyMap())
    val appMetadata by patchBundleRepository.allAppMetadata.collectAsStateWithLifecycle()
    // Walked by the app counts and by every keystroke of a search, so read off the patches once
    val listedAppsBySource = remember(bundleInfo) { bundleInfo.mapValues { (_, info) -> info.listedApps() } }
    val withExperimentalVersions = remember(bundleInfo) {
        bundleInfo.filterValues { it.hasExperimentalVersions() }.keys
    }
    val blockedSources by patchBundleRepository.blockedSources.collectAsStateWithLifecycle(emptyMap())
    val keptFrom by sourceMuteRepository.mutedSources.collectAsStateWithLifecycle(emptyMap())
    val unseenNewApps by sourceMuteRepository.unseenNewApps.collectAsStateWithLifecycle(emptyMap())
    val appCounts = remember(bundleInfo, listedAppsBySource, keptFrom, unseenNewApps) {
        bundleInfo.mapValues { (uid, info) ->
            val listed = listedAppsBySource[uid].orEmpty()
            SourceAppCount(
                brought = info.appsBrought(keptFrom).size,
                listed = listed.size,
                // An app the source has since dropped is nothing left to look at
                unseen = unseenNewApps[uid].orEmpty().count { it in listed }
            )
        }
    }

    // The tour points into the first source, so it stays open while the tour runs
    val isTourRunning = onboardingState != null

    // The sources a delete waits on confirmation for, one from its card or several from a selection
    val bundlesToDelete = remember { mutableStateOf<List<PatchBundleSource>>(emptyList()) }
    val bundlesToShare = remember { mutableStateOf<List<RemotePatchBundle>?>(null) }
    // Set when the user flips pre-releases on, from a card or a selection: the switch waits for
    // confirmation first, so the meaning of unstable testing builds is explained before anything changes
    val bundlesToConfirmPrerelease = remember { mutableStateOf<List<PatchBundleSource>>(emptyList()) }
    // Search needs multiple sources to be useful, but sorting and filtering should
    // remain available even when the user has only one source.
    val isSearchable = sources.size >= 2
    val hasListOptions = sources.isNotEmpty()
    val search = rememberSearchFieldState(searchable = isSearchable)
    val sourceFilter = remember(sourceFilterPreference) {
        runCatching { SourceFilterMode.valueOf(sourceFilterPreference) }.getOrDefault(SourceFilterMode.ALL)
    }
    LaunchedEffect(hasListOptions) {
        if (!hasListOptions) {
            state.isListOptionsOpen = false
        }
    }
    // Expanded state lifted out of LazyColumn so it survives scroll-off-screen recomposition
    var expandedBundleUids by remember { mutableStateOf<Set<Int>>(emptySet()) }

    // Drag-and-drop state
    val listState = rememberLazyListState()
    // The rows the tour points at are on the first card, which has to be in the list for them to
    // bring themselves into view
    val tourTarget = onboardingState?.target
    LaunchedEffect(tourTarget) {
        if (tourTarget in SourceTourTargets && listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
    }
    var localOrder by remember { mutableStateOf(sources.map { it.uid }) }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(sources) {
        val sourceUids = sources.map { it.uid }
        // A source deleted or gone from under the selection is nothing left to act on
        state.selection.retain { it in sourceUids }
        if (isDragging) return@LaunchedEffect
        val existing = localOrder.filter { uid -> uid in sourceUids }
        val added = sourceUids.filter { it !in existing }
        val merged = existing + added
        if (merged != localOrder) localOrder = merged
    }
    val sortModePreference by prefs.sourceBundleSortMode.getAsState()
    val sourceSortMode = SourceBundleSortMode.fromPreference(sortModePreference)
    val isManualSort = sourceSortMode == SourceBundleSortMode.MANUAL
    // The list otherwise holds on to whichever source led it, which a new order leaves somewhere
    // in the middle, so a new order starts the list over from its top. Requested in the pass that
    // brings the order, so the list is laid out from the top at once rather than a frame later
    val listedSortMode = remember { mutableListOf(sourceSortMode) }
    if (listedSortMode[0] != sourceSortMode) {
        listedSortMode[0] = sourceSortMode
        listState.requestScrollToItem(0)
    }
    val orderedSources by produceState(
        emptyList<PatchBundleSource>(), sources, localOrder, sourceSortMode, appCounts, patchCounts
    ) {
        value = withContext(Dispatchers.Default) {
            sources.sortedForSourceSort(sourceSortMode, localOrder, appCounts, patchCounts)
        }
    }
    // Apps and patches are searched alongside source names, so one query answers which source
    // carries them. Apps kept from a source still count, as this is how they are found again.
    // Blocked sources stay out, since nothing they hold is reachable anyway
    val searchMatches by produceState(
        emptyMap<Int, SourceSearchMatches>(),
        bundleInfo, listedAppsBySource, appMetadata, blockedSources, search.query
    ) {
        val query = search.query
        value = if (query.isBlank()) emptyMap() else withContext(Dispatchers.Default) {
            buildMap {
                bundleInfo.forEach { (uid, info) ->
                    if (uid in blockedSources) return@forEach
                    val matches = SourceSearchMatches(
                        apps = listedAppsBySource[uid].orEmpty().count { packageName ->
                            appMatchesQuery(packageName, appMetadata[packageName]?.displayName, query)
                        },
                        patches = info.patches.count { it.matchesQuery(query) }
                    )
                    if (matches.apps > 0 || matches.patches > 0) put(uid, matches)
                }
            }
        }
    }
    val filteredSources by produceState(
        emptyList<PatchBundleSource>(), orderedSources, sourceFilter, blockedSources,
        metadataFetchErrors, autoUpdatesDisabled, loadingPausedUids, appCounts, activeSourceGroup
    ) {
        value = withContext(Dispatchers.Default) {
            orderedSources.filter { source ->
                (activeSourceGroup == null || source.uid in activeSourceGroup.sourceUids) && sourceFilter.matches(
                    source = source,
                    blocked = source.uid in blockedSources,
                    unreachable = source.uid in metadataFetchErrors,
                    updateOff = source.uid.toString() in autoUpdatesDisabled,
                    loadingPaused = source.uid.toString() in loadingPausedUids,
                    hasDeselectedApps = appCounts[source.uid]?.let { it.brought < it.listed } == true
                )
            }
        }
    }
    val visibleSources by produceState(
        emptyList<PatchBundleSource>(), filteredSources, searchMatches, search.query
    ) {
        val query = search.query
        value = withContext(Dispatchers.Default) {
            if (query.isBlank()) filteredSources else filteredSources
                .filter { source -> source.matchesQuery(query) || source.uid in searchMatches }
                // Keep the user's selected ordering when relevance scores tie.
                .sortedWith(
                    compareByDescending<PatchBundleSource> { it.matchesQuery(query) }
                        .thenByDescending { searchMatches[it.uid]?.apps ?: 0 }
                        .thenByDescending { searchMatches[it.uid]?.patches ?: 0 }
                )
        }
    }
    // The alphabet rail reads positions off a list that is in name order, which a search ranking
    // results by relevance no longer is
    val alphabetScrollMode = !search.isFiltering &&
            (sourceSortMode == SourceBundleSortMode.NAME_ASC ||
                    sourceSortMode == SourceBundleSortMode.NAME_DESC)
    val sourceScrollTargets = remember(alphabetScrollMode, visibleSources) {
        if (!alphabetScrollMode) {
            emptyList()
        } else {
            buildIndexedScrollTargets(visibleSources) { source -> source.displayTitle }
        }
    }
    val haptic = LocalHapticFeedback.current
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        val newOrder = localOrder.toMutableList()
        val moved = newOrder.removeAt(from.index)
        newOrder.add(to.index, moved)
        localOrder = newOrder
    }

    // A step of the reorder without the drag, which a screen reader moves a source by instead
    fun moveSource(uid: Int, by: Int) {
        val from = localOrder.indexOf(uid)
        val to = from + by
        if (from < 0 || to !in localOrder.indices) return
        localOrder = localOrder.toMutableList().apply { add(to, removeAt(from)) }
    }

    val bundleToShowPatches = remember { mutableStateOf<PatchBundleSource?>(null) }
    val bundleToShowApps = remember { mutableStateOf<PatchBundleSource?>(null) }
    var bundleRequiringManagerUpdate by remember { mutableStateOf<PatchBundleSource?>(null) }
    var bundleToTrustKey by remember { mutableStateOf<RemotePatchBundle?>(null) }
    var bundleToChangeLink by remember { mutableStateOf<RemotePatchBundle?>(null) }
    var bundleToShowChangelogUid by remember { mutableStateOf<Int?>(null) }
    var bundleToSelectVersion by remember { mutableStateOf<JsonPatchBundle?>(null) }
    var versionsToSelect by remember { mutableStateOf<List<JsonPatchBundle>>(emptyList()) }
    var availableVersionTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingVersionTags by remember { mutableStateOf(false) }

    LaunchedEffect(bundleToSelectVersion?.uid) {
        val bundle = bundleToSelectVersion
        if (bundle == null) {
            availableVersionTags = emptyList()
            loadingVersionTags = false
        } else {
            loadingVersionTags = true
            availableVersionTags = runCatching {
                patchBundleRepository.availableSourceVersions(bundle.uid)
            }.getOrDefault(emptyList())
            loadingVersionTags = false
        }
    }

    // Switching branches invalidates whatever the changelog dialog is holding, so an open dialog
    // closes rather than keeping entries from the branch that was just left
    fun applyPrerelease(bundles: List<PatchBundleSource>, usePrerelease: Boolean) {
        if (bundles.any { it.uid == bundleToShowChangelogUid }) {
            bundleToShowChangelogUid = null
        }
        scope.launch {
            patchBundleRepository.setUsePrerelease(bundles.uids(), usePrerelease)
        }
    }

    fun setPrerelease(bundles: List<PatchBundleSource>, usePrerelease: Boolean) {
        if (usePrerelease) bundlesToConfirmPrerelease.value = bundles else applyPrerelease(bundles, false)
    }

    fun setExperimentalVersions(bundles: List<PatchBundleSource>, useExperimental: Boolean) {
        scope.launch {
            patchBundleRepository.setUseExperimentalVersions(bundles.uids(), useExperimental)
        }
    }

    fun setAutoUpdate(bundles: List<PatchBundleSource>, enabled: Boolean) {
        scope.launch {
            patchBundleRepository.setAutoUpdateEnabled(bundles.map { it.uid }, enabled)
        }
    }

    fun setLoadingPaused(bundles: List<PatchBundleSource>, paused: Boolean) {
        scope.launch { patchBundleRepository.setLoadingPaused(bundles.map { it.uid }, paused) }
    }

    // Check if only default bundle exists
    val isSingleDefaultBundle = sources.size == 1

    // Auto-enable the default bundle if it's the only one and disabled. Keyed by that condition
    // rather than the list: the call toggles, so a second emission before it lands would undo it
    val lonelyDisabledDefault = sources.singleOrNull()?.takeIf { it.isDefault && !it.enabled }
    LaunchedEffect(lonelyDisabledDefault != null) {
        lonelyDisabledDefault?.let { onToggleEnabled(listOf(it)) }
    }

    val context = LocalContext.current
    val openUrl = rememberOpenUrl()

    fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = TEXT_MIMETYPE
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }

    val patchesExporter = rememberFileExporter(
        mimeType = MPP_MIMETYPE,
        successMessage = R.string.sources_management_export_patches_success,
        failureMessage = R.string.sources_management_export_patches_failed
    )

    // Registered inside the page so it outranks the main screen's own back handling
    SearchFieldBackHandler(search)
    val searchLabel = stringResource(R.string.sources_search)
    val manualSortHint = stringResource(R.string.sources_sort_manual_hint)

    fun editSourceGroup(group: CustomSourceGroup?) {
        editingSourceGroupId = group?.id
        sourceGroupName = group?.name.orEmpty()
        sourceGroupUids = group?.sourceUids.orEmpty()
        sourceGroupQuery = ""
        showSourceGroupEditor = true
    }

    fun persistSourceGroups(groups: List<CustomSourceGroup>) {
        editedSourceGroups = groups
        scope.launch { prefs.customSourceGroups.update(writeCustomSourceGroups(groups)) }
    }

    fun shareSourceGroup(group: CustomSourceGroup) {
        scope.launch {
            runCatching {
                val file = importExportViewModel.createSourceGroupFile(group.name, group.sourceUids)
                val uri = InstallerFileProvider.getUriForFile(context, file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = SOURCE_ARCHIVE_MIMETYPE
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(share, null))
            }.onFailure { Toast.makeText(context, it.message ?: context.getString(R.string.sources_archive_export_failed), Toast.LENGTH_LONG).show() }
        }
    }

    // What the options panel offers
    val listOptions = listOf(
        listOptionSection(
            R.string.sort, MaterialSymbols.Rounded.Sort.autoMirrored, sourceSortMode, SourceBundleSortMode.MANUAL
        ) { mode ->
            if (mode == SourceBundleSortMode.MANUAL) messages.show(manualSortHint)
            scope.launch { prefs.sourceBundleSortMode.update(mode.name) }
        },
        listOptionSection(
            R.string.filter, MaterialSymbols.Rounded.Filter_list, sourceFilter, SourceFilterMode.ALL
        ) { selected -> scope.launch { prefs.sourceFilterMode.update(selected.name) } },
        ListOptionSection(
            titleRes = R.string.npmorphe_source_groups_filter,
            icon = MaterialSymbols.Rounded.Group,
            current = sourceGroupFilter.takeIf { it == "ALL" || sourceGroups.any { group -> group.id == it } } ?: "ALL",
            default = "ALL",
            options = buildList {
                add(SortModeOption("ALL", stringResource(R.string.npmorphe_source_groups_all)))
                sourceGroups.forEach { add(SortModeOption(it.id, it.name)) }
            },
            onSelect = { selected -> scope.launch { prefs.sourceGroupFilter.update(selected) } }
        )
    )

    val reorder = if (state.isReordering) {
        ListReorder(
            onDone = {
                onReorder(localOrder)
                state.exitReorder()
            },
            onCancel = {
                localOrder = sources.map { it.uid }
                state.exitReorder()
            }
        )
    } else null

    PinnedHeaderPage(
        header = {
            PageHeader(
                title = activeSourceGroup?.name ?: stringResource(R.string.sources),
                modifier = Modifier.combinedClickable(
                    onClick = {
                        activeSourceGroup?.let { group ->
                            quickEditGroupId = group.id
                            quickEditGroupName = group.name
                        }
                    },
                    onLongClick = { editSourceGroup(null) }
                ),
                subtitle = if (reorder != null) {
                    stringResource(R.string.reorder_list_hint)
                } else {
                    pluralStringResource(R.plurals.sources_management_subtitle, sources.size, sources.size.toString())
                },
                // A query would narrow the list the order is being dragged on
                search = search.takeIf { reorder == null },
                searchLabel = searchLabel,
                searchEnabled = isSearchable
            ) {
                if (reorder != null) {
                    ReorderHeaderActions(reorder)
                    return@PageHeader
                }
                AnimatedVisibility(visible = hasListOptions) {
                    ListOptionsButton(
                        sortRes = sourceSortMode.labelRes,
                        filterRes = sourceFilter.labelRes.takeIf { sourceFilter.isActive },
                        open = state.isListOptionsOpen,
                        onClick = state::toggleListOptions
                    )
                }
                TitleAction(
                    icon = MaterialSymbols.RoundedFilled.Add,
                    contentDescription = stringResource(R.string.add),
                    onClick = state::openAddSource,
                    style = TitleActionStyle.Accent,
                    modifier = Modifier.tourTarget(TourTarget.ADD_SOURCE, onboardingState)
                )
            }
        },
        scrollState = listState,
        bottomBar = {
            addSourcePanel()
            ListOptionsPanel(
                visible = state.isListOptionsOpen,
                sections = listOptions,
                onClose = { state.isListOptionsOpen = false },
                modifier = Modifier.fillMaxWidth()
            )
            SourcesSelectionBar(
                state = state,
                sources = sources,
                listed = visibleSources,
                blocked = blockedSources.keys,
                withExperimentalVersions = withExperimentalVersions,
                experimentalVersionsEnabled = experimentalVersionsEnabled,
                autoUpdatesDisabled = autoUpdatesDisabled,
                loadingPaused = loadingPausedUids,
                onUpdate = onUpdate,
                onToggleEnabled = onToggleEnabled,
                onSetPrerelease = ::setPrerelease,
                onSetExperimentalVersions = ::setExperimentalVersions,
                onSetAutoUpdate = ::setAutoUpdate,
                onSetLoadingPaused = ::setLoadingPaused,
                onGroup = { selected ->
                    membershipSourceUids = selected.mapTo(mutableSetOf()) { it.uid }
                    showGroupMembershipPicker = true
                },
                onShare = { bundles -> bundlesToShare.value = bundles },
                onExport = { bundles -> onExportArchive(bundles.mapTo(mutableSetOf()) { it.uid }) },
                onSelectVersions = { bundles ->
                    versionsToSelect = bundles
                    bundleToSelectVersion = bundles.firstOrNull()
                },
                onDelete = { bundlesToDelete.value = it },
                // Reorder maps list positions onto the full order, so a filtered list would move
                // the wrong sources. A search is only put away, being typed again in a moment
                onStartReorder = if (isManualSort && !sourceFilter.isActive) {
                    {
                        search.collapse()
                        state.startReorder()
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
            )
        },
        onHeaderHeightChange = onHeaderHeightChange
    ) { insets ->
        // Clear of whichever floats over the list's lower edge, the navigation or the options
        val listBottom = maxOf(bottomBarHeight, insets.bottom)
        // Bundle cards, running on under the header and the navigation floating over the page
        val listRowResizing = remember { ListRowResizing() }
        CompositionLocalProvider(LocalListRowResizing provides listRowResizing) {
            // A row the tour turns to comes out from under the header, the alerts and the navigation
            ProvideBringIntoViewInsets(top = insets.top, bottom = listBottom, extraTop = alertsHeight) {
                AppPullToRefreshBox(
                    // The cards show which sources are being updated, and the update says how it went
                    isRefreshing = false,
                    // Every source an update reaches, the same as selecting them all and updating
                    onRefresh = {
                        onUpdate(sources.filter { it is RemotePatchBundle && it.uid !in blockedSources })
                    },
                    // Selecting, reordering and the tour each hold the list still
                    enabled = !isLoadingSources && !state.isSelecting && !state.isReordering && !isTourRunning,
                    modifier = Modifier.fillMaxSize(),
                    // Drawn out from under the header and the alerts rather than the status bar, as the list is
                    indicatorTop = { insets.top + alertsHeight() }
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScrollFade(listState),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium),
                        contentPadding = remember(insets, listBottom, alertsHeight) {
                            ListContentPadding(
                                horizontal = insets.horizontal,
                                top = insets.top + Defaults.SpaceMedium,
                                bottom = listBottom + Defaults.SpaceLarge,
                                extraTop = alertsHeight
                            )
                        }
                    ) {
                        if (isLoadingSources) {
                            items(SourceShimmerRows, key = { index -> "shimmer_$index" }, contentType = { "shimmer" }) {
                                ShimmerBundleRow()
                            }
                        }

                        if ((search.isFiltering || sourceFilter.isActive) && visibleSources.isEmpty()) {
                            item(key = "search_empty") {
                                EmptyState(
                                    message = stringResource(R.string.search_no_results),
                                    icon = MaterialSymbols.Rounded.Search_off
                                )
                            }
                        }

                        items(visibleSources, key = { bundle -> bundle.uid }, contentType = { "source" }) { bundle ->
                            val useExperimentalVersions = bundle.uid.toString() in experimentalVersionsEnabled

                            val isFirstCard = bundle.uid == visibleSources.firstOrNull()?.uid
                            val toggleSelected = { state.selection.toggle(bundle.uid) }
                            val toggleExpanded = {
                                expandedBundleUids = if (bundle.uid in expandedBundleUids) {
                                    expandedBundleUids - bundle.uid
                                } else {
                                    expandedBundleUids + bundle.uid
                                }
                            }
                            val selectOnLongPress = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (state.isSelecting) toggleSelected() else state.startSelection(bundle.uid)
                            }
                            ReorderableItem(
                                reorderableState,
                                key = bundle.uid,
                                animateItemModifier = Modifier.animatedListItem(this)
                            ) { itemIsDragging ->
                                BundleManagementCard(
                                    bundle = bundle,
                                    info = SourceCardInfo(
                                        patchCount = patchCounts[bundle.uid] ?: 0,
                                        searchMatches = searchMatches[bundle.uid],
                                        appCount = appCounts[bundle.uid] ?: SourceAppCount.NONE,
                                        isUpdating = bundle.uid in activeUpdateUids,
                                        metadataFetchError = metadataFetchErrors[bundle.uid],
                                        blockedInfo = blockedSources[bundle.uid],
                                        useExperimentalVersions = useExperimentalVersions
                                    ),
                                    actions = SourceCardActions(
                                        onPatchesClick = { bundleToShowPatches.value = bundle },
                                        onAppsClick = { bundleToShowApps.value = bundle },
                                        onVersionClick = {
                                            if (bundle is RemotePatchBundle) {
                                                bundleToShowChangelogUid = bundle.uid
                                            }
                                        },
                                        onOutdatedManagerClick = { bundleRequiringManagerUpdate = bundle },
                                        onReviewSigningKey = { (bundle as? RemotePatchBundle)?.let { bundleToTrustKey = it } },
                                        // Only while nothing was downloaded, see PatchBundleRepository.changeRemoteLink
                                        onChangeLink = (bundle as? RemotePatchBundle)
                                            ?.takeIf { !it.isDefault && it.state is PatchBundleSource.State.Missing }
                                            ?.let { remote -> { bundleToChangeLink = remote } },
                                        onOpenInBrowser = {
                                            openUrl((bundle as? RemotePatchBundle)?.browsePageUrl ?: SOURCE_REPO_URL)
                                        },
                                        onReportIssue = {
                                            openUrl((bundle as? RemotePatchBundle)?.issuesPageUrl ?: SOURCE_REPO_URL)
                                        },
                                        onShare = (bundle as? RemotePatchBundle)?.let { remote ->
                                            { shareText(remote.browsePageUrl) }
                                        },
                                        onExport = bundle.installedPatchesFile?.let { file ->
                                            { patchesExporter.export(file, bundle.exportFileName) }
                                        },
                                        onPrereleasesToggle = if (bundle.hasPrereleaseChannel) {
                                            { usePrerelease -> setPrerelease(listOf(bundle), usePrerelease) }
                                        } else null,
                                        onExperimentalVersionsToggle = if (bundle.offersExperimentalVersions(withExperimentalVersions)) {
                                            { useExperimental -> setExperimentalVersions(listOf(bundle), useExperimental) }
                                        } else null,
                                        autoUpdateEnabled = bundle is RemotePatchBundle &&
                                                bundle.uid.toString() !in autoUpdatesDisabled,
                                        loadingPaused = bundle.uid.toString() in loadingPausedUids,
                                        onLoadingPauseToggle = if (bundle is RemotePatchBundle) {
                                            { paused -> setLoadingPaused(listOf(bundle), paused) }
                                        } else null,
                                        onAutoUpdateToggle = if (bundle is RemotePatchBundle) {
                                            { enabled -> setAutoUpdate(listOf(bundle), enabled) }
                                        } else null,
                                        pinnedVersion = versionPins.firstOrNull { it.startsWith("${bundle.uid}|") }
                                            ?.let { (bundle as? JsonPatchBundle)?.endpointBranch },
                                        onSelectVersion = (bundle as? JsonPatchBundle)?.let { jsonBundle ->
                                            { bundleToSelectVersion = jsonBundle }
                                        },
                                        onDisable = { onToggleEnabled(listOf(bundle)) },
                                        onUpdate = { onUpdate(listOf(bundle)) },
                                        onRename = { onRename(bundle) },
                                        onDelete = { bundlesToDelete.value = listOf(bundle) }
                                    ),
                                    // Folded while reordering, so a card is dragged by its header alone
                                    expanded = !state.isReordering && (isSingleDefaultBundle ||
                                        bundle.uid in expandedBundleUids || (isTourRunning && isFirstCard)),
                                    onHeaderClick = when {
                                        state.isReordering -> null
                                        state.isSelecting -> toggleSelected
                                        isSingleDefaultBundle -> null
                                        else -> toggleExpanded
                                    },
                                    // The tour holds the first card open for its own steps, and a lone
                                    // source has its own card for everything a selection would offer
                                    onLongClick = selectOnLongPress.takeUnless {
                                        isTourRunning || state.isReordering || isSingleDefaultBundle
                                    },
                                    isSelectionMode = state.isSelecting,
                                    isSelected = state.selection.contains(bundle.uid),
                                    forceExpanded = isSingleDefaultBundle,
                                    isDragging = itemIsDragging,
                                    dragHandleModifier = if (state.isReordering) {
                                        Modifier.draggableHandle(
                                            onDragStarted = {
                                                isDragging = true
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragStopped = { isDragging = false }
                                        )
                                    } else null,
                                    onMove = if (state.isReordering) {
                                        { by -> moveSource(bundle.uid, by) }
                                    } else null,
                                    tour = onboardingState?.takeIf { isFirstCard },
                                    modifier = Modifier.zIndex(if (itemIsDragging) 1f else 0f)
                                )
                            }
                        }
                    }
                }
            }
        }

        ListScrollbar(
            listState = listState,
            modifier = Modifier.padding(insets.scrollbarPadding(bottom = listBottom)),
            alphabetTargets = sourceScrollTargets,
            alphabetMode = alphabetScrollMode
        )

        ScrollToTopButton(listState = listState, extraBottomPadding = listBottom)
    }

    // Delete confirmation dialog: one source is shown as itself, several are listed by name
    DialogHost(target = bundlesToShare.value?.takeIf { it.isNotEmpty() }) { bundles ->
        AppDialog(
            onDismissRequest = { bundlesToShare.value = null },
            title = stringResource(R.string.sources_management_share_title),
            description = stringResource(R.string.sources_management_share_description),
            footer = {
                AppDialogButtonRow(
                    primaryText = stringResource(R.string.sources_management_share_installed_versions),
                    onPrimaryClick = {
                        bundlesToShare.value = null
                        scope.launch {
                            runCatching { onCreateSourceShareText(bundles, true) }
                                .onSuccess(::shareText)
                                .onFailure { messages.show(R.string.sources_management_share_failed, it.message.orEmpty()) }
                        }
                    },
                    secondaryText = stringResource(R.string.sources_management_share_latest),
                    onSecondaryClick = {
                        bundlesToShare.value = null
                        scope.launch {
                            runCatching { onCreateSourceShareText(bundles, false) }
                                .onSuccess(::shareText)
                                .onFailure { messages.show(R.string.sources_management_share_failed, it.message.orEmpty()) }
                        }
                    }
                )
            }
        )
    }

    // Delete confirmation dialog: one source is shown as itself, several are listed by name
    DialogHost(target = bundlesToDelete.value.takeIf { it.isNotEmpty() }) { bundles ->
        val single = bundles.singleOrNull()
        ConfirmDialog(
            title = stringResource(R.string.delete),
            message = stringResource(R.string.sources_dialog_delete_confirm_body),
            primaryText = stringResource(R.string.delete),
            subject = single?.let { bundle ->
                {
                    ConfirmSubject(name = bundle.displayTitle) { modifier ->
                        BundleIcon(bundle = bundle, modifier = modifier)
                    }
                }
            },
            accentColor = single?.let { rememberSourceHeaderColor(it) },
            items = if (single == null) {
                bundles.map { ConfirmItem(MaterialSymbols.Rounded.Folder_code, it.displayTitle) }
            } else emptyList(),
            onDismiss = { bundlesToDelete.value = emptyList() },
            onConfirm = {
                onDelete(bundles)
                bundlesToDelete.value = emptyList()
                state.exitSelection()
            }
        )
    }

    if (showSourceGroupEditor) {
        AlertDialog(
            onDismissRequest = { showSourceGroupEditor = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (editingSourceGroupId == null) stringResource(R.string.npmorphe_source_groups_create_new)
                        else stringResource(R.string.npmorphe_source_groups_editing, sourceGroupName),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { editSourceGroup(null) }) {
                        Text("+ ${stringResource(R.string.npmorphe_source_groups_new)}")
                    }
                }
            },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            text = {
                Column(
                    Modifier.fillMaxWidth().widthIn(max = 720.dp).heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = sourceGroupName,
                        onValueChange = { sourceGroupName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.npmorphe_source_groups_name)) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = sourceGroupQuery,
                        onValueChange = { sourceGroupQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.npmorphe_source_groups_search)) },
                        singleLine = true
                    )
                    sourceGroups.forEach { group ->
                        Surface(
                            color = if (editingSourceGroupId == group.id) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (editingSourceGroupId == group.id) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                                Text(group.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                IconButton(onClick = { shareSourceGroup(group) }) {
                                    Icon(MaterialSymbols.Rounded.Share, contentDescription = stringResource(R.string.share))
                                }
                                IconButton(onClick = { editSourceGroup(group) }) {
                                    Icon(MaterialSymbols.Rounded.Edit, contentDescription = stringResource(R.string.rename))
                                }
                                IconButton(onClick = {
                                    persistSourceGroups(sourceGroups.filterNot { it.id == group.id })
                                    if (sourceGroupFilter == group.id) scope.launch { prefs.sourceGroupFilter.update("ALL") }
                                }) {
                                    Icon(MaterialSymbols.Rounded.Delete, contentDescription = stringResource(R.string.delete))
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.sources), style = MaterialTheme.typography.titleSmall)
                    sources.filter { sourceGroupQuery.isBlank() || it.displayTitle.contains(sourceGroupQuery, true) }.forEach { source ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Checkbox(
                                checked = source.uid in sourceGroupUids,
                                onCheckedChange = { checked ->
                                    sourceGroupUids = if (checked) sourceGroupUids + source.uid else sourceGroupUids - source.uid
                                }
                            )
                            Text(source.displayTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = sourceGroupName.isNotBlank(),
                    onClick = {
                        val id = editingSourceGroupId ?: java.util.UUID.randomUUID().toString()
                        val group = CustomSourceGroup(id, sourceGroupName.trim(), sourceGroupUids)
                        persistSourceGroups(sourceGroups.filterNot { it.id == id } + group)
                        editingSourceGroupId = null
                        sourceGroupName = ""
                        sourceGroupUids = emptySet()
                        showSourceGroupEditor = false
                    }
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    editingSourceGroupId = null
                    sourceGroupName = ""
                    sourceGroupUids = emptySet()
                    showSourceGroupEditor = false
                }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }

    if (showGroupMembershipPicker) {
        AlertDialog(
            onDismissRequest = { showGroupMembershipPicker = false },
            title = { Text(stringResource(R.string.npmorphe_source_groups_assign)) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (sourceGroups.isEmpty()) Text(stringResource(R.string.npmorphe_source_groups_empty))
                    sourceGroups.forEach { group ->
                        val allSelected = membershipSourceUids.isNotEmpty() && membershipSourceUids.all { it in group.sourceUids }
                        Surface(
                            color = if (allSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().combinedClickable(
                                onClick = {
                                    val currentGroups = editedSourceGroups ?: sourceGroups
                                    val currentGroup = currentGroups.firstOrNull { it.id == group.id } ?: group
                                    val selectedNow = membershipSourceUids.isNotEmpty() && membershipSourceUids.all { it in currentGroup.sourceUids }
                                    val next = if (selectedNow) currentGroup.sourceUids - membershipSourceUids else currentGroup.sourceUids + membershipSourceUids
                                    persistSourceGroups(currentGroups.map { if (it.id == group.id) it.copy(sourceUids = next) else it })
                                },
                                onLongClick = { editSourceGroup(group); showGroupMembershipPicker = false }
                            )
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = allSelected, onCheckedChange = null)
                                Text(group.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    sourceGroupUids = membershipSourceUids
                    editingSourceGroupId = null
                    sourceGroupName = ""
                    showGroupMembershipPicker = false
                    showSourceGroupEditor = true
                }) { Text(stringResource(R.string.npmorphe_source_groups_create)) }
            },
            dismissButton = { TextButton(onClick = { showGroupMembershipPicker = false }) { Text(stringResource(R.string.close)) } }
        )
    }

    if (quickEditGroupId != null) {
        AlertDialog(
            onDismissRequest = { quickEditGroupId = null },
            title = { Text(stringResource(R.string.npmorphe_source_groups_assign)) },
            text = {
                OutlinedTextField(
                    value = quickEditGroupName,
                    onValueChange = { quickEditGroupName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.npmorphe_source_groups_name)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = quickEditGroupName.isNotBlank(), onClick = {
                    val id = quickEditGroupId
                    if (id != null) persistSourceGroups(sourceGroups.map { if (it.id == id) it.copy(name = quickEditGroupName.trim()) else it })
                    quickEditGroupId = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val id = quickEditGroupId
                        if (id != null) persistSourceGroups(sourceGroups.filterNot { it.id == id })
                        scope.launch { prefs.sourceGroupFilter.update("ALL") }
                        quickEditGroupId = null
                    }) { Text(stringResource(R.string.delete)) }
                    TextButton(onClick = { quickEditGroupId = null }) { Text(stringResource(android.R.string.cancel)) }
                }
            }
        )
    }

    // Pre-release enable confirmation dialog, which a selection waits on as it does when deleting
    DialogHost(target = bundlesToConfirmPrerelease.value.takeIf { it.isNotEmpty() }) { bundles ->
        ConfirmDialog(
            title = stringResource(R.string.sources_prerelease_warning_title),
            message = stringResource(R.string.sources_prerelease_warning_message),
            primaryText = stringResource(R.string.enable),
            isPrimaryDestructive = false,
            onDismiss = { bundlesToConfirmPrerelease.value = emptyList() },
            onConfirm = {
                bundlesToConfirmPrerelease.value = emptyList()
                applyPrerelease(bundles, true)
                state.exitSelection()
            }
        )
    }

    // New signing key confirmation dialog
    DialogHost(target = bundleToTrustKey) { bundle ->
        SigningKeyTrustDialog(
            bundle = bundle,
            trustedKey = bundle.signingKeyFingerprint,
            newKey = (metadataFetchErrors[bundle.uid] as? PatchBundleSignerChangedException)?.signerFingerprint,
            onTrust = {
                bundleToTrustKey = null
                scope.launch { patchBundleRepository.trustNewSigningKey(bundle) }
            },
            onDismiss = { bundleToTrustKey = null }
        )
    }

    // Link change dialog, for a source that could not download from the link it was added with
    DialogHost(target = bundleToChangeLink) { bundle ->
        ChangeSourceLinkDialog(
            initialValue = patchBundleRepository.typedRemoteLink(bundle).bareLink(),
            onCheckUrl = { patchBundleRepository.checkRemoteUrl(it, replacing = bundle) },
            onDismissRequest = { bundleToChangeLink = null },
            onConfirm = { url ->
                bundleToChangeLink = null
                scope.launch { patchBundleRepository.changeRemoteLink(bundle, url) }
            }
        )
    }

    DialogHost(target = bundleToSelectVersion) { bundle ->
        SourceVersionPickerDialog(
            source = bundle,
            tags = availableVersionTags,
            loading = loadingVersionTags,
            onSelect = { tag ->
                val remaining = versionsToSelect.dropWhile { it.uid != bundle.uid }.drop(1)
                versionsToSelect = remaining
                bundleToSelectVersion = remaining.firstOrNull()
                scope.launch { patchBundleRepository.pinSourceVersion(bundle.uid, tag) }
            },
            onDismiss = {
                bundleToSelectVersion = null
                versionsToSelect = emptyList()
            }
        )
    }

    // Patches dialog
    DialogHost(target = bundleToShowPatches.value) { src ->
        BundlePatchesDialog(
            onDismissRequest = { bundleToShowPatches.value = null },
            src = src,
            initialQuery = search.query
        )
    }

    DialogHost(target = bundleToShowApps.value) { src ->
        SourceAppsDialog(
            onDismissRequest = { bundleToShowApps.value = null },
            src = src,
            initialQuery = search.query
        )
    }

    // Outdated manager dialog, shared with the pre-flight check done when patching starts
    DialogHost(target = bundleRequiringManagerUpdate) { bundle ->
        IncompatiblePatcherVersionDialog(
            bundleName = bundle.displayTitle,
            requiredVersion = bundle.requiredPatcherVersion.orEmpty(),
            onDismiss = { bundleRequiringManagerUpdate = null }
        )
    }

    // Changelog dialog
    BundleChangelogHost(
        request = bundleToShowChangelogUid?.let { BundleChangelogRequest(it) },
        sources = sources,
        onDismissRequest = { bundleToShowChangelogUid = null }
    )
}

private fun List<PatchBundleSource>.sortedForSourceSort(
    sortMode: SourceBundleSortMode,
    manualOrder: List<Int>,
    appCounts: Map<Int, SourceAppCount>,
    patchCounts: Map<Int, Int>
): List<PatchBundleSource> = when (sortMode) {
    SourceBundleSortMode.MANUAL -> {
        val byUid = associateBy { it.uid }
        val ordered = manualOrder.mapNotNull { uid -> byUid[uid] }
        val orderedUids = ordered.map { it.uid }.toSet()
        ordered + filter { it.uid !in orderedUids }
    }

    SourceBundleSortMode.LAST_UPDATED -> sortedWith(
        compareByDescending<PatchBundleSource> { it.releasedAt ?: 0L }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.NAME_ASC -> sortedWith(
        compareBy<PatchBundleSource> { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.NAME_DESC -> sortedWith(
        compareByDescending<PatchBundleSource> { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.ENABLED_FIRST -> sortedWith(
        compareByDescending<PatchBundleSource> { it.enabled }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.SIZE_SMALLEST -> sortedWith(
        compareBy<PatchBundleSource> { if (it.patchesJarFile.exists()) 0 else 1 }
            .thenBy { if (it.patchesJarFile.exists()) it.patchesJarFile.length() else Long.MAX_VALUE }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.SIZE_LARGEST -> sortedWith(
        compareBy<PatchBundleSource> { if (it.patchesJarFile.exists()) 0 else 1 }
            .thenByDescending { if (it.patchesJarFile.exists()) it.patchesJarFile.length() else 0L }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.APPS -> sortedWith(
        compareByDescending<PatchBundleSource> { appCounts[it.uid]?.listed ?: 0 }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.PATCHES -> sortedWith(
        compareByDescending<PatchBundleSource> { patchCounts[it.uid] ?: 0 }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )

    SourceBundleSortMode.DISABLED_APPS -> sortedWith(
        compareByDescending<PatchBundleSource> {
            val counts = appCounts[it.uid]
            (counts?.listed ?: 0) - (counts?.brought ?: 0)
        }
            .thenBy { it.sourceSortTitle() }
            .thenBy { it.uid }
    )
}

private fun PatchBundleSource.sourceSortTitle(): String =
    displayTitle.lowercase(Locale.ROOT)

/** Whether the source's own name answers to a search query, before its patches are consulted. */
private fun PatchBundleSource.matchesQuery(query: String): Boolean =
    displayTitle.contains(query, ignoreCase = true) || name.contains(query, ignoreCase = true)

private fun List<PatchBundleSource>.uids() = mapTo(mutableSetOf()) { it.uid }

/**
 * Whether the experimental app versions switch is offered for the source, given the uids of the
 * sources [withExperimentalVersions] declaring any. One with a pre-release channel offers it only
 * while on that channel.
 */
internal fun PatchBundleSource.offersExperimentalVersions(withExperimentalVersions: Set<Int>) =
    uid in withExperimentalVersions && (!hasPrereleaseChannel || usesPrerelease)

/**
 * Apps a source still [brought] to the home screen, out of all it [listed], and how many of them
 * were left out on arrival without the user having looked yet. None listed drops the card's row.
 */
private data class SourceAppCount(val brought: Int, val listed: Int, val unseen: Int) {
    companion object {
        val NONE = SourceAppCount(0, 0, 0)
    }
}

/** The apps and patches of a source the page's search finds, at least one of them above zero. */
private data class SourceSearchMatches(val apps: Int, val patches: Int)

/** What a source card reports about its source, beyond the source itself. */
private data class SourceCardInfo(
    val patchCount: Int,
    /** What the page's search finds in the source, or null while it finds nothing there. */
    val searchMatches: SourceSearchMatches?,
    val appCount: SourceAppCount,
    val isUpdating: Boolean,
    val metadataFetchError: Throwable?,
    val blockedInfo: BlocklistRepository.BlockedEntry?,
    val useExperimentalVersions: Boolean
)

/**
 * What a source card's controls do. A null toggle, [onShare], [onExport] or [onChangeLink] leaves
 * its control out.
 */
private class SourceCardActions(
    val onPatchesClick: () -> Unit,
    val onAppsClick: () -> Unit,
    val onVersionClick: () -> Unit,
    val onOutdatedManagerClick: () -> Unit,
    val onReviewSigningKey: () -> Unit,
    val onChangeLink: (() -> Unit)?,
    val onOpenInBrowser: () -> Unit,
    val onReportIssue: () -> Unit,
    val onShare: (() -> Unit)?,
    val onExport: (() -> Unit)?,
    val onPrereleasesToggle: ((Boolean) -> Unit)?,
    val onExperimentalVersionsToggle: ((Boolean) -> Unit)?,
    val autoUpdateEnabled: Boolean,
    val onAutoUpdateToggle: ((Boolean) -> Unit)?,
    val loadingPaused: Boolean,
    val onLoadingPauseToggle: ((Boolean) -> Unit)?,
    val pinnedVersion: String?,
    val onSelectVersion: (() -> Unit)?,
    val onDisable: () -> Unit,
    val onUpdate: () -> Unit,
    val onRename: () -> Unit,
    val onDelete: () -> Unit
)

@Composable
private fun DialogHostScope.SourceVersionPickerDialog(
    source: JsonPatchBundle,
    tags: List<String>,
    loading: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.sources_management_select_version),
        description = stringResource(R.string.sources_management_select_version_description),
        footer = {
            AppDialogButtonRow(
                primaryText = stringResource(R.string.close),
                onPrimaryClick = onDismiss
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
        ) {
            when {
                loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                tags.isEmpty() -> Text(
                    text = stringResource(R.string.sources_management_version_tags_unavailable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> tags.forEach { tag ->
                    SettingsItem(
                        onClick = { onSelect(tag) },
                        title = tag,
                        subtitle = if (source.endpointBranch == tag) {
                            stringResource(R.string.sources_management_version_selected)
                        } else null,
                        icon = if (source.endpointBranch == tag) MaterialSymbols.Rounded.Lock
                        else MaterialSymbols.Rounded.History,
                        trailingContent = null
                    )
                }
            }
        }
    }
}

/** Rows of the first card the tour points at. */
private val SourceTourTargets = setOf(
    TourTarget.SOURCE_PATCHES,
    TourTarget.SOURCE_VERSION,
    TourTarget.SOURCE_APPS,
    TourTarget.SOURCE_PRERELEASE
)

/** How far a folded card of a source switched off fades back from the ones that are on. */
private const val DISABLED_CARD_ALPHA = 0.5f

/**
 * How far a source's color is taken down for its card. It comes off the source's icon at full
 * strength, where an app's is picked for a card to begin with.
 */
private const val SOURCE_CARD_COLOR_DEPTH = 0.35f

/**
 * Card for individual bundle management.
 *
 * @param onHeaderClick What a tap on the header does, folding the card or picking it, or null
 *   while it does nothing.
 * @param onLongClick Starts or adds to a selection, or null while there is none to make.
 * @param dragHandleModifier Set while the sources are being reordered, which a handle takes the
 *   header's end for.
 * @param onMove Moves the source by that many places, set while reordering, for a screen reader
 *   to do without the drag.
 */
@Composable
private fun BundleManagementCard(
    bundle: PatchBundleSource,
    info: SourceCardInfo,
    actions: SourceCardActions,
    expanded: Boolean,
    onHeaderClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    forceExpanded: Boolean = false,
    isDragging: Boolean = false,
    dragHandleModifier: Modifier? = null,
    onMove: ((Int) -> Unit)? = null,
    // Set on the card the tour points into
    tour: OnboardingState? = null
) {
    // Localized strings for accessibility
    val expandedState = stringResource(R.string.expanded)
    val collapsedState = stringResource(R.string.collapsed)
    val enabledState = stringResource(R.string.enabled)
    val disabledState = stringResource(R.string.disabled)
    val openInBrowser = stringResource(R.string.sources_management_open_in_browser)
    val reportIssue = stringResource(R.string.sources_management_report_issue)
    val share = stringResource(R.string.share)
    val exportPatches = stringResource(R.string.sources_management_export_patches)
    val copy = stringResource(R.string.copy)
    val copyToClipboard = rememberCopyToClipboard()
    // The badge leads to the list holding what it counts, the apps when the search names any
    val matchedApps = (info.searchMatches?.apps ?: 0) > 0
    val searchMatchesLabel = stringResource(if (matchedApps) R.string.sources_apps else R.string.patches)
    val onShowSearchMatches = if (matchedApps) actions.onAppsClick else actions.onPatchesClick
    val selectLabel = stringResource(R.string.accessibility_select_source)
    val moveUpLabel = stringResource(R.string.accessibility_move_up)
    val moveDownLabel = stringResource(R.string.accessibility_move_down)

    val isBlocked = info.blockedInfo != null
    val isEnabled = bundle.enabled && !isBlocked
    val isMissing = bundle.state is PatchBundleSource.State.Missing
    val isUnavailable = info.metadataFetchError != null || (isMissing && !actions.loadingPaused)
    val signingKeyChanged = info.metadataFetchError is PatchBundleSignerChangedException

    val problem = sourceProblem(bundle, isBlocked, signingKeyChanged, isUnavailable)

    // A glass card like an app's on the home screen, in one color rather than a gradient: the
    // source's own while it works, after the card colors the appearance settings pick, the
    // problem's while it does not, and none once switched off. A problem fills the card with its
    // tone's container, the shade the theme pairs with surfaces rather than with text
    val accentColor = usableAppAccent(rememberBundleAccent(bundle).takeIf { isEnabled && problem == null })
    val baseStyle = glassCardStyle()
    val problemFill = problem?.tone?.container
    val tint = problemFill
        ?: accentColor?.let { baseStyle.flatColor(it.darken(SOURCE_CARD_COLOR_DEPTH)) }
    val cardStyle = baseStyle.onFill(tint)
    // A container is already the shade meant to lie under content, and see-through it washes out
    // on a light background, so a problem's is laid down whole rather than as glass
    val cardColor = problemFill?.takeUnless { cardStyle.monochrome } ?: cardStyle.flatFill(tint)
    val animatedColor by animateColorAsState(cardColor, label = "bundle_card_color")
    // The color stays on the header, laid down opaque as it shows over the page, and the card
    // under it is plain, where the panels and controls opening in it were drawn to stand out. The
    // plain fill is the card's own rather than the opening body's, which fades in while the card
    // is already growing and would let the color through until it had
    val headerColor = animatedColor.compositeOpaqueOver(MaterialTheme.colorScheme.background)
    val bodyColor = cardFill()
    // The edge as it shows along the header, so it runs on past the body in the same color
    val edgeColor = cardStyle.flatEdgeColor.compositeOpaqueOver(headerColor)

    // A source switched off steps back from the list, and comes forward again while opened to be
    // worked on, which its switch back on is part of
    val cardAlpha by animateFloatAsState(
        targetValue = if (!bundle.enabled && !expanded) DISABLED_CARD_ALPHA else 1f,
        label = "bundle_card_alpha"
    )

    // Whether a tap on the header folds the card, rather than picks it or does nothing mid-reorder
    val folds = !forceExpanded && !isSelectionMode && dragHandleModifier == null
    val headerInteraction = remember { MutableInteractionSource() }

    val scale by animateFloatAsState(
        targetValue = if (isDragging) 1.03f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "bundle_card_scale"
    )

    SelectableCard(
        modifier = modifier,
        isSelected = isSelected,
        isSelectionMode = isSelectionMode
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = cardAlpha },
            shape = RoundedCornerShape(cardStyle.cardRadius),
            color = bodyColor,
            // The header draws in the card style's colors, and the body on its plain fill
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = CardBorder.of(edgeColor)
        ) {
            ProvideCardAccent(accentColor, bodyColor) {
                // Build content description
                val contentDesc = remember(bundle.displayTitle, isEnabled, expanded, folds) {
                    buildString {
                        append(bundle.displayTitle)
                        append(", ")
                        if (isEnabled) {
                            append(enabledState)
                        } else {
                            append(disabledState)
                        }
                        if (folds) {
                            append(", ")
                            append(if (expanded) expandedState else collapsedState)
                        }
                    }
                }

                Column {
                    // Click target only on the header so expanded children stay independently focusable for screen readers
                    // What the header holds keeps apart from the header's own fill rather than the body's
                    CompositionLocalProvider(LocalCardBackground provides headerColor) {
                        BundleCardHeader(
                            bundle = bundle,
                            cardStyle = cardStyle,
                            expanded = expanded,
                            showChevron = !forceExpanded,
                            selected = isSelected.takeIf { isSelectionMode },
                            dragHandleModifier = dragHandleModifier,
                            enabled = isEnabled,
                            autoUpdateEnabled = actions.autoUpdateEnabled,
                            loadingPaused = actions.loadingPaused,
                            metadataFetchError = info.metadataFetchError,
                            problem = problem,
                            blockedInfo = info.blockedInfo,
                            searchMatches = info.searchMatches,
                            onShowSearchMatches = onShowSearchMatches,
                            modifier = Modifier
                                .background(headerColor)
                                .padding(horizontal = cardStyle.contentPadding)
                                .then(
                                    if (onHeaderClick != null || onLongClick != null) {
                                        Modifier.combinedClickable(
                                            // The card answers a tap by folding
                                            indication = shapedIndication(
                                                RoundedCornerShape(Defaults.CornerMedium),
                                                press = false
                                            ),
                                            interactionSource = headerInteraction,
                                            onClick = { onHeaderClick?.invoke() },
                                            onLongClick = onLongClick
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .semantics(mergeDescendants = true) {
                                    if (isSelectionMode) {
                                        selected = isSelected
                                    } else if (folds) {
                                        role = Role.Button
                                        stateDescription = if (expanded) expandedState else collapsedState
                                    }
                                    this.contentDescription = contentDesc
                                    customActions = buildList {
                                        // The match badge is a tap target the merged node swallows otherwise
                                        if (info.searchMatches != null) {
                                            add(CustomAccessibilityAction(searchMatchesLabel) { onShowSearchMatches(); true })
                                        }
                                        // A long press is the only way into a selection, which a
                                        // screen reader cannot announce on its own
                                        if (onLongClick != null && !isSelectionMode) {
                                            add(CustomAccessibilityAction(selectLabel) { onLongClick(); true })
                                        }
                                        if (onMove != null) {
                                            add(CustomAccessibilityAction(moveUpLabel) { onMove(-1); true })
                                            add(CustomAccessibilityAction(moveDownLabel) { onMove(1); true })
                                        }
                                    }
                                }
                        )
                    }

                    // Expanded content
                    ListRowFold(visible = expanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(cardStyle.contentPadding),
                            verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)
                        ) {
                            Column {
                                // Blocked source banner (shown when the source appears on the remote blocklist)
                                val blockedLabel = stringResource(R.string.sources_management_source_blocked_badge)
                                val blockedReason = info.blockedInfo?.reason?.trim()?.takeIf { it.isNotEmpty() }
                                    ?.replaceFirstChar { it.uppercaseChar() }
                                CardNotice(
                                    visible = info.blockedInfo != null,
                                    text = if (blockedReason != null) "$blockedLabel: $blockedReason" else blockedLabel,
                                    icon = SourceProblem.Blocked.icon
                                )

                                // Metadata unavailable hint (shown when patches-bundle.json / remote fetch failed)
                                CardNotice(
                                    visible = isUnavailable && !signingKeyChanged,
                                    text = stringResource(
                                        when {
                                            actions.onChangeLink != null -> R.string.sources_management_metadata_unavailable_hint_missing_editable
                                            isMissing -> R.string.sources_management_metadata_unavailable_hint_missing
                                            else -> R.string.sources_management_metadata_unavailable_hint
                                        }
                                    ),
                                    icon = if (isMissing) SourceProblem.Missing.icon else SourceProblem.Unavailable.icon,
                                    onClick = actions.onChangeLink
                                )

                                // Signing key hint (shown when an update was refused for its signer)
                                CardNotice(
                                    visible = signingKeyChanged,
                                    text = stringResource(R.string.sources_management_signing_key_changed_hint),
                                    icon = SourceProblem.SigningKeyChanged.icon,
                                    onClick = actions.onReviewSigningKey
                                )

                                // Held back hint (shown when reading the source killed the process)
                                CardNotice(
                                    visible = bundle.isHeldBack,
                                    text = stringResource(R.string.sources_management_held_back_hint),
                                    icon = SourceProblem.HeldBack.icon
                                )

                                // Outdated manager hint
                                CardNotice(
                                    visible = bundle.requiresManagerUpdate,
                                    text = stringResource(
                                        R.string.sources_management_outdated_manager_hint,
                                        bundle.requiredPatcherVersion.orEmpty(),
                                        BuildConfig.VERSION_NAME,
                                        BuildConfig.PATCHER_VERSION
                                    ),
                                    icon = SourceProblem.OutdatedManager.icon,
                                    onClick = actions.onOutdatedManagerClick
                                )

                                // What the source holds, in one panel the way the app details list theirs
                                InfoPanel {
                                    InfoRow(
                                        modifier = Modifier.tourTarget(TourTarget.SOURCE_PATCHES, tour),
                                        icon = MaterialSymbols.Rounded.Info,
                                        label = stringResource(R.string.patches),
                                        value = info.searchMatches?.patches?.takeIf { it > 0 }
                                            ?.let { matched -> "$matched/${info.patchCount}" }
                                            ?: info.patchCount.toString(),
                                        onClick = actions.onPatchesClick,
                                        // A disabled source still lists what it holds, which is what the
                                        // decision to switch it back on is made on. A blocked one does not,
                                        // and neither does one whose patches never loaded
                                        enabled = !isBlocked && !info.isUpdating && info.patchCount > 0
                                    )

                                    SettingsDivider()

                                    InfoRow(
                                        modifier = Modifier.tourTarget(TourTarget.SOURCE_VERSION, tour),
                                        icon = MaterialSymbols.Rounded.Update,
                                        label = stringResource(R.string.version),
                                        value = bundle.version?.normalizeVersion()?.isolateLtr() ?: "N/A",
                                        onClick = actions.onVersionClick,
                                        enabled = !info.isUpdating,
                                        copyText = bundle.version?.normalizeVersion()
                                    )

                                    bundle.signingKeyFingerprint?.let { fingerprint ->
                                        SettingsDivider()

                                        InfoRow(
                                            icon = MaterialSymbols.Rounded.Verified,
                                            label = stringResource(R.string.sources_management_signed_by),
                                            value = fingerprint,
                                            // The whole key, which is what a developer publishes to compare against
                                            onClick = { bundle.signingKey?.let(copyToClipboard) },
                                            trailing = {
                                                Icon(
                                                    imageVector = MaterialSymbols.Rounded.Content_copy,
                                                    contentDescription = copy,
                                                    modifier = Modifier.size(Defaults.IconSizeSmall),
                                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                                )
                                            }
                                        )
                                    }

                                    // Apps, for any source naming some. It is also the one way back from an
                                    // app kept from the source that does not depend on which mode the user
                                    // patches in
                                    val (broughtApps, listedApps, unseenApps) = info.appCount
                                    if (listedApps > 0) {
                                        SettingsDivider()

                                        val count = if (broughtApps < listedApps) {
                                            "$broughtApps/$listedApps"
                                        } else {
                                            listedApps.toString()
                                        }
                                        InfoRow(
                                            modifier = Modifier.tourTarget(TourTarget.SOURCE_APPS, tour),
                                            icon = MaterialSymbols.Rounded.Apps,
                                            label = stringResource(R.string.sources_apps),
                                            value = if (unseenApps > 0) {
                                                pluralStringResource(R.plurals.sources_apps_count_with_new, unseenApps, count, unseenApps)
                                            } else {
                                                count
                                            },
                                            onClick = actions.onAppsClick,
                                            enabled = !info.isUpdating
                                        )
                                    }
                                }
                            }

                            // Repository actions, as wide as the four pill action bar below. Connected,
                            // since every one of them leads out to the repository or keeps what it published
                            if (bundle is RemotePatchBundle) {
                                ActionPillRow(
                                    modifier = Modifier.padding(vertical = Defaults.SpaceExtraSmall),
                                    spacing = ButtonGroupDefaults.ConnectedSpaceBetween,
                                    stretchLabelsTo = 4
                                ) {
                                    ActionPillButton(
                                        onClick = actions.onOpenInBrowser,
                                        icon = MaterialSymbols.Rounded.Open_in_new.autoMirrored,
                                        contentDescription = openInBrowser + " " + bundle.displayTitle,
                                        label = openInBrowser,
                                        shape = ConnectedShapes.Pill.leading
                                    )

                                    if (actions.onShare != null) {
                                        ActionPillButton(
                                            onClick = actions.onShare,
                                            icon = MaterialSymbols.Rounded.Share,
                                            contentDescription = share + " " + bundle.displayTitle,
                                            tooltip = share,
                                            shape = ConnectedShapes.Pill.middle
                                        )
                                    }

                                    if (actions.onExport != null) {
                                        ActionPillButton(
                                            onClick = actions.onExport,
                                            icon = MaterialSymbols.Rounded.Save,
                                            contentDescription = exportPatches + " " + bundle.displayTitle,
                                            tooltip = exportPatches,
                                            // An update swaps the file out from under the copy
                                            enabled = !info.isUpdating,
                                            shape = ConnectedShapes.Pill.middle
                                        )
                                    }

                                    ActionPillButton(
                                        onClick = actions.onReportIssue,
                                        icon = MaterialSymbols.Rounded.Bug_report,
                                        contentDescription = reportIssue + " " + bundle.displayTitle,
                                        tooltip = reportIssue,
                                        shape = ConnectedShapes.Pill.trailing
                                    )
                                }
                            }

                            SettingsDivider(fullWidth = true)

                            if (actions.onPrereleasesToggle != null || actions.onExperimentalVersionsToggle != null ||
                                actions.onSelectVersion != null
                            ) {
                                // Grouped apart from the card's spaced column, so the experimental toggle
                                // brings its gap along as it folds in rather than the column opening it at once
                                Column {
                                    // Pre-release toggle, for a source with a pre-release channel
                                    if (actions.onPrereleasesToggle != null) {
                                        ToggleRow(
                                            title = stringResource(R.string.sources_management_prerelease_toggle),
                                            description = stringResource(R.string.sources_management_prerelease_toggle_description),
                                            checked = bundle.usesPrerelease,
                                            onCheckedChange = actions.onPrereleasesToggle,
                                            enabled = !info.isUpdating,
                                            isLoading = info.isUpdating,
                                            showDivider = false,
                                            rowModifier = Modifier.tourTarget(TourTarget.SOURCE_PRERELEASE, tour)
                                        )
                                    }

                                    // Experimental versions toggle, see offersExperimentalVersions
                                    ListRowFold(visible = actions.onExperimentalVersionsToggle != null) {
                                        ToggleRow(
                                            title = stringResource(R.string.sources_management_experimental_versions_toggle),
                                            description = stringResource(R.string.sources_management_experimental_versions_toggle_description),
                                            checked = info.useExperimentalVersions,
                                            onCheckedChange = { actions.onExperimentalVersionsToggle?.invoke(it) },
                                            modifier = Modifier.padding(
                                                top = if (actions.onPrereleasesToggle != null) Defaults.SpaceSmall else 0.dp
                                            ),
                                            showDivider = false
                                        )
                                    }

                                    ListRowFold(visible = actions.onSelectVersion != null) {
                                        SettingsItem(
                                            onClick = { actions.onSelectVersion?.invoke() },
                                            title = stringResource(R.string.sources_management_select_version),
                                            subtitle = actions.pinnedVersion?.let {
                                                stringResource(R.string.sources_management_version_pinned, it)
                                            } ?: bundle.version?.let {
                                                stringResource(R.string.sources_management_version_installed, it)
                                            } ?: stringResource(R.string.sources_management_version_unavailable),
                                            icon = MaterialSymbols.Rounded.History,
                                            modifier = Modifier.padding(
                                                top = if (actions.onPrereleasesToggle != null ||
                                                    actions.onExperimentalVersionsToggle != null ||
                                                    actions.onLoadingPauseToggle != null
                                                ) Defaults.SpaceSmall else 0.dp
                                            )
                                        )
                                    }
                                }

                                SettingsDivider(fullWidth = true)
                            }

                            // Action bar
                            ActionPillRow(modifier = Modifier.padding(top = Defaults.SpaceExtraSmall)) {
                                if (!forceExpanded) {
                                    val disableEnableVerb = stringResource(
                                        if (bundle.enabled) R.string.disable else R.string.enable
                                    )
                                    val disableEnableDesc = disableEnableVerb + " " + bundle.displayTitle
                                    val disableDone = stringResource(
                                        if (bundle.enabled) R.string.sources_management_source_disabled
                                        else R.string.sources_management_source_enabled
                                    )

                                    // Disable button
                                    ActionPillButton(
                                        onClick = actions.onDisable,
                                        icon = if (bundle.enabled) MaterialSymbols.Rounded.Block else MaterialSymbols.Rounded.Check_circle,
                                        contentDescription = disableEnableDesc,
                                        tooltip = disableEnableVerb,
                                        confirmation = disableDone,
                                        enabled = !isBlocked
                                    )
                                }

                                val isLocal = bundle is LocalPatchBundle
                                if (bundle is RemotePatchBundle || isLocal) {
                                    val updateVerb = stringResource(R.string.update)
                                    val updateDesc = updateVerb + " " + bundle.displayTitle
                                    val updateStarted = stringResource(R.string.sources_management_source_updating)
                                    // Update button. A local source has nothing to fetch from, so it asks
                                    // for a replacement file instead and reports progress once one is picked
                                    ActionPillButton(
                                        onClick = actions.onUpdate,
                                        icon = MaterialSymbols.Rounded.Refresh,
                                        contentDescription = updateDesc,
                                        tooltip = updateVerb,
                                        confirmation = updateStarted.takeUnless { isLocal },
                                        enabled = !isBlocked
                                    )
                                }

                                if (actions.onAutoUpdateToggle != null) {
                                    val autoUpdateVerb = stringResource(
                                        if (actions.autoUpdateEnabled) R.string.sources_management_auto_update_disable
                                        else R.string.sources_management_auto_update_enable
                                    )
                                    ActionPillButton(
                                        onClick = { actions.onAutoUpdateToggle.invoke(!actions.autoUpdateEnabled) },
                                        icon = MaterialSymbols.Rounded.Update,
                                        contentDescription = "$autoUpdateVerb ${bundle.displayTitle}",
                                        tooltip = autoUpdateVerb,
                                        label = autoUpdateVerb
                                    )
                                }

                                if (actions.onLoadingPauseToggle != null) {
                                    val loadingVerb = stringResource(
                                        if (actions.loadingPaused) R.string.npmorphe_source_resume_loading_action
                                        else R.string.npmorphe_source_loading_pause_action
                                    )
                                    ActionPillButton(
                                        onClick = { actions.onLoadingPauseToggle.invoke(!actions.loadingPaused) },
                                        icon = if (actions.loadingPaused) MaterialSymbols.Rounded.Play_arrow
                                            else MaterialSymbols.Rounded.Pause,
                                        contentDescription = "$loadingVerb ${bundle.displayTitle}",
                                        tooltip = loadingVerb,
                                        label = loadingVerb
                                    )
                                }

                                if (!bundle.isDefault) {
                                    val renameVerb = stringResource(R.string.rename)
                                    val deleteVerb = stringResource(R.string.delete)
                                    val renameDesc = renameVerb + " " + bundle.displayTitle
                                    val deleteDesc = deleteVerb + " " + bundle.displayTitle
                                    // Rename button
                                    ActionPillButton(
                                        onClick = actions.onRename,
                                        icon = MaterialSymbols.Rounded.Edit,
                                        contentDescription = renameDesc,
                                        tooltip = renameVerb
                                    )

                                    // Delete button
                                    ActionPillButton(
                                        onClick = actions.onDelete,
                                        icon = MaterialSymbols.Rounded.Delete,
                                        contentDescription = deleteDesc,
                                        tooltip = deleteVerb,
                                        destructive = true
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BundleCardHeader(
    bundle: PatchBundleSource,
    cardStyle: GlassCardStyle,
    expanded: Boolean,
    showChevron: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    metadataFetchError: Throwable? = null,
    /** The most pressing problem with the source, named while the card is folded. */
    problem: SourceProblem? = null,
    blockedInfo: BlocklistRepository.BlockedEntry? = null,
    searchMatches: SourceSearchMatches? = null,
    onShowSearchMatches: (() -> Unit)? = null,
    // Whether the card is picked, null outside a selection. Marked where the chevron sits
    selected: Boolean? = null,
    // Set while reordering, which puts the drag handle where the chevron sits
    dragHandleModifier: Modifier? = null,
    autoUpdateEnabled: Boolean = true,
    loadingPaused: Boolean = false,
) {
    // Version • date
    // When showChevron=false (single bundle): show only date, no version.
    // When showChevron=true (multiple bundles): show version • date.
    val timestamp = bundle.releasedAt
    val versionText = if (showChevron) bundle.version?.normalizeVersion() else null
    val subtitle = remember(versionText, timestamp) {
        listOfNotNull(versionText, timestamp?.let { getRelativeTimeString(it) }).joinToString(" • ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = cardStyle.cardHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(cardStyle.contentSpacing)
    ) {
        // The corner says where the source comes from, or that it is switched off while its card is
        // folded and faded back. Opened, the switch says that, so the corner goes back to the origin.
        // A lone source, whose card stays open, has no other to be told apart from, so it goes bare
        val switchedOff = !enabled && !expanded && blockedInfo == null
        MarkedIcon(
            mark = when {
                switchedOff -> MaterialSymbols.Rounded.Power_settings_new
                showChevron -> bundle.sourceType.icon
                else -> null
            },
            markColor = cardStyle.markContainerColor,
            markSize = cardStyle.markSize,
            markContentColor = cardStyle.chipContentColor,
            iconSize = cardStyle.iconSize,
            contentFraction = AppIconContentFraction
        ) {
            // As large as an app's icon on its card, which leaves the same margin to its square
            BundleIcon(
                bundle = bundle,
                enabled = enabled,
                metadataFetchError = metadataFetchError,
                modifier = Modifier
                    .wrapContentSize()
                    .fillMaxSize(AppIconContentFraction)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(cardStyle.textSpacing)
        ) {
            // A name or version too long for the card scrolls through once the card is opened, so
            // it can be read in full there, and stays cut short in the list
            Text(
                text = bundle.displayTitle,
                style = cardStyle.titleStyle,
                color = cardStyle.titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.marquee(enabled = expanded)
            )

            // Opened, the card tells each problem in a notice of its own, so the badge leaves it to them
            val shownProblem = problem.takeUnless { expanded }

            // Badge height is reserved whether a badge is showing, so the name above stays put
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBadgeHeight),
                horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // A folded card naming a problem gives it the version's place, faded through where
                // the version was rather than grown over it. The version and date are back in the
                // header and the body once the card is opened
                AnimatedContent(
                    targetState = shownProblem,
                    modifier = Modifier.weight(1f),
                    transitionSpec = Animations.fadeThrough(),
                    contentAlignment = Alignment.CenterStart,
                    label = "bundle_subtitle_problem"
                ) { shown ->
                    if (shown == null) {
                        // A search badge squeezes it in the list too, so it scrolls through there as well
                        Text(
                            text = subtitle,
                            style = cardStyle.subtitleStyle,
                            color = cardStyle.subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.marquee(enabled = expanded || searchMatches != null)
                        )
                    } else {
                        // As wide as its label, rather than the whole place it stands in
                        StatusBadge(
                            text = stringResource(shown.label),
                            modifier = Modifier.wrapContentWidth(Alignment.Start),
                            icon = shown.icon,
                            containerColor = cardStyle.chipContainerColor,
                            contentColor = cardStyle.chipContentColor
                        )
                    }
                }

                // What the search found inside the source, pinned to the card edge like on an app
                // card. Matching apps win over patches, as they answer the query more directly. It
                // swaps in without an animation of its own, since the list behind it is already
                // re-ordering on every keystroke
                if (searchMatches != null) {
                    val (count, plural) = if (searchMatches.apps > 0) {
                        searchMatches.apps to R.plurals.home_category_app_count
                    } else {
                        searchMatches.patches to R.plurals.patch_count
                    }
                    StatusBadge(
                        text = pluralStringResource(plural, count, count.toString()),
                        icon = MaterialSymbols.Rounded.Search,
                        containerColor = cardStyle.chipContainerColor,
                        contentColor = cardStyle.chipContentColor,
                        onClick = onShowSearchMatches
                    )
                }
                if (bundle is RemotePatchBundle && !autoUpdateEnabled) {
                    StatusBadge(
                        text = stringResource(R.string.npmorphe_source_update_off_badge),
                        icon = MaterialSymbols.Rounded.Update,
                        containerColor = cardStyle.chipContainerColor,
                        contentColor = cardStyle.chipContentColor
                    )
                }
                if (bundle is RemotePatchBundle && loadingPaused) {
                    StatusBadge(
                        text = stringResource(R.string.npmorphe_source_loading_paused_badge),
                        icon = MaterialSymbols.Rounded.Pause,
                        containerColor = cardStyle.chipContainerColor,
                        contentColor = cardStyle.chipContentColor
                    )
                }
                // Report the actual downloaded patch bundle size, not the repository's
                // advertised release size. Missing bundles are called out explicitly.
                val downloadedBundleSize = bundle.patchesJarFile.takeIf { it.isFile }?.length()
                val context = LocalContext.current
                val sizeLabel = downloadedBundleSize?.let(context::formatBytes)
                    ?: stringResource(R.string.sources_management_not_downloaded)
                StatusBadge(
                    text = sizeLabel,
                    containerColor = cardStyle.chipContainerColor,
                    contentColor = cardStyle.chipContentColor
                )
            }
        }

        if (dragHandleModifier != null) {
            DragHandle(modifier = dragHandleModifier, tint = cardStyle.subtitleColor)
        } else {
            // The chevron gives way to the mark while the card is picked rather than folded
            SelectionMark(
                selected = selected,
                ink = cardStyle.titleColor.takeIf { !cardStyle.monochrome },
                idle = if (showChevron) {
                    { ExpandChevron(expanded = expanded, tint = cardStyle.subtitleColor) }
                } else null
            )
        }
    }
}

/**
 * Problems a source card names in its header and takes the tone of, one at a time, most pressing
 * first: those that stop the source for good before those a user or an update settles. Its icon is
 * shared by the badge on the card and the notice inside it, so a problem is told by the same
 * picture in both.
 */
private enum class SourceProblem(@StringRes val label: Int, val tone: SemanticTone, val icon: ImageVector) {
    Blocked(
        R.string.sources_management_source_blocked_badge,
        SemanticTone.Error,
        MaterialSymbols.Rounded.Block
    ),
    HeldBack(
        R.string.sources_management_held_back_badge,
        SemanticTone.Error,
        MaterialSymbols.Rounded.Error
    ),
    SigningKeyChanged(
        R.string.sources_management_signing_key_changed_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Gpp_bad
    ),
    Missing(
        R.string.sources_management_bundle_missing_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Link_off
    ),
    Unavailable(
        R.string.sources_management_metadata_unavailable,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.Cloud_off
    ),
    OutdatedManager(
        R.string.sources_management_outdated_manager_badge,
        SemanticTone.Warning,
        MaterialSymbols.Rounded.System_update
    )
}

/** The most pressing [SourceProblem] with [bundle], or null while it has none. */
private fun sourceProblem(
    bundle: PatchBundleSource,
    blocked: Boolean,
    signingKeyChanged: Boolean,
    unavailable: Boolean
): SourceProblem? = when {
    blocked -> SourceProblem.Blocked
    bundle.isHeldBack -> SourceProblem.HeldBack
    signingKeyChanged -> SourceProblem.SigningKeyChanged
    bundle.state is PatchBundleSource.State.Missing -> SourceProblem.Missing
    unavailable -> SourceProblem.Unavailable
    bundle.requiresManagerUpdate -> SourceProblem.OutdatedManager
    else -> null
}

/** Card banner for a problem with a source, folding in and out as the problem comes and goes. */
@Composable
private fun CardNotice(
    visible: Boolean,
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    ListRowFold(visible = visible) {
        Notice(
            modifier = modifier.padding(bottom = Defaults.SpaceSmall),
            text = text,
            icon = icon,
            tone = SemanticTone.Error,
            density = NoticeDensity.Compact,
            onClick = onClick
        )
    }
}

/**
 * Color a source's own dialogs head themselves with: its icon's, or the theme's accent where the
 * icon has none. A source that is off keeps it, since its dialogs say so in words of their own.
 */
@Composable
internal fun rememberSourceHeaderColor(bundle: PatchBundleSource): Color =
    rememberBundleAccent(bundle) ?: MaterialTheme.colorScheme.primary
