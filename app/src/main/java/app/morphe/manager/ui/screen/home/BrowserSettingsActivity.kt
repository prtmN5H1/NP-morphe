package app.morphe.manager.ui.screen.home

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.morphe.manager.R
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.DownloadAutoDeleteMode
import app.morphe.manager.domain.repository.BrowserBookmark
import app.morphe.manager.domain.repository.BrowserDataRepository
import app.morphe.manager.domain.repository.BrowserSearchEngine
import app.morphe.manager.domain.repository.BrowserUserScript
import app.morphe.manager.ui.theme.ManagerTheme
import app.morphe.manager.ui.theme.Theme
import app.morphe.manager.ui.theme.ThemeStyle
import app.morphe.manager.ui.theme.ThemeTraits
import app.morphe.manager.ui.theme.resolveThemeStyle
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import java.util.Locale

class BrowserSettingsActivity : ComponentActivity() {
    private val preferences: PreferencesManager by inject()
    private val browserData: BrowserDataRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val theme by preferences.theme.getAsState()
            val style by preferences.themeStyle.getAsState()
            val pureBlack by preferences.pureBlackTheme.getAsState()
            val colorAccents by preferences.colorAccents.getAsState()
            val outlines by preferences.outlines.getAsState()
            val blur by preferences.blur.getAsState()
            val accent by preferences.customAccentColor.getAsState()
            val themeColor by preferences.customThemeColor.getAsState()
            val darkTheme = when (theme) {
                Theme.LIGHT -> false
                Theme.DARK -> true
                Theme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            val resolved = resolveThemeStyle(style, Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            ManagerTheme(
                darkTheme = darkTheme,
                dynamicColor = resolved == ThemeStyle.MATERIAL_YOU,
                pureBlackTheme = pureBlack,
                traits = ThemeTraits(monochrome = resolved == ThemeStyle.MONOCHROME, colorAccents = colorAccents, outlines = outlines, blur = blur),
                accentColorHex = accent.takeUnless(String::isBlank),
                themeColorHex = themeColor.takeUnless(String::isBlank)
            ) {
                BrowserSettingsScreen(
                    repository = browserData,
                    preferences = preferences,
                    startUrl = intent.getStringExtra(EXTRA_START_URL).orEmpty(),
                    page = intent.getStringExtra(EXTRA_PAGE) ?: PAGE_SETTINGS,
                    onBack = ::finish
                )
            }
        }
    }

    companion object {
        const val EXTRA_START_URL = "npmorphe.browser.settings.start_url"
        const val EXTRA_PAGE = "npmorphe.browser.settings.page"
        const val PAGE_SETTINGS = "settings"
        const val PAGE_BOOKMARKS = "bookmarks"
        const val PAGE_HISTORY = "history"
        const val PAGE_USERSCRIPTS = "userscripts"

        fun intent(context: android.content.Context, currentUrl: String? = null, page: String = PAGE_SETTINGS) =
            Intent(context, BrowserSettingsActivity::class.java)
                .putExtra(EXTRA_START_URL, currentUrl)
                .putExtra(EXTRA_PAGE, page)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserSettingsScreen(
    repository: BrowserDataRepository,
    preferences: PreferencesManager,
    startUrl: String,
    page: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot by repository.state.collectAsStateWithLifecycle()
    val autoDeleteMode by preferences.downloadAutoDeleteMode.getAsState()
    var showAutoDeleteOptions by remember { mutableStateOf(false) }
    var selectionDialog by remember { mutableStateOf<String?>(null) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var clearHistoryData by remember { mutableStateOf(true) }
    var clearCookiesData by remember { mutableStateOf(true) }
    var clearCacheData by remember { mutableStateOf(true) }
    var clearWebStorageData by remember { mutableStateOf(true) }
    var clearOpenTabsData by remember { mutableStateOf(false) }
    val toolbarPosition by preferences.browserToolbarPosition.getAsState()
    val showUrlBar by preferences.browserShowUrlBar.getAsState()
    val showTabStrip by preferences.browserShowTabStrip.getAsState()
    val showNavigationBar by preferences.browserShowNavigationBar.getAsState()
    val autoHideToolbar by preferences.browserAutoHideToolbar.getAsState()
    val pullToRefresh by preferences.browserPullToRefresh.getAsState()
    val defaultDesktopMode by preferences.browserDesktopModeDefault.getAsState()
    val userAgentMode by preferences.browserUserAgentMode.getAsState()
    val customUserAgent by preferences.browserCustomUserAgent.getAsState()
    val startupPage by preferences.browserStartupPage.getAsState()
    val customHomepage by preferences.browserCustomHomepage.getAsState()
    val quickActions by preferences.browserQuickActions.getAsState()
    val quickActionOrder by preferences.browserQuickActionOrder.getAsState()
    var homepageDraft by remember(customHomepage) { mutableStateOf(customHomepage) }
    var userAgentDraft by remember(customUserAgent) { mutableStateOf(customUserAgent) }
    var editingSearch by remember { mutableStateOf(false) }
    var searchDraft by remember(snapshot.customSearchUrl) { mutableStateOf(snapshot.customSearchUrl) }
    var searchNameDraft by remember(snapshot.customSearchName) { mutableStateOf(snapshot.customSearchName) }
    var editingBookmark by remember { mutableStateOf<BrowserBookmark?>(null) }
    var bookmarkTitle by remember { mutableStateOf("") }
    var bookmarkUrl by remember { mutableStateOf("") }
    var bookmarkPinned by remember { mutableStateOf(false) }
    var bookmarkFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var bookmarkParentFolderId by remember { mutableStateOf<String?>(null) }
    var bookmarkFolderPickerOpen by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf<String?>(null) }
    var bookmarkToMove by remember { mutableStateOf<BrowserBookmark?>(null) }
    var selectedBookmarkIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var scriptText by remember { mutableStateOf<String?>(null) }
    var editingScriptId by remember { mutableStateOf<String?>(null) }
    var scriptUrl by remember { mutableStateOf<String?>(null) }
    var historyQuery by remember { mutableStateOf("") }
    var selectedHistoryIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("Cannot read selected userscript")
        }.onSuccess { raw ->
            runCatching { repository.addUserScript(raw, uri.lastPathSegment.orEmpty()) }
                .onSuccess { Toast.makeText(context, it.name, Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, it.message ?: "Could not import script", Toast.LENGTH_LONG).show() }
        }.onFailure { Toast.makeText(context, it.message ?: "Could not read file", Toast.LENGTH_LONG).show() }
    }

    val pageTitle = when (page) {
        BrowserSettingsActivity.PAGE_BOOKMARKS -> R.string.npmorphe_browser_bookmarks_title
        BrowserSettingsActivity.PAGE_HISTORY -> R.string.npmorphe_browser_history_title
        BrowserSettingsActivity.PAGE_USERSCRIPTS -> R.string.npmorphe_browser_userscripts_title
        else -> R.string.npmorphe_browser_settings_title
    }
    val history = snapshot.history.filter {
        historyQuery.isBlank() || it.title.contains(historyQuery, true) || it.url.contains(historyQuery, true)
    }
    val historyGroups = remember(history) {
        val today = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        history.groupBy { entry ->
            when {
                entry.visitedAt >= today -> context.getString(R.string.npmorphe_browser_today)
                entry.visitedAt >= today - 86_400_000L -> context.getString(R.string.npmorphe_browser_yesterday)
                else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(entry.visitedAt))
            }
        }
    }
    val visibleBookmarks = snapshot.bookmarks.filter { it.parentFolderId == bookmarkFolderId }
    val currentBookmarkFolder = snapshot.bookmarks.firstOrNull { it.id == bookmarkFolderId && it.isFolder }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(pageTitle)) }, navigationIcon = {
            TextButton(onClick = onBack) { Text("‹") }
        }) }
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (page == BrowserSettingsActivity.PAGE_SETTINGS) {
                item {
                    SettingsCard {
                        Text(stringResource(R.string.npmorphe_browser_general), style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(stringResource(R.string.npmorphe_browser_search_engine), if (snapshot.searchEngine == BrowserSearchEngine.CUSTOM) snapshot.customSearchName else snapshot.searchEngine.name.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase)) { selectionDialog = "engine" }
                        if (snapshot.searchEngine == BrowserSearchEngine.CUSTOM) {
                            Text(snapshot.customSearchUrl.ifBlank { stringResource(R.string.npmorphe_browser_custom_search_hint) }, style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(searchNameDraft, { searchNameDraft = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.npweb_custom_search_name)) }, singleLine = true)
                            TextButton(onClick = { repository.setSearchEngine(BrowserSearchEngine.CUSTOM, snapshot.customSearchUrl, searchNameDraft) }) { Text(stringResource(R.string.save)) }
                            TextButton(onClick = { searchDraft = snapshot.customSearchUrl; editingSearch = true }) { Text(stringResource(R.string.npmorphe_settings_edit_url)) }
                        }
                        ChoiceRow(
                            stringResource(R.string.npmorphe_browser_startup_page),
                            stringResource(when (startupPage) {
                                "HOME" -> R.string.npweb_startup_home
                                "LAST_VISITED" -> R.string.npmorphe_browser_startup_last
                                "BLANK" -> R.string.npmorphe_browser_startup_blank
                                "CUSTOM" -> R.string.npmorphe_browser_startup_custom
                                else -> R.string.npmorphe_browser_startup_apk
                            })
                        ) { selectionDialog = "startup" }
                        if (startupPage == "CUSTOM") {
                            OutlinedTextField(homepageDraft, { homepageDraft = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.npmorphe_browser_custom_homepage_hint)) }, singleLine = true)
                            TextButton(onClick = {
                                if (homepageDraft.startsWith("https://") || homepageDraft.startsWith("http://")) scope.launch { preferences.browserCustomHomepage.update(homepageDraft.trim()) }
                                else Toast.makeText(context, R.string.npmorphe_browser_custom_homepage_hint, Toast.LENGTH_SHORT).show()
                            }) { Text(stringResource(R.string.save)) }
                        }
                    }
                }
                item {
                    SettingsCard {
                        Text(stringResource(R.string.npmorphe_browser_appearance_gestures), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.npweb_toolbar_layout), style = MaterialTheme.typography.titleSmall)
                        BrowserSwitchRow(stringResource(R.string.npweb_show_url_bar), showUrlBar) { scope.launch { preferences.browserShowUrlBar.update(it) } }
                        BrowserSwitchRow(stringResource(R.string.npweb_show_tab_strip), showTabStrip) { scope.launch { preferences.browserShowTabStrip.update(it) } }
                        BrowserSwitchRow(stringResource(R.string.npweb_show_navigation_bar), showNavigationBar) { scope.launch { preferences.browserShowNavigationBar.update(it) } }
                        Text(stringResource(R.string.npmorphe_browser_toolbar_position), style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = toolbarPosition == "TOP", onClick = { scope.launch { preferences.browserToolbarPosition.update("TOP") } })
                            Text(stringResource(R.string.npmorphe_browser_toolbar_top))
                            androidx.compose.material3.RadioButton(selected = toolbarPosition == "BOTTOM", onClick = { scope.launch { preferences.browserToolbarPosition.update("BOTTOM") } })
                            Text(stringResource(R.string.npmorphe_browser_toolbar_bottom))
                        }
                        BrowserSwitchRow(stringResource(R.string.npmorphe_browser_auto_hide_toolbar), autoHideToolbar) { scope.launch { preferences.browserAutoHideToolbar.update(it) } }
                        BrowserSwitchRow(stringResource(R.string.npmorphe_browser_pull_to_refresh), pullToRefresh) { scope.launch { preferences.browserPullToRefresh.update(it) } }
                        Text(stringResource(R.string.npmorphe_browser_quick_actions), style = MaterialTheme.typography.titleSmall)
                        val actionLabels = mapOf(
                            "FORWARD" to R.string.npmorphe_browser_action_forward,
                            "BOOKMARK" to R.string.npmorphe_browser_action_bookmark,
                            "DOWNLOADS" to R.string.npmorphe_downloads_title,
                            "REFRESH" to R.string.refresh,
                            "SHARE" to R.string.share
                        )
                        val actionOrder = remember(quickActionOrder) {
                            (quickActionOrder.split(',').map { it.trim() }.filter { it in actionLabels } + actionLabels.keys.filterNot { it in quickActionOrder.split(',') }).distinct()
                        }
                        actionOrder.forEachIndexed { index, key ->
                            BrowserSwitchRow(stringResource(actionLabels.getValue(key)), key in quickActions) { enabled ->
                                scope.launch { preferences.browserQuickActions.update(if (enabled) quickActions + key else quickActions - key) }
                            }
                            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                IconButton(enabled = index > 0, onClick = {
                                    val changed = actionOrder.toMutableList().apply { add(index - 1, removeAt(index)) }
                                    scope.launch { preferences.browserQuickActionOrder.update(changed.joinToString(",")) }
                                }) { Icon(MaterialSymbols.Rounded.Arrow_upward, contentDescription = stringResource(R.string.npweb_quick_move_up)) }
                                IconButton(enabled = index < actionOrder.lastIndex, onClick = {
                                    val changed = actionOrder.toMutableList().apply { add(index + 1, removeAt(index)) }
                                    scope.launch { preferences.browserQuickActionOrder.update(changed.joinToString(",")) }
                                }) { Icon(MaterialSymbols.Rounded.Arrow_downward, contentDescription = stringResource(R.string.npweb_quick_move_down)) }
                            }
                        }
                    }
                }
                item {
                    SettingsCard {
                        Text(stringResource(R.string.npmorphe_browser_page_privacy), style = MaterialTheme.typography.titleMedium)
                        BrowserSwitchRow(stringResource(R.string.npmorphe_browser_default_desktop_mode), defaultDesktopMode) { scope.launch { preferences.browserDesktopModeDefault.update(it) } }
                        ChoiceRow(
                            stringResource(R.string.npmorphe_browser_user_agent),
                            stringResource(when (userAgentMode) {
                                "DESKTOP" -> R.string.npmorphe_browser_user_agent_desktop
                                "IOS" -> R.string.npweb_ios_user_agent
                                "TABLET" -> R.string.npweb_tablet_user_agent
                                "CUSTOM" -> R.string.npmorphe_browser_user_agent_custom
                                else -> R.string.npmorphe_browser_user_agent_mobile
                            })
                        ) { selectionDialog = "agent" }
                        if (userAgentMode == "CUSTOM") {
                            OutlinedTextField(userAgentDraft, { userAgentDraft = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.npmorphe_browser_user_agent_custom)) })
                            TextButton(onClick = { scope.launch { preferences.browserCustomUserAgent.update(userAgentDraft.trim()) } }) { Text(stringResource(R.string.save)) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.npmorphe_browser_ad_blocker), style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(R.string.npmorphe_browser_ad_blocker_description), style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = snapshot.adBlockEnabled, onCheckedChange = repository::setAdBlockEnabled)
                        }
                    }
                }
                item {
                    SettingsCard {
                        Text(stringResource(R.string.npmorphe_browser_downloads_extensions), style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(stringResource(R.string.npmorphe_download_auto_delete_mode), stringResource(when (autoDeleteMode) {
                            DownloadAutoDeleteMode.AFTER_INSTALL -> R.string.npmorphe_download_delete_after_install
                            DownloadAutoDeleteMode.AFTER_PATCH -> R.string.npmorphe_download_delete_after_patch
                            DownloadAutoDeleteMode.KEEP_MANUALLY -> R.string.npmorphe_download_keep_manual
                        })) { selectionDialog = "cleanup" }
                        Row(
                            Modifier.fillMaxWidth().clickable { context.startActivity(BrowserSettingsActivity.intent(context, startUrl, BrowserSettingsActivity.PAGE_USERSCRIPTS)) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.npmorphe_browser_userscripts), style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(R.string.npmorphe_browser_userscript_manage), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { showClearDataDialog = true }) {
                            Text(stringResource(R.string.npmorphe_browser_clear_browsing_data))
                        }
                    }
                }
                item {
                    SettingsCard {
                        Text(stringResource(R.string.npweb_about_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.npweb_about_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_BOOKMARKS) item {
                SectionTitle(stringResource(R.string.npmorphe_browser_bookmarks)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            bookmarkTitle = ""
                            bookmarkUrl = startUrl
                            bookmarkPinned = false
                            bookmarkParentFolderId = bookmarkFolderId
                            editingBookmark = BrowserBookmark("", "", "", parentFolderId = bookmarkFolderId)
                        }) { Text(stringResource(R.string.npmorphe_browser_bookmark_current)) }
                        OutlinedButton(onClick = { newFolderName = "" }) { Text(stringResource(R.string.npmorphe_browser_new_folder)) }
                    }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_BOOKMARKS && selectedBookmarkIds.isNotEmpty()) item(key = "bookmark_selection_actions") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.npmorphe_browser_history_selected, selectedBookmarkIds.size), modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val urls = visibleBookmarks.filter { it.id in selectedBookmarkIds && !it.isFolder }.joinToString("\n") { it.url }
                        if (urls.isNotBlank()) context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, urls) }, null))
                    }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = {
                        selectedBookmarkIds.forEach(repository::deleteBookmark)
                        selectedBookmarkIds = emptySet()
                    }) { Text(stringResource(R.string.delete)) }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_BOOKMARKS && currentBookmarkFolder != null) item(key = "bookmark_breadcrumb") {
                TextButton(onClick = { bookmarkFolderId = currentBookmarkFolder.parentFolderId }) {
                    Text("‹ ${currentBookmarkFolder.title}")
                }
            }
            if (page == BrowserSettingsActivity.PAGE_BOOKMARKS && visibleBookmarks.isEmpty()) item { Text(stringResource(R.string.npmorphe_browser_no_bookmarks), style = MaterialTheme.typography.bodyMedium) }
            if (page == BrowserSettingsActivity.PAGE_BOOKMARKS) items(visibleBookmarks, key = { it.id }, contentType = { if (it.isFolder) "bookmark_folder" else "bookmark" }) { bookmark ->
                SettingsCard {
                    val selected = bookmark.id in selectedBookmarkIds
                    Column(Modifier.fillMaxWidth().combinedClickable(
                        onClick = {
                            if (selectedBookmarkIds.isNotEmpty()) {
                                selectedBookmarkIds = if (selected) selectedBookmarkIds - bookmark.id else selectedBookmarkIds + bookmark.id
                            } else if (bookmark.isFolder) bookmarkFolderId = bookmark.id else openUrl(context, bookmark.url)
                        },
                        onLongClick = { selectedBookmarkIds = if (selected) selectedBookmarkIds - bookmark.id else selectedBookmarkIds + bookmark.id }
                    )) {
                        Text(bookmark.title, fontWeight = FontWeight.SemiBold)
                        if (!bookmark.isFolder) Text(bookmark.url, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                    if (selectedBookmarkIds.isEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            bookmarkTitle = bookmark.title
                            bookmarkUrl = bookmark.url
                            bookmarkPinned = bookmark.pinned
                            bookmarkParentFolderId = bookmark.parentFolderId
                            editingBookmark = bookmark
                        }) { Text(stringResource(R.string.npmorphe_settings_edit_url)) }
                        TextButton(onClick = { bookmarkToMove = bookmark }) { Text(stringResource(R.string.npmorphe_browser_move)) }
                        if (!bookmark.isFolder) TextButton(onClick = { repository.updateBookmark(bookmark.copy(pinned = !bookmark.pinned)) }) {
                            Text(if (bookmark.pinned) stringResource(R.string.npmorphe_browser_unpin_bookmark) else stringResource(R.string.npmorphe_browser_pin_bookmark))
                        }
                        TextButton(onClick = { repository.deleteBookmark(bookmark.id) }) { Text(stringResource(R.string.delete)) }
                    }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_HISTORY) item {
                SectionTitle(stringResource(R.string.npmorphe_browser_history)) {
                    TextButton(onClick = { repository.clearHistory(); selectedHistoryIds = emptySet() }) { Text(stringResource(R.string.npmorphe_browser_clear_history)) }
                }
                OutlinedTextField(value = historyQuery, onValueChange = { historyQuery = it }, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.npmorphe_browser_history_search)) }, singleLine = true)
            }
            if (page == BrowserSettingsActivity.PAGE_HISTORY && selectedHistoryIds.isNotEmpty()) item(key = "history_selection_actions") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.npmorphe_browser_history_selected, selectedHistoryIds.size), modifier = Modifier.weight(1f))
                    TextButton(onClick = { history.firstOrNull { it.id in selectedHistoryIds }?.let { openUrl(context, it.url) } }) { Text(stringResource(R.string.open)) }
                    TextButton(onClick = {
                        val text = history.filter { it.id in selectedHistoryIds }.joinToString("\n") { it.url }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, null))
                    }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { selectedHistoryIds.forEach(repository::deleteHistoryEntry); selectedHistoryIds = emptySet() }) { Text(stringResource(R.string.delete)) }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_HISTORY && history.isEmpty()) item { Text(stringResource(R.string.npmorphe_browser_no_history), style = MaterialTheme.typography.bodyMedium) }
            if (page == BrowserSettingsActivity.PAGE_HISTORY) historyGroups.forEach { (date, entries) ->
                item(key = "history_date_$date") {
                    Text(date, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
                items(entries, key = { it.id }, contentType = { "history" }) { entry ->
                    val selected = entry.id in selectedHistoryIds
                    SettingsCard {
                        Column(Modifier.fillMaxWidth().combinedClickable(
                            onClick = {
                                if (selectedHistoryIds.isEmpty()) openUrl(context, entry.url)
                                else selectedHistoryIds = if (selected) selectedHistoryIds - entry.id else selectedHistoryIds + entry.id
                            },
                            onLongClick = { selectedHistoryIds = if (selected) selectedHistoryIds - entry.id else selectedHistoryIds + entry.id }
                        )) {
                            Text(entry.title, fontWeight = FontWeight.SemiBold)
                            Text(entry.url, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(entry.visitedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_USERSCRIPTS) item {
                SectionTitle(stringResource(R.string.npmorphe_browser_userscripts)) {
                    TextButton(onClick = { editingScriptId = null; scriptText = "" }) { Text(stringResource(R.string.npmorphe_browser_add_script)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { scriptPicker.launch(arrayOf("text/*", "application/javascript", "application/x-javascript")) }) {
                        Text(stringResource(R.string.npmorphe_browser_import_script))
                    }
                    OutlinedButton(onClick = { scriptUrl = "" }) { Text(stringResource(R.string.npmorphe_browser_install_script_url)) }
                }
            }
            if (page == BrowserSettingsActivity.PAGE_USERSCRIPTS && snapshot.userScripts.isEmpty()) item { Text(stringResource(R.string.npmorphe_browser_no_scripts), style = MaterialTheme.typography.bodyMedium) }
            if (page == BrowserSettingsActivity.PAGE_USERSCRIPTS) items(snapshot.userScripts, key = { it.id }) { script ->
                ScriptRow(script, repository) {
                    editingScriptId = script.id
                    scriptText = script.source
                }
            }
        }
    }

    if (editingSearch) InputDialog(
        title = stringResource(R.string.npmorphe_browser_custom_search_url),
        initial = searchDraft,
        label = stringResource(R.string.npmorphe_browser_custom_search_hint),
        onDismiss = { editingSearch = false },
        onSave = { value ->
            val trimmed = value.trim()
            if (trimmed.startsWith("https://") && "{query}" in trimmed) {
                repository.setSearchEngine(BrowserSearchEngine.CUSTOM, trimmed)
                editingSearch = false
            } else Toast.makeText(context, R.string.npmorphe_browser_custom_search_hint, Toast.LENGTH_LONG).show()
        }
    )
    val choice = selectionDialog
    if (choice != null) {
        val options = when (choice) {
            "engine" -> BrowserSearchEngine.entries.map { engine -> engine.name to engine.name.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase) }
            "startup" -> listOf(
                "HOME" to context.getString(R.string.npweb_startup_home),
                "LAST_VISITED" to context.getString(R.string.npmorphe_browser_startup_last),
                "DEFAULT_APK" to context.getString(R.string.npmorphe_browser_startup_apk),
                "BLANK" to context.getString(R.string.npmorphe_browser_startup_blank),
                "CUSTOM" to context.getString(R.string.npmorphe_browser_startup_custom)
            )
            "agent" -> listOf(
                "MOBILE" to context.getString(R.string.npmorphe_browser_user_agent_mobile),
                "DESKTOP" to context.getString(R.string.npmorphe_browser_user_agent_desktop),
                "IOS" to context.getString(R.string.npweb_ios_user_agent),
                "TABLET" to context.getString(R.string.npweb_tablet_user_agent),
                "CUSTOM" to context.getString(R.string.npmorphe_browser_user_agent_custom)
            )
            else -> DownloadAutoDeleteMode.entries.map { mode -> mode.name to context.getString(when (mode) {
                DownloadAutoDeleteMode.AFTER_INSTALL -> R.string.npmorphe_download_delete_after_install
                DownloadAutoDeleteMode.AFTER_PATCH -> R.string.npmorphe_download_delete_after_patch
                DownloadAutoDeleteMode.KEEP_MANUALLY -> R.string.npmorphe_download_keep_manual
            }) }
        }
        val selected = when (choice) {
            "engine" -> snapshot.searchEngine.name
            "startup" -> startupPage
            "agent" -> userAgentMode
            else -> autoDeleteMode.name
        }
        AlertDialog(
            onDismissRequest = { selectionDialog = null },
            title = { Text(stringResource(when (choice) {
                "engine" -> R.string.npmorphe_browser_search_engine
                "startup" -> R.string.npmorphe_browser_startup_page
                "agent" -> R.string.npmorphe_browser_user_agent
                else -> R.string.npmorphe_download_auto_delete_mode
            })) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    options.forEach { (value, label) ->
                        Row(Modifier.fillMaxWidth().clickable {
                            when (choice) {
                                "engine" -> {
                                    val engine = BrowserSearchEngine.valueOf(value)
                                    repository.setSearchEngine(engine)
                                    if (engine == BrowserSearchEngine.CUSTOM) { searchDraft = snapshot.customSearchUrl; editingSearch = true }
                                }
                                "startup" -> scope.launch { preferences.browserStartupPage.update(value) }
                                "agent" -> scope.launch { preferences.browserUserAgentMode.update(value) }
                                else -> scope.launch { preferences.downloadAutoDeleteMode.update(DownloadAutoDeleteMode.valueOf(value)) }
                            }
                            selectionDialog = null
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = value == selected, onClick = null)
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectionDialog = null }) { Text(stringResource(R.string.close)) } }
        )
    }
    if (editingBookmark != null) BookmarkEditor(
        title = bookmarkTitle, url = bookmarkUrl, pinned = bookmarkPinned,
        isFolder = editingBookmark?.isFolder == true,
        parentFolderLabel = snapshot.bookmarks.firstOrNull { it.id == bookmarkParentFolderId }?.title
            ?: stringResource(R.string.npmorphe_browser_folder_root),
        onTitleChange = { bookmarkTitle = it }, onUrlChange = { bookmarkUrl = it }, onPinnedChange = { bookmarkPinned = it },
        onChooseFolder = { bookmarkFolderPickerOpen = true },
        onDismiss = { editingBookmark = null },
        onSave = {
            if (editingBookmark?.isFolder == true || bookmarkUrl.startsWith("http://") || bookmarkUrl.startsWith("https://")) {
                            editingBookmark?.takeIf { it.id.isNotBlank() }?.let { existing ->
                                repository.updateBookmark(existing.copy(title = bookmarkTitle, url = bookmarkUrl, pinned = bookmarkPinned, parentFolderId = bookmarkParentFolderId))
                            } ?: repository.addBookmark(bookmarkTitle, bookmarkUrl, bookmarkPinned, bookmarkParentFolderId)
                editingBookmark = null
            }
        }
    )
    if (bookmarkFolderPickerOpen) AlertDialog(
        onDismissRequest = { bookmarkFolderPickerOpen = false },
        title = { Text(stringResource(R.string.npmorphe_browser_move_to_folder)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp)) {
                TextButton(onClick = { bookmarkParentFolderId = null; bookmarkFolderPickerOpen = false }) {
                    Text(stringResource(R.string.npmorphe_browser_folder_root))
                }
                snapshot.bookmarks.filter { it.isFolder && it.id != editingBookmark?.id }.forEach { folder ->
                    TextButton(onClick = { bookmarkParentFolderId = folder.id; bookmarkFolderPickerOpen = false }) {
                        Text(folder.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { bookmarkFolderPickerOpen = false }) { Text(stringResource(R.string.close)) } }
    )
    if (newFolderName != null) InputDialog(
        title = stringResource(R.string.npmorphe_browser_new_folder),
        initial = newFolderName.orEmpty(),
        label = stringResource(R.string.npmorphe_browser_bookmark_title),
        onDismiss = { newFolderName = null },
        onSave = { name -> repository.addBookmarkFolder(name, bookmarkFolderId); newFolderName = null }
    )
    bookmarkToMove?.let { moving ->
        AlertDialog(
            onDismissRequest = { bookmarkToMove = null },
            title = { Text(stringResource(R.string.npmorphe_browser_move_to_folder)) },
            text = {
                Column(Modifier.heightIn(max = 360.dp)) {
                    TextButton(onClick = { repository.moveBookmark(moving.id, null); bookmarkToMove = null }) {
                        Text(stringResource(R.string.npmorphe_browser_folder_root))
                    }
                    snapshot.bookmarks.filter { it.isFolder && it.id != moving.id }.forEach { folder ->
                        TextButton(onClick = { repository.moveBookmark(moving.id, folder.id); bookmarkToMove = null }) {
                            Text(folder.title)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { bookmarkToMove = null }) { Text(stringResource(R.string.close)) } }
        )
    }
    if (scriptText != null) InputDialog(
        title = stringResource(R.string.npmorphe_browser_add_script),
        initial = scriptText.orEmpty(),
        label = stringResource(R.string.npmorphe_browser_script_source),
        multiline = true,
        onDismiss = { scriptText = null },
        onSave = { raw -> runCatching {
            editingScriptId?.let { repository.updateUserScript(it, raw) } ?: repository.addUserScript(raw)
        }
            .onSuccess { scriptText = null; editingScriptId = null }
            .onFailure { Toast.makeText(context, it.message ?: "Invalid script", Toast.LENGTH_LONG).show() }
        }
    )
    if (scriptUrl != null) InputDialog(
        title = stringResource(R.string.npmorphe_browser_install_script_url),
        initial = scriptUrl.orEmpty(),
        label = stringResource(R.string.npmorphe_browser_script_url),
        onDismiss = { scriptUrl = null },
        onSave = { url -> scope.launch {
            runCatching { repository.installUserScript(url) }
                .onSuccess { scriptUrl = null; Toast.makeText(context, it.name, Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, it.message ?: "Could not install script", Toast.LENGTH_LONG).show() }
        } }
    )
    if (showAutoDeleteOptions) androidx.compose.material3.AlertDialog(
        onDismissRequest = { showAutoDeleteOptions = false },
        title = { Text(stringResource(R.string.npmorphe_download_auto_delete_mode)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadAutoDeleteMode.entries.forEach { mode ->
                    val label = when (mode) {
                        DownloadAutoDeleteMode.AFTER_INSTALL -> stringResource(R.string.npmorphe_download_delete_after_install)
                        DownloadAutoDeleteMode.AFTER_PATCH -> stringResource(R.string.npmorphe_download_delete_after_patch)
                        DownloadAutoDeleteMode.KEEP_MANUALLY -> stringResource(R.string.npmorphe_download_keep_manual)
                    }
                    Row(Modifier.fillMaxWidth().clickable { scope.launch { preferences.downloadAutoDeleteMode.update(mode) }; showAutoDeleteOptions = false }, verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = autoDeleteMode == mode, onClick = null)
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showAutoDeleteOptions = false }) { Text(stringResource(R.string.close)) } }
    )
    if (showClearDataDialog) AlertDialog(
        onDismissRequest = { showClearDataDialog = false },
        title = { Text(stringResource(R.string.npmorphe_browser_clear_browsing_data)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BrowserCheckRow(stringResource(R.string.npmorphe_browser_clear_history_data), clearHistoryData) { clearHistoryData = it }
                BrowserCheckRow(stringResource(R.string.npmorphe_browser_clear_cookies), clearCookiesData) { clearCookiesData = it }
                BrowserCheckRow(stringResource(R.string.npmorphe_browser_clear_cache), clearCacheData) { clearCacheData = it }
                BrowserCheckRow(stringResource(R.string.npmorphe_browser_clear_storage), clearWebStorageData) { clearWebStorageData = it }
                BrowserCheckRow(stringResource(R.string.npmorphe_browser_clear_tabs), clearOpenTabsData) { clearOpenTabsData = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (clearHistoryData) repository.clearHistory()
                if (clearCookiesData) {
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                }
                if (clearCacheData) runCatching { WebView(context).apply { clearCache(true); clearFormData(); destroy() } }
                if (clearWebStorageData) WebStorage.getInstance().deleteAllData()
                if (clearOpenTabsData) context.getSharedPreferences(InAppBrowserActivity.SESSION_PREFERENCES, android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean(InAppBrowserActivity.CLEAR_TABS_ON_RESUME, true).apply()
                showClearDataDialog = false
            }) { Text(stringResource(R.string.clear)) }
        },
        dismissButton = { TextButton(onClick = { showClearDataDialog = false }) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun ScriptRow(script: BrowserUserScript, repository: BrowserDataRepository, onEdit: () -> Unit) {
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(script.name, fontWeight = FontWeight.SemiBold)
                Text(script.matches.joinToString(), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = script.enabled, onCheckedChange = { repository.setUserScriptEnabled(script.id, it) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onEdit) { Text(stringResource(R.string.npmorphe_settings_edit_url)) }
            TextButton(onClick = { repository.deleteUserScript(script.id) }) { Text(stringResource(R.string.delete)) }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, selected: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(selected, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun BrowserSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun BrowserCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SectionTitle(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        action()
    }
}

@Composable
private fun InputDialog(
    title: String,
    initial: String,
    label: String,
    multiline: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                modifier = Modifier.fillMaxWidth().heightIn(min = if (multiline) 180.dp else 56.dp, max = 420.dp),
                minLines = if (multiline) 6 else 1,
                maxLines = if (multiline) 14 else 1
            )
        },
        confirmButton = { TextButton(onClick = { onSave(value) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

@Composable
private fun BookmarkEditor(
    title: String,
    url: String,
    pinned: Boolean,
    isFolder: Boolean,
    parentFolderLabel: String,
    onTitleChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onPinnedChange: (Boolean) -> Unit,
    onChooseFolder: () -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.npmorphe_browser_bookmark_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, onTitleChange, label = { Text(stringResource(R.string.npmorphe_browser_bookmark_title)) }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onChooseFolder) { Text("${stringResource(R.string.npmorphe_browser_move_to_folder)}: $parentFolderLabel") }
                if (!isFolder) {
                    OutlinedTextField(url, onUrlChange, label = { Text(stringResource(R.string.npmorphe_browser_bookmark_url)) }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.npmorphe_browser_pin_bookmark), Modifier.weight(1f))
                        Switch(checked = pinned, onCheckedChange = onPinnedChange)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

private fun openUrl(context: android.content.Context, url: String) {
    runCatching { context.startActivity(InAppBrowserActivity.intent(context, url, null, null, null, false)) }
        .onFailure { Toast.makeText(context, R.string.npmorphe_browser_external_failed, Toast.LENGTH_SHORT).show() }
}
