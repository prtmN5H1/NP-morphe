/*
 * Copyright 2026 Morphe.
 */

package app.morphe.manager.ui.screen.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.morphe.manager.R
import app.morphe.manager.domain.manager.APK_BROWSER_APP_DEFAULT_URL_SEPARATOR
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.installer.InstallerFileProvider
import app.morphe.manager.domain.repository.ApkDownloadManager
import app.morphe.manager.domain.repository.ApkDownloadStatus
import app.morphe.manager.domain.repository.BrowserDataRepository
import app.morphe.manager.domain.repository.UserScriptRunAt
import app.morphe.manager.service.ApkDownloadService
import app.morphe.manager.util.APK_BROWSER_DEFAULT_URL
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale

data class DownloadedBaseApk(
    val file: File,
    val requestedVersion: String?,
    val sourceUrl: String?
)

/** Full-window browser Activity; its WebView is never attached to a Compose dialog window. */
class InAppBrowserActivity : ComponentActivity() {
    private val preferences: PreferencesManager by inject()
    private val downloadManager: ApkDownloadManager by inject()
    private val browserData: BrowserDataRepository by inject()
    private var browserWebView: WebView? = null
    private var browserWebViewClient: WebViewClient? = null
    private var browserWebChromeClient: WebChromeClient? = null
    private var addressContainer: FrameLayout? = null
    private var browserRoot: LinearLayout? = null
    private var toolbarView: LinearLayout? = null
    private var browserTabHost: FrameLayout? = null
    private val browserTabs = mutableListOf<WebView>()
    private var desktopMode = false
    private var defaultDesktopMode = false
    private var toolbarPosition = "TOP"
    private var autoHideToolbar = false
    private var pullToRefreshEnabled = true
    private var userAgentMode = "MOBILE"
    private var customUserAgent = ""
    private var configuredStartupUrl = ""
    private var lastWebScrollY = 0
    private var addressLabel: TextView? = null
    private var addressEditor: EditText? = null
    private var progressBar: ProgressBar? = null
    private var bottomDownloadStatus: TextView? = null
    private var toolbarDownloadStatus: TextView? = null
    private var tabCounter: TextView? = null
    private var reloadButton: TextView? = null
    private var downloadCard: LinearLayout? = null
    private var downloadNameView: TextView? = null
    private var downloadProgressView: ProgressBar? = null
    private var downloadDetailsView: TextView? = null
    private var pageLoading = false
    private var currentUrl = ""
    private var previousSafeUrl: String? = null
    private var recoveringCacheMiss = false
    private var targetPackageName: String? = null
    private var appName: String? = null
    private var requestedVersion: String? = null
    private var activeDownloadId: String? = null
    private val activeDownloadIds = linkedSetOf<String>()
    private var returnOnDownload = false
    private var downloadObserverJob: Job? = null
    private lateinit var mobileUserAgent: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.rgb(18, 18, 18)
        window.navigationBarColor = Color.rgb(25, 25, 25)
        window.decorView.systemUiVisibility = 0
        targetPackageName = intent.getStringExtra(EXTRA_PACKAGE_NAME)
        appName = intent.getStringExtra(EXTRA_APP_NAME)
        requestedVersion = intent.getStringExtra(EXTRA_REQUESTED_VERSION)
        returnOnDownload = intent.getBooleanExtra(EXTRA_RETURN_ON_DOWNLOAD, false)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (browserWebView?.canGoBack() == true) {
                    browserWebView?.goBack()
                } else {
                    finish()
                }
            }
        })

        lifecycleScope.launch {
            toolbarPosition = preferences.browserToolbarPosition.get()
            autoHideToolbar = preferences.browserAutoHideToolbar.get()
            pullToRefreshEnabled = preferences.browserPullToRefresh.get()
            userAgentMode = preferences.browserUserAgentMode.get()
            customUserAgent = preferences.browserCustomUserAgent.get()
            defaultDesktopMode = preferences.browserDesktopModeDefault.get()
            desktopMode = defaultDesktopMode || userAgentMode == "DESKTOP"
            val packageId = targetPackageName
            val appDefault = packageId?.let { findAppDefaultUrl(preferences.apkBrowserAppDefaultUrls.get(), it) }
            val globalDefault = preferences.apkBrowserDefaultUrl.get().takeIf(String::isNotBlank)
            val savedDefault = (appDefault ?: globalDefault)
                ?.let { normalizeApkBrowserAddress(expandApkBrowserTemplate(it, appName, packageId, requestedVersion)) }
            val supplied = intent.getStringExtra(EXTRA_INITIAL_URL).orEmpty()
            val suppliedUrl = supplied.takeIf(::isHttpAddress)
                ?.let { normalizeApkBrowserAddress(expandApkBrowserTemplate(it, appName, packageId, requestedVersion)) }
            val builtIn = normalizeApkBrowserAddress(
                expandApkBrowserTemplate(APK_BROWSER_DEFAULT_URL, appName, packageId, requestedVersion)
            )
            val startUrl = when (preferences.browserStartupPage.get()) {
                "LAST_VISITED" -> browserData.state.value.history.firstOrNull()?.url?.takeIf(::isHttpAddress)
                    ?: savedDefault ?: suppliedUrl ?: builtIn
                "CUSTOM" -> preferences.browserCustomHomepage.get().takeIf(::isHttpAddress)
                    ?.let(::normalizeApkBrowserAddress) ?: savedDefault ?: suppliedUrl ?: builtIn
                else -> savedDefault ?: suppliedUrl ?: builtIn
            }
            configuredStartupUrl = startUrl
            if (isFinishing || isDestroyed) return@launch
            currentUrl = startUrl
            setContentView(createBrowserLayout())
            browserWebView?.loadUrl(startUrl)
            downloadObserverJob = lifecycleScope.launch {
                downloadManager.downloads.collect { records ->
                    val record = records.firstOrNull { it.id in activeDownloadIds } ?: return@collect
                    activeDownloadId = record.id
                    when (record.status) {
                        ApkDownloadStatus.QUEUED, ApkDownloadStatus.DOWNLOADING -> showDownloadCard(record.fileName, record.downloadedBytes, record.totalBytes, record.bytesPerSecond.toDouble())
                        ApkDownloadStatus.PAUSED -> downloadDetailsView?.text = getString(R.string.npmorphe_downloads_paused)
                        ApkDownloadStatus.FAILED -> {
                            activeDownloadIds.remove(record.id)
                            activeDownloadId = null
                            downloadDetailsView?.text = record.error ?: getString(R.string.npmorphe_browser_download_failed)
                            Toast.makeText(this@InAppBrowserActivity, record.error ?: getString(R.string.npmorphe_browser_download_failed), Toast.LENGTH_LONG).show()
                            updateNavigationButtons()
                        }
                        ApkDownloadStatus.COMPLETED -> {
                            activeDownloadIds.remove(record.id)
                            activeDownloadId = activeDownloadIds.lastOrNull()
                            val file = File(record.filePath)
                            rememberDownloadedFile(file, record.sourceUrl)
                            if (returnOnDownload && !isFinishing && !isDestroyed) {
                                setResult(RESULT_OK, Intent().apply {
                                    putExtra(EXTRA_RESULT_URI, InstallerFileProvider.getUriForFile(this@InAppBrowserActivity, file).toString())
                                    putExtra(EXTRA_RESULT_FILE_PATH, file.absolutePath)
                                    putExtra(EXTRA_RESULT_URL, record.sourceUrl)
                                    putExtra(EXTRA_RESULT_DOWNLOAD_ID, NO_DOWNLOAD_MANAGER_ID)
                                    putExtra(EXTRA_RESULT_PERMANENT, false)
                                })
                                finish()
                            } else {
                                downloadCard?.visibility = View.GONE
                                Toast.makeText(this@InAppBrowserActivity, R.string.npmorphe_downloaded_apk_saved, Toast.LENGTH_SHORT).show()
                                updateNavigationButtons()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (browserWebView == null || isFinishing || isDestroyed) return
        lifecycleScope.launch {
            val nextToolbarPosition = preferences.browserToolbarPosition.get()
            val nextAutoHideToolbar = preferences.browserAutoHideToolbar.get()
            val nextPullToRefresh = preferences.browserPullToRefresh.get()
            val nextDefaultDesktopMode = preferences.browserDesktopModeDefault.get()
            val nextUserAgentMode = preferences.browserUserAgentMode.get()
            val nextCustomUserAgent = preferences.browserCustomUserAgent.get()
            val nextDesktopMode = nextDefaultDesktopMode || nextUserAgentMode == "DESKTOP"
            val userAgentChanged = userAgentMode != nextUserAgentMode ||
                customUserAgent != nextCustomUserAgent || defaultDesktopMode != nextDefaultDesktopMode
            autoHideToolbar = nextAutoHideToolbar
            pullToRefreshEnabled = nextPullToRefresh
            defaultDesktopMode = nextDefaultDesktopMode
            userAgentMode = nextUserAgentMode
            customUserAgent = nextCustomUserAgent
            if (toolbarPosition != nextToolbarPosition) applyToolbarPosition(nextToolbarPosition)
            if (!autoHideToolbar) {
                toolbarView?.translationY = 0f
                progressBar?.alpha = 1f
            }
            if (userAgentChanged) {
                desktopMode = nextDesktopMode
                browserTabs.forEach { tab ->
                    tab.settings.userAgentString = activeUserAgent()
                    tab.settings.useWideViewPort = desktopMode
                    tab.settings.loadWithOverviewMode = desktopMode
                    if (!tab.url.isNullOrBlank()) tab.reload()
                }
            }
        }
    }

    private fun createBrowserLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(DARK_BACKGROUND)
        }
        browserRoot = root
        val statusInset = View(this)
        root.addView(statusInset, LinearLayout.LayoutParams(-1, 0))

        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        toolbar.addView(iconButton("×", getString(R.string.close), dp(44)) { requestClose() })
        val addressBox = FrameLayout(this).apply {
            background = roundedBackground(DARK_PILL, dp(24))
            minimumHeight = dp(44)
            isClickable = true
            isFocusable = true
        }
        val addressText = TextView(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(14), 0, dp(14), 0)
            text = cleanAddress(currentUrl)
            setOnClickListener { beginAddressEdit() }
        }
        addressLabel = addressText
        addressBox.addView(addressText, FrameLayout.LayoutParams(-1, -1))
        addressContainer = addressBox
        toolbar.addView(addressBox, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        val reloadControl = iconButton("↻", getString(R.string.refresh), dp(38)) {
            if (pageLoading) browserWebView?.stopLoading() else browserWebView?.reload()
        }
        reloadButton = reloadControl
        toolbar.addView(reloadControl)
        toolbarDownloadStatus = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(7), 0, dp(7), 0)
            background = roundedBackground(DARK_PILL, dp(16))
            visibility = View.GONE
            contentDescription = getString(R.string.npmorphe_downloads_title)
            setOnClickListener { startActivity(DownloadedApksActivity.intent(this@InAppBrowserActivity)) }
        }
        toolbar.addView(toolbarDownloadStatus, LinearLayout.LayoutParams(-2, dp(30)).apply {
            setMargins(dp(2), 0, dp(2), 0)
        })
        val tabButton = TextView(this).apply {
            text = "1"
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(Color.WHITE)
            background = roundedBackground(DARK_PILL, dp(8))
            contentDescription = getString(R.string.npmorphe_browser_tabs)
            setOnClickListener(::showTabsMenu)
        }
        tabCounter = tabButton
        toolbar.addView(tabButton, LinearLayout.LayoutParams(dp(38), dp(38)).apply { setMargins(dp(2), 0, dp(2), 0) })
        toolbar.addView(iconButton("⋮", getString(R.string.npmorphe_browser_more_options), dp(44), ::showBrowserMenu))
        toolbarView = toolbar

        val progressView = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        progressBar = progressView

        val webView = WebView(this@InAppBrowserActivity).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.loadsImagesAutomatically = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.setSupportMultipleWindows(true)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            mobileUserAgent = settings.userAgentString
                .replace("; wv", "", ignoreCase = true)
                .replace("Version/4.0 ", "", ignoreCase = true)
            settings.userAgentString = activeUserAgent()
            settings.useWideViewPort = desktopMode
            settings.loadWithOverviewMode = desktopMode
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            val sharedWebViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    if (view === browserWebView) {
                        if (currentUrl != url && isHttpAddress(currentUrl)) previousSafeUrl = currentUrl
                        currentUrl = url
                        addressLabel?.text = cleanAddress(url)
                        pageLoading = true
                        updateNavigationButtons()
                    }
                    browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_START).forEach { script ->
                        view.evaluateJavascript(script.source, null)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    browserData.recordVisit(url, view.title.orEmpty())
                    browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_END).forEach { script ->
                        view.evaluateJavascript(script.source, null)
                    }
                    if (view === browserWebView) {
                        currentUrl = url
                        if (addressEditor == null) addressLabel?.text = cleanAddress(url)
                        pageLoading = false
                        progressBar?.visibility = View.GONE
                        updateNavigationButtons()
                    }
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    handleUrlScheme(request.url)

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                    handleUrlScheme(Uri.parse(url))

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (browserData.shouldBlockRequest(request.url.toString())) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    super.onReceivedError(view, request, error)
                    val cacheMiss = error.description?.toString()?.contains("ERR_CACHE_MISS", ignoreCase = true) == true
                    if (!request.isForMainFrame || !cacheMiss || recoveringCacheMiss) return
                    recoveringCacheMiss = true
                    view.post {
                        val history = view.copyBackForwardList()
                        if (history.currentIndex >= 2) {
                            view.goBackOrForward(-2)
                        } else {
                            previousSafeUrl?.takeIf(::isHttpAddress)?.let(view::loadUrl) ?: view.reload()
                        }
                        view.postDelayed({ recoveringCacheMiss = false }, 600)
                    }
                }
            }
            val sharedWebChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    if (view === browserWebView) {
                        pageLoading = newProgress < 100
                        progressBar?.progress = newProgress
                        progressBar?.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                        updateNavigationButtons()
                    }
                }

                override fun onReceivedTitle(view: WebView, title: String?) {
                    if (view === browserWebView && addressEditor == null) addressLabel?.text = cleanAddress(view.url.orEmpty(), title)
                }

                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                    val host = browserTabHost ?: return false
                    val popup = WebView(this@InAppBrowserActivity)
                    popup.settings.javaScriptEnabled = true
                    popup.settings.domStorageEnabled = true
                    popup.settings.databaseEnabled = true
                    popup.settings.javaScriptCanOpenWindowsAutomatically = true
                    popup.settings.loadsImagesAutomatically = true
                    popup.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    popup.settings.userAgentString = activeUserAgent()
                    popup.settings.useWideViewPort = desktopMode
                    popup.settings.loadWithOverviewMode = desktopMode
                    popup.settings.setSupportMultipleWindows(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(popup, true)
                    popup.webViewClient = browserWebViewClient ?: WebViewClient()
                    popup.webChromeClient = browserWebChromeClient ?: WebChromeClient()
                    popup.setDownloadListener { url, agent, disposition, mime, _ ->
                        beginDirectDownload(url, agent, disposition, mime, popup.url.orEmpty())
                    }
                    installBrowserGestures(popup)
                    host.addView(popup, FrameLayout.LayoutParams(-1, -1))
                    browserTabs += popup
                    switchToTab(browserTabs.lastIndex)
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    return true
                }
            }
            browserWebViewClient = sharedWebViewClient
            browserWebChromeClient = sharedWebChromeClient
            webViewClient = sharedWebViewClient
            webChromeClient = sharedWebChromeClient
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                beginDirectDownload(url, userAgent, contentDisposition, mimeType, this.url.orEmpty())
            })
            this@InAppBrowserActivity.installBrowserGestures(this)
        }
        browserWebView = webView
        browserTabHost = FrameLayout(this).also { host ->
            browserTabs.clear()
            browserTabs += webView
            host.addView(webView, FrameLayout.LayoutParams(-1, -1))
        }
        if (toolbarPosition != "BOTTOM") {
            root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
            root.addView(progressView, LinearLayout.LayoutParams(-1, dp(2)))
        }
        root.addView(browserTabHost, LinearLayout.LayoutParams(-1, 0, 1f))

        val card = createDownloadCard()
        downloadCard = card
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), dp(8), dp(12), dp(4))
        })

        if (toolbarPosition == "BOTTOM") {
            root.addView(progressView, LinearLayout.LayoutParams(-1, dp(2)))
            root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
        }
        val navigationInset = View(this).apply { setBackgroundColor(DARK_TOOLBAR) }
        root.addView(navigationInset, LinearLayout.LayoutParams(-1, 0))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            statusInset.layoutParams = statusInset.layoutParams.apply { height = bars.top }
            navigationInset.layoutParams = navigationInset.layoutParams.apply { height = bars.bottom }
            insets
        }
        root.post { ViewCompat.requestApplyInsets(root) }
        updateNavigationButtons()
        return root
    }

    private fun createDownloadCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedBackground(Color.rgb(38, 38, 38), dp(14))
            visibility = View.GONE
        }
        val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val fileNameView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        downloadNameView = fileNameView
        titleRow.addView(fileNameView, LinearLayout.LayoutParams(0, dp(36), 1f))
        titleRow.addView(TextView(this).apply {
            text = getString(R.string.npmorphe_browser_download_cancel)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { cancelDownload() }
        })
        card.addView(titleRow)
        val downloadProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        downloadProgressView = downloadProgress
        card.addView(downloadProgress, LinearLayout.LayoutParams(-1, dp(4)))
        val detailsView = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, dp(5), 0, 0)
        }
        downloadDetailsView = detailsView
        card.addView(detailsView)
        return card
    }

    private fun iconButton(glyph: String, description: String, width: Int, action: (View) -> Unit) =
        TextView(this).apply {
            text = glyph
            contentDescription = description
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            isClickable = true
            isFocusable = true
            setOnClickListener { view -> action(view) }
            layoutParams = LinearLayout.LayoutParams(width, dp(48))
        }

    private fun showBrowserMenu(anchor: View) {
        lateinit var popup: android.widget.PopupWindow
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val shortcuts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun addShortcut(icon: String, label: String, action: () -> Unit) {
            shortcuts.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = label
                setPadding(dp(3), dp(6), dp(3), dp(6))
                addView(TextView(this@InAppBrowserActivity).apply {
                    text = icon
                    textSize = 21f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(-1, dp(26)))
                addView(TextView(this@InAppBrowserActivity).apply {
                    text = label
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setTextColor(Color.LTGRAY)
                    maxLines = 1
                }, LinearLayout.LayoutParams(-1, dp(16)))
                setOnClickListener { popup.dismiss(); action() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val bookmarked = browserData.state.value.bookmarks.firstOrNull { it.url == currentUrl }
        addShortcut("→", getString(R.string.npmorphe_apk_browser_forward)) {
            if (browserWebView?.canGoForward() == true) browserWebView?.goForward()
        }
        addShortcut(if (bookmarked == null) "☆" else "★", getString(R.string.npmorphe_browser_bookmarks_title)) {
            if (bookmarked == null) {
                browserData.addBookmark(browserWebView?.title.orEmpty(), currentUrl)
                Toast.makeText(this, R.string.npmorphe_browser_bookmark_added, Toast.LENGTH_SHORT).show()
            } else {
                browserData.deleteBookmark(bookmarked.id)
                Toast.makeText(this, R.string.delete, Toast.LENGTH_SHORT).show()
            }
        }
        addShortcut("↓", getString(R.string.npmorphe_downloads_title)) {
            startActivity(DownloadedApksActivity.intent(this))
        }
        addShortcut("↻", getString(R.string.refresh)) {
            if (pageLoading) browserWebView?.stopLoading() else browserWebView?.reload()
        }
        addShortcut("↗", getString(R.string.share)) { shareUrls(listOf(currentUrl)) }
        content.addView(shortcuts)
        content.addView(View(this).apply { setBackgroundColor(Color.DKGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
        val items: List<Pair<String, () -> Unit>> = listOf(
            getString(R.string.back) to { if (browserWebView?.canGoBack() == true) browserWebView?.goBack() },
            getString(R.string.npmorphe_browser_new_tab) to { openNewTab(configuredStartupUrl) },
            getString(R.string.npmorphe_browser_bookmarks_title) to { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_BOOKMARKS)) },
            getString(R.string.npmorphe_browser_history_title) to { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_HISTORY)) },
            getString(R.string.npmorphe_browser_userscripts_title) to { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_USERSCRIPTS)) },
            (if (desktopMode) "✓  " else "○  ") + getString(R.string.npmorphe_browser_desktop_site) to { setDesktopMode(!desktopMode) },
            getString(R.string.npmorphe_browser_settings_title) to { startActivity(BrowserSettingsActivity.intent(this, currentUrl)) },
            getString(R.string.npmorphe_browser_open_external) to { openExternalBrowser() },
            getString(R.string.home_apk_browser_set_default) to { saveCurrentAsDefault() },
            getString(R.string.npmorphe_browser_copy_link) to { copyCurrentLink() }
        )
        val menuItems = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEach { (label, action) ->
            menuItems.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { popup.dismiss(); action() }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(android.widget.ScrollView(this).apply { addView(menuItems) }, LinearLayout.LayoutParams(-1, dp(360)))
        popup = android.widget.PopupWindow(content, dp(304), -2, true).apply {
            setBackgroundDrawable(roundedBackground(DARK_TOOLBAR, dp(14)))
            elevation = dp(12).toFloat()
            isOutsideTouchable = true
        }
        popup.showAsDropDown(anchor, -dp(260), 0)
    }

    private fun showTabsMenu(anchor: View) {
        val selectedUrls = linkedSetOf<String>()
        var multiSelect = false
        lateinit var dialog: android.app.AlertDialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(TextView(this).apply {
            text = getString(R.string.npmorphe_browser_new_tab)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnClickListener { dialog.dismiss(); openNewTab(configuredStartupUrl) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(TextView(this).apply {
            text = getString(R.string.npmorphe_browser_tab_close_all)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnClickListener { dialog.dismiss(); closeAllTabs() }
        })
        content.addView(actions)
        val multiSelectToggle = android.widget.CheckBox(this).apply {
            text = getString(R.string.npmorphe_browser_tab_share)
            setTextColor(Color.WHITE)
            setOnCheckedChangeListener { _, checked -> multiSelect = checked }
        }
        content.addView(multiSelectToggle)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        browserTabs.toList().forEachIndexed { index, tab ->
            val url = tab.url.orEmpty()
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            val check = android.widget.CheckBox(this).apply {
                visibility = View.GONE
                setOnCheckedChangeListener { _, checked -> if (checked) selectedUrls += url else selectedUrls -= url }
            }
            row.addView(check)
            row.addView(TextView(this).apply {
                val title = tab.title?.takeIf(String::isNotBlank) ?: cleanAddress(url)
                text = "$title\n${cleanAddress(url)}"
                setTextColor(Color.WHITE)
                textSize = 14f
                setPadding(dp(8), dp(10), dp(8), dp(10))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setOnClickListener { dialog.dismiss(); switchToTab(index) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "×"
                textSize = 22f
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(8), dp(8), dp(8))
                contentDescription = getString(R.string.close)
                setOnClickListener { dialog.dismiss(); closeTab(index) }
            })
            rows.addView(row)
            multiSelectToggle.setOnCheckedChangeListener { _, checked ->
                multiSelect = checked
                for (childIndex in 0 until rows.childCount) {
                    (rows.getChildAt(childIndex) as? LinearLayout)?.getChildAt(0)?.visibility = if (checked) View.VISIBLE else View.GONE
                }
                if (!checked) selectedUrls.clear()
            }
        }
        content.addView(android.widget.ScrollView(this).apply {
            addView(rows)
            layoutParams = LinearLayout.LayoutParams(-1, dp(360))
        })
        dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.npmorphe_browser_tabs))
            .setView(content)
            .setPositiveButton(getString(R.string.share)) { _, _ -> shareUrls(selectedUrls.ifEmpty { setOf(currentUrl) }.toList()) }
            .setNegativeButton(getString(R.string.close), null)
            .create()
        dialog.show()
    }

    private fun closeTab(index: Int) {
        if (index !in browserTabs.indices) return
        if (browserTabs.size == 1) {
            browserWebView?.loadUrl(configuredStartupUrl)
            return
        }
        val removed = browserTabs.removeAt(index)
        (removed.parent as? ViewGroup)?.removeView(removed)
        disposeWebView(removed)
        switchToTab((index - 1).coerceAtLeast(0).coerceAtMost(browserTabs.lastIndex))
    }

    private fun closeAllTabs() {
        browserTabs.toList().forEach(::disposeWebView)
        browserTabs.clear()
        browserTabHost?.removeAllViews()
        openNewTab(configuredStartupUrl)
    }

    private fun shareUrls(urls: List<String>) {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, urls.distinct().joinToString("\n"))
        runCatching { startActivity(Intent.createChooser(intent, null)) }
    }

    private fun browserSearchEngineUrl(): String = browserData.state.value.searchUrl("Android apps")

    private fun openNewTab(url: String) {
        val host = browserTabHost ?: return
        desktopMode = defaultDesktopMode || userAgentMode == "DESKTOP"
        val tab = WebView(this@InAppBrowserActivity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.loadsImagesAutomatically = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.userAgentString = activeUserAgent()
            settings.useWideViewPort = desktopMode
            settings.loadWithOverviewMode = desktopMode
            settings.setSupportMultipleWindows(true)
            webViewClient = browserWebViewClient ?: WebViewClient()
            webChromeClient = browserWebChromeClient ?: WebChromeClient()
            setDownloadListener { downloadUrl, agent, disposition, mimeType, _ ->
                beginDirectDownload(downloadUrl, agent, disposition, mimeType, this.url.orEmpty())
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            this@InAppBrowserActivity.installBrowserGestures(this)
        }
        host.addView(tab, FrameLayout.LayoutParams(-1, -1))
        browserTabs += tab
        switchToTab(browserTabs.lastIndex)
        tab.loadUrl(url)
    }

    private fun switchToTab(index: Int) {
        if (index !in browserTabs.indices) return
        browserTabs.forEachIndexed { i, tab -> tab.visibility = if (i == index) View.VISIBLE else View.GONE }
        browserWebView = browserTabs[index]
        currentUrl = browserWebView?.url.orEmpty().ifBlank { currentUrl }
        addressLabel?.text = cleanAddress(currentUrl, browserWebView?.title)
        pageLoading = false
        progressBar?.visibility = View.GONE
        updateNavigationButtons()
    }

    private fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        browserTabs.forEach { tab ->
            tab.settings.userAgentString = activeUserAgent()
            tab.settings.useWideViewPort = enabled
            tab.settings.loadWithOverviewMode = enabled
            val current = tab.url.orEmpty()
            val adjusted = if (enabled) runCatching {
                val uri = Uri.parse(current)
                val host = uri.host.orEmpty().removePrefix("m.")
                if (host.isBlank()) current else uri.buildUpon().encodedAuthority(host).build().toString()
            }.getOrDefault(current) else current
            if (adjusted.isNotBlank()) tab.loadUrl(adjusted) else tab.reload()
        }
    }

    private fun activeUserAgent(): String = when {
        desktopMode -> DESKTOP_USER_AGENT
        userAgentMode == "CUSTOM" && customUserAgent.isNotBlank() -> customUserAgent
        else -> mobileUserAgent
    }

    private fun installBrowserGestures(view: WebView) {
        var downY = 0f
        var startedAtTop = false
        view.setOnTouchListener { _, event ->
            if (pullToRefreshEnabled) {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downY = event.y
                        startedAtTop = view.scrollY == 0
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (startedAtTop && view.scrollY == 0 && view === browserWebView &&
                            event.y - downY > dp(72) && !pageLoading
                        ) {
                            view.reload()
                        }
                        startedAtTop = false
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> startedAtTop = false
                }
            }
            false
        }
        view.setOnScrollChangeListener { _, _, scrollY, _, _ -> updateToolbarForScroll(scrollY) }
    }

    private fun updateToolbarForScroll(scrollY: Int) {
        if (!autoHideToolbar) {
            toolbarView?.translationY = 0f
            progressBar?.alpha = 1f
            lastWebScrollY = scrollY
            return
        }
        if (kotlin.math.abs(scrollY - lastWebScrollY) > dp(8)) {
            val hiding = scrollY > lastWebScrollY && scrollY > dp(32)
            val offset = if (toolbarPosition == "BOTTOM") dp(56).toFloat() else -dp(56).toFloat()
            toolbarView?.animate()?.translationY(if (hiding) offset else 0f)?.setDuration(160L)?.start()
            progressBar?.animate()?.alpha(if (hiding) 0f else 1f)?.setDuration(160L)?.start()
            if (hiding) progressBar?.visibility = View.GONE else if (pageLoading) progressBar?.visibility = View.VISIBLE
        }
        lastWebScrollY = scrollY
    }

    private fun applyToolbarPosition(position: String) {
        val root = browserRoot ?: return
        val toolbar = toolbarView ?: return
        val progress = progressBar ?: return
        val host = browserTabHost ?: return
        val card = downloadCard ?: return
        val normalizedPosition = if (position == "BOTTOM") "BOTTOM" else "TOP"
        if (normalizedPosition == toolbarPosition) return

        toolbarPosition = normalizedPosition
        toolbar.animate().cancel()
        toolbar.translationY = 0f
        progress.animate().cancel()
        progress.alpha = 1f
        root.removeView(toolbar)
        root.removeView(progress)
        root.removeView(host)
        root.removeView(card)
        if (normalizedPosition == "BOTTOM") {
            root.addView(host, 1, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(card, 2, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), dp(4)) })
            root.addView(progress, 3, LinearLayout.LayoutParams(-1, dp(2)))
            root.addView(toolbar, 4, LinearLayout.LayoutParams(-1, dp(56)))
        } else {
            root.addView(toolbar, 1, LinearLayout.LayoutParams(-1, dp(56)))
            root.addView(progress, 2, LinearLayout.LayoutParams(-1, dp(2)))
            root.addView(host, 3, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(card, 4, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), dp(4)) })
        }
        updateNavigationButtons()
    }

    private fun beginAddressEdit() {
        val container = addressContainer ?: return
        if (addressEditor != null) return
        container.removeAllViews()
        val editor = EditText(this).apply {
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(currentUrl)
            setSelectAllOnFocus(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(dp(14), 0, dp(42), 0)
            background = null
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigateToAddress(text.toString())
                    true
                } else false
            }
        }
        addressEditor = editor
        container.addView(editor, FrameLayout.LayoutParams(-1, -1))
        container.addView(TextView(this).apply {
            text = "×"
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            contentDescription = getString(R.string.clear)
            setOnClickListener { editor.text.clear(); editor.requestFocus() }
        }, FrameLayout.LayoutParams(dp(42), -1, Gravity.END))
        editor.requestFocus()
        editor.post {
            editor.selectAll()
            val input = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            input?.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun showAddressLabel() {
        val container = addressContainer ?: return
        addressEditor = null
        container.removeAllViews()
        val label = addressLabel ?: return
        label.text = cleanAddress(currentUrl)
        container.addView(label, FrameLayout.LayoutParams(-1, -1))
    }

    private fun navigateToAddress(value: String) {
        val address = value.trim()
        val destination = if (isHttpAddress(address)) address else browserData.state.value.searchUrl(address)
        currentUrl = destination
        val editor = addressEditor
        showAddressLabel()
        browserWebView?.loadUrl(destination)
        val inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        editor?.windowToken?.let { inputMethodManager?.hideSoftInputFromWindow(it, 0) }
    }

    private fun handleUrlScheme(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "javascript") {
            return false
        }
        return runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        }.getOrDefault(true)
    }

    private fun updateNavigationButtons() {
        reloadButton?.text = if (pageLoading) "×" else "↻"
        tabCounter?.text = browserTabs.size.coerceAtLeast(1).toString()
        toolbarDownloadStatus?.apply {
            text = "↓${activeDownloadIds.size}"
            visibility = if (activeDownloadIds.isNotEmpty()) View.VISIBLE else View.GONE
        }
        bottomDownloadStatus?.text = if (activeDownloadId != null) {
            getString(R.string.npmorphe_browser_downloading)
        } else ""
    }

    private fun beginDirectDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        referer: String
    ) {
        val agent = userAgent?.takeIf(String::isNotBlank) ?: mobileUserAgent
        val fileName = runCatching { resolveDownloadName(url, contentDisposition, mimeType) }.getOrDefault("download.apk")
        activeDownloadId = ApkDownloadService.enqueue(
            context = this,
            url = url,
            fileName = fileName,
            packageName = targetPackageName,
            versionName = requestedVersion,
            userAgent = agent,
            cookie = CookieManager.getInstance().getCookie(url),
            referer = referer
        )
        activeDownloadIds += activeDownloadId!!
        showDownloadCard(fileName, 0L, -1L, 0.0)
        updateNavigationButtons()
    }

    private fun showDownloadCard(fileName: String, downloaded: Long, total: Long, speedBytesPerSecond: Double) {
        runOnUiThread {
            if (isDestroyed || isFinishing) return@runOnUiThread
            downloadCard?.visibility = View.VISIBLE
            downloadNameView?.text = fileName
            val progress = downloadProgressView
            if (total > 0L) {
                progress?.isIndeterminate = false
                progress?.progress = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
            } else {
                progress?.isIndeterminate = true
            }
            val totalText = if (total > 0L) " / " + formatMegabytes(total) else ""
            val percentText = if (total > 0L) " (" + ((downloaded * 100L) / total).toInt().coerceIn(0, 100) + "%)" else ""
            val speedText = if (speedBytesPerSecond > 0.0) " · " + formatMegabytes(speedBytesPerSecond.toLong()) + "/s" else ""
            downloadDetailsView?.text = if (downloaded == 0L && total < 0L) {
                getString(R.string.npmorphe_browser_download_preparing)
            } else {
                formatMegabytes(downloaded) + totalText + percentText + speedText
            }
            bottomDownloadStatus?.text = if (total > 0L) {
                ((downloaded * 100L) / total).toInt().coerceIn(0, 100).toString() + "%"
            } else getString(R.string.npmorphe_browser_downloading)
        }
    }

    private fun rememberDownloadedFile(file: File, sourceUrl: String) {
        val packageId = targetPackageName?.takeIf(String::isNotBlank) ?: return
        val prefs = getSharedPreferences(DOWNLOAD_PREFERENCES, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(downloadKey(packageId, "file"), file.absolutePath)
            .putString(downloadKey(packageId, "version"), requestedVersion)
            .putString(downloadKey(packageId, "url"), sourceUrl)
            .apply()
    }

    private fun cancelDownload() {
        activeDownloadId?.let {
            ApkDownloadService.cancel(this, it)
            activeDownloadIds.remove(it)
        }
        activeDownloadId = activeDownloadIds.lastOrNull()
        downloadCard?.visibility = if (activeDownloadId == null) View.GONE else View.VISIBLE
        updateNavigationButtons()
    }

    private fun requestClose() {
        finish()
    }

    private fun saveCurrentAsDefault() {
        if (!isHttpAddress(currentUrl)) return
        lifecycleScope.launch {
            val packageId = targetPackageName
            if (packageId.isNullOrBlank()) {
                preferences.apkBrowserDefaultUrl.update(currentUrl)
            } else {
                val prefix = packageId + APK_BROWSER_APP_DEFAULT_URL_SEPARATOR
                val current = preferences.apkBrowserAppDefaultUrls.get()
                preferences.apkBrowserAppDefaultUrls.update(
                    (current.filterNot { it.startsWith(prefix) } + (prefix + currentUrl)).toSet()
                )
            }
            Toast.makeText(this@InAppBrowserActivity, R.string.home_apk_browser_default_saved, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyCurrentLink() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("NPmorphe browser link", currentUrl))
        Toast.makeText(this, R.string.npmorphe_browser_link_copied, Toast.LENGTH_SHORT).show()
    }

    private fun openExternalBrowser() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))) }
            .onFailure { Toast.makeText(this, R.string.npmorphe_browser_external_failed, Toast.LENGTH_SHORT).show() }
    }

    private fun cleanAddress(url: String, title: String? = null): String {
        val host = runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()
        return title?.takeIf(String::isNotBlank) ?: host ?: url
    }

    private fun roundedBackground(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun formatMegabytes(bytes: Long): String =
        String.format(Locale.getDefault(), "%.1f MB", bytes / BYTES_PER_MEGABYTE)

    private fun disposeWebView(view: WebView) {
        runCatching { view.stopLoading() }
        runCatching { view.setDownloadListener(null) }
        runCatching { view.webChromeClient = WebChromeClient() }
        runCatching { view.webViewClient = WebViewClient() }
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.destroy() }
        if (browserWebView === view) browserWebView = null
    }

    override fun onDestroy() {
        downloadObserverJob?.cancel()
        browserTabs.toList().forEach(::disposeWebView)
        browserTabs.clear()
        browserWebViewClient = null
        browserWebChromeClient = null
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
        private const val DOWNLOAD_PREFERENCES = "npmorphe_downloaded_base_apks"
        private const val DARK_BACKGROUND = 0xFF121212.toInt()
        private const val DARK_TOOLBAR = 0xFF191919.toInt()
        private const val DARK_PILL = 0xFF2B2B2B.toInt()
        private const val BYTES_PER_MEGABYTE = 1024.0 * 1024.0
        private const val TAG = "NPmorpheBrowser"
        private const val DESKTOP_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun intent(
            context: Context,
            initialUrl: String,
            packageName: String?,
            appName: String?,
            requestedVersion: String?,
            isStandalone: Boolean,
            returnOnDownload: Boolean = false
        ) = Intent(context, InAppBrowserActivity::class.java).apply {
            putExtra(EXTRA_INITIAL_URL, initialUrl)
            putExtra(EXTRA_PACKAGE_NAME, packageName)
            putExtra(EXTRA_APP_NAME, appName)
            putExtra(EXTRA_REQUESTED_VERSION, requestedVersion)
            putExtra(EXTRA_STANDALONE, isStandalone)
            putExtra(EXTRA_RETURN_ON_DOWNLOAD, returnOnDownload)
        }

        fun findLatestDownloadedBaseApk(
            context: Context,
            packageName: String?,
            requestedVersion: String?
        ): DownloadedBaseApk? {
            val packageId = packageName?.takeIf(String::isNotBlank) ?: return null
            val prefs = context.getSharedPreferences(DOWNLOAD_PREFERENCES, Context.MODE_PRIVATE)
            val filePath = prefs.getString(downloadKey(packageId, "file"), null) ?: return null
            val file = File(filePath)
            if (!file.isFile || file.length() <= 0L) {
                prefs.edit()
                    .remove(downloadKey(packageId, "file"))
                    .remove(downloadKey(packageId, "version"))
                    .remove(downloadKey(packageId, "url"))
                    .apply()
                return null
            }
            val savedVersion = prefs.getString(downloadKey(packageId, "version"), null)
            if (!requestedVersion.isNullOrBlank() && !savedVersion.isNullOrBlank() &&
                normalizeVersion(requestedVersion) != normalizeVersion(savedVersion)
            ) return null
            return DownloadedBaseApk(
                file = file,
                requestedVersion = savedVersion,
                sourceUrl = prefs.getString(downloadKey(packageId, "url"), null)
            )
        }

        private fun downloadKey(packageName: String, field: String) = "$packageName:$field"

        private fun normalizeVersion(value: String) = value.trim().removePrefix("v").lowercase(Locale.ROOT)
    }
}

private fun findAppDefaultUrl(values: Collection<String>, packageName: String): String? =
    values.firstNotNullOfOrNull { record ->
        val split = record.indexOf(APK_BROWSER_APP_DEFAULT_URL_SEPARATOR)
        if (split > 0 && record.substring(0, split) == packageName) record.substring(split + 1) else null
    }

private fun isHttpAddress(value: String): Boolean {
    val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
    return (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
}

private fun expandApkBrowserTemplate(template: String, appName: String?, packageName: String?, requestedVersion: String?): String {
    val query = appName?.takeIf(String::isNotBlank) ?: packageName?.takeIf(String::isNotBlank) ?: "Android apps"
    return template.replace("{query}", Uri.encode(query))
        .replace("{app}", Uri.encode(appName.orEmpty()))
        .replace("{package}", Uri.encode(packageName.orEmpty()))
        .replace("{version}", Uri.encode(requestedVersion.orEmpty()))
}

private fun normalizeApkBrowserAddress(value: String): String {
    val input = value.trim()
    if (input.isEmpty()) return APK_BROWSER_DEFAULT_URL.replace("{query}", "Android%20apps")
    val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(input)
    val candidate = if (hasScheme) input else if (!input.any(Char::isWhitespace) && input.contains('.')) {
        "https://" + input
    } else "https://www.google.com/search?q=" + Uri.encode(input)
    return if (isHttpAddress(candidate)) candidate else "https://www.google.com/search?q=" + Uri.encode(input)
}

private fun resolveDownloadName(url: String, disposition: String?, mimeType: String?): String {
    val guessed = safeDownloadName(URLUtil.guessFileName(url, disposition, mimeType))
    if (isApkFileName(guessed)) return guessed
    val urlName = safeDownloadName(Uri.parse(url).lastPathSegment.orEmpty())
    if (isApkFileName(urlName)) return urlName
    if (mimeType?.contains("text/html", ignoreCase = true) == true) {
        throw IOException("The site returned a web page rather than an APK.")
    }
    val extension = when {
        mimeType?.contains("apkm", ignoreCase = true) == true -> ".apkm"
        mimeType?.contains("apks", ignoreCase = true) == true -> ".apks"
        mimeType?.contains("xapk", ignoreCase = true) == true -> ".xapk"
        else -> ".apk"
    }
    return guessed.substringBeforeLast('.', guessed) + extension
}

private fun safeDownloadName(name: String) =
    name.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .take(150)
        .ifBlank { "download.apk" }

private fun isApkFileName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return listOf(".apk", ".apkm", ".apks", ".xapk").any(lower::endsWith)
}
