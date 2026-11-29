/*
 * Copyright 2026 Morphe.
 */

package app.morphe.manager.ui.screen.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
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
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.*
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
    private var quickActions = setOf("FORWARD", "BOOKMARK", "DOWNLOADS", "REFRESH", "SHARE")
    private var autoHideToolbar = false
    private var pullToRefreshEnabled = true
    private var toolbarHiddenByScroll = false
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
    private var bookmarkButton: TextView? = null
    private var refreshIndicator: ProgressBar? = null
    private var reloadButton: View? = null
    private var downloadCard: LinearLayout? = null
    private var downloadNameView: TextView? = null
    private var downloadProgressView: ProgressBar? = null
    private var downloadDetailsView: TextView? = null
    private var pageLoading = false
    private val loadingUiState = mutableStateOf(false)
    private var currentUrl = ""
    private var previousSafeUrl: String? = null
    private var recoveringCacheMiss = false
    private var targetPackageName: String? = null
    private var appName: String? = null
    private var requestedVersion: String? = null
    private var activeDownloadId: String? = null
    private val activeDownloadIds = linkedSetOf<String>()
    private val downloadTriggeredUrls = linkedSetOf<String>()
    private var returnOnDownload = false
    private var downloadObserverJob: Job? = null
    private lateinit var mobileUserAgent: String
    private var browserSurfaceColor = DARK_BACKGROUND
    private var browserToolbarColor = DARK_TOOLBAR
    private var browserPillColor = DARK_PILL
    private var browserTextColor = Color.WHITE
    private var browserMutedTextColor = Color.LTGRAY
    private var browserAccentColor = 0xFFD0BCFF.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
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
            quickActions = preferences.browserQuickActions.get()
            autoHideToolbar = preferences.browserAutoHideToolbar.get()
            pullToRefreshEnabled = preferences.browserPullToRefresh.get()
            userAgentMode = preferences.browserUserAgentMode.get()
            customUserAgent = preferences.browserCustomUserAgent.get()
            loadBrowserPalette()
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
                "LAST_VISITED" -> browserData.lastVisitedUrl()?.takeIf(::isHttpAddress)
                    ?: savedDefault ?: suppliedUrl ?: builtIn
                "BLANK" -> "about:blank"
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
                        ApkDownloadStatus.QUEUED, ApkDownloadStatus.DOWNLOADING -> updateNavigationButtons()
                        ApkDownloadStatus.PAUSED -> updateNavigationButtons()
                        ApkDownloadStatus.FAILED -> {
                            activeDownloadIds.remove(record.id)
                            activeDownloadId = null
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
            loadBrowserPalette()
            val nextStartupPage = preferences.browserStartupPage.get()
            val packageId = targetPackageName
            val appDefault = packageId?.let { findAppDefaultUrl(preferences.apkBrowserAppDefaultUrls.get(), it) }
            val globalDefault = preferences.apkBrowserDefaultUrl.get().takeIf(String::isNotBlank)
            val savedDefault = (appDefault ?: globalDefault)
                ?.let { normalizeApkBrowserAddress(expandApkBrowserTemplate(it, appName, packageId, requestedVersion)) }
            val suppliedUrl = intent.getStringExtra(EXTRA_INITIAL_URL).orEmpty()
                .takeIf(::isHttpAddress)
                ?.let { normalizeApkBrowserAddress(expandApkBrowserTemplate(it, appName, packageId, requestedVersion)) }
            val builtInUrl = normalizeApkBrowserAddress(expandApkBrowserTemplate(APK_BROWSER_DEFAULT_URL, appName, packageId, requestedVersion))
            configuredStartupUrl = when (nextStartupPage) {
                "LAST_VISITED" -> browserData.lastVisitedUrl()?.takeIf(::isHttpAddress) ?: savedDefault ?: suppliedUrl ?: builtInUrl
                "BLANK" -> "about:blank"
                "CUSTOM" -> preferences.browserCustomHomepage.get().takeIf(::isHttpAddress)?.let(::normalizeApkBrowserAddress) ?: savedDefault ?: suppliedUrl ?: builtInUrl
                else -> savedDefault ?: suppliedUrl ?: builtInUrl
            }
            val sessionPrefs = getSharedPreferences(SESSION_PREFERENCES, Context.MODE_PRIVATE)
            if (sessionPrefs.getBoolean(CLEAR_TABS_ON_RESUME, false)) {
                sessionPrefs.edit().remove(CLEAR_TABS_ON_RESUME).apply()
                closeAllTabs()
            }
            val nextToolbarPosition = preferences.browserToolbarPosition.get()
            quickActions = preferences.browserQuickActions.get()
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
                toolbarHiddenByScroll = false
                toolbarView?.animate()?.cancel()
                toolbarView?.apply { visibility = View.VISIBLE; translationY = 0f; alpha = 1f }
                progressBar?.animate()?.cancel()
                progressBar?.apply { alpha = 1f; visibility = if (pageLoading) View.VISIBLE else View.GONE }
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
            setBackgroundColor(browserSurfaceColor)
        }
        browserRoot = root
        val statusInset = View(this)
        root.addView(statusInset, LinearLayout.LayoutParams(-1, 0))

        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setBackgroundColor(browserToolbarColor)
        }
        toolbar.addView(iconButton(MaterialSymbols.Rounded.Arrow_back, getString(R.string.back), dp(48)) {
            if (browserWebView?.canGoBack() == true) browserWebView?.goBack() else finish()
        })
        val addressBox = FrameLayout(this).apply {
            background = roundedBackground(browserPillColor, dp(24))
            minimumHeight = dp(44)
            isClickable = true
            isFocusable = true
        }
        val addressText = TextView(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textSize = 14f
            setTextColor(browserTextColor)
            setPadding(dp(14), 0, dp(54), 0)
            text = cleanAddress(currentUrl)
            setOnClickListener { beginAddressEdit() }
        }
        addressLabel = addressText
        addressBox.addView(addressText, FrameLayout.LayoutParams(-1, -1))
        addressBox.addView(refreshButton(dp(44)), FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL))
        addressContainer = addressBox
        toolbar.addView(addressBox, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        bookmarkButton = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 21f
            setTextColor(browserTextColor)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            contentDescription = getString(R.string.npmorphe_browser_bookmarks_title)
            setOnClickListener { toggleCurrentBookmark() }
        }
        toolbar.addView(bookmarkButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        updateBookmarkButton()
        toolbarDownloadStatus = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(8), 0)
            background = roundedBackground(DARK_PILL, dp(12))
            visibility = View.GONE
            contentDescription = getString(R.string.npmorphe_downloads_title)
            setOnClickListener { startActivity(DownloadedApksActivity.intent(this@InAppBrowserActivity)) }
        }
        toolbar.addView(toolbarDownloadStatus, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(2), 0, dp(2), 0)
        })
        val tabButton = TextView(this).apply {
            text = "1"
            gravity = Gravity.CENTER
            textSize = 14f
            setTextColor(browserTextColor)
            background = roundedBackground(browserPillColor, dp(10))
            contentDescription = getString(R.string.npmorphe_browser_tabs)
            setOnClickListener(::showTabsMenu)
        }
        tabCounter = tabButton
        toolbar.addView(tabButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply { setMargins(dp(2), 0, dp(2), 0) })
        toolbar.addView(iconButton(MaterialSymbols.Rounded.More_vert, getString(R.string.npmorphe_browser_more_options), dp(48), ::showBrowserMenu))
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
                        clearAddressFocusAndHideIme()
                        if (currentUrl != url && isHttpAddress(currentUrl)) previousSafeUrl = currentUrl
                        syncAddress(url)
                        pageLoading = true
                        refreshIndicator?.visibility = View.GONE
                        updateNavigationButtons()
                    }
                    browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_START).forEach { script ->
                        view.evaluateJavascript(script.source, null)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    if (url !in downloadTriggeredUrls) browserData.recordVisit(url, view.title.orEmpty())
                    browserData.scriptsFor(url, UserScriptRunAt.DOCUMENT_END).forEach { script ->
                        view.evaluateJavascript(script.source, null)
                    }
                    if (view === browserWebView) {
                        syncAddress(url)
                        pageLoading = false
                        progressBar?.visibility = View.GONE
                        refreshIndicator?.visibility = View.GONE
                        updateNavigationButtons()
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (view === browserWebView && url != null) syncAddress(url)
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
            refreshIndicator = ProgressBar(this).apply {
                isIndeterminate = true
                visibility = View.GONE
                elevation = dp(8).toFloat()
                background = roundedBackground(DARK_TOOLBAR, dp(24))
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            host.addView(refreshIndicator, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        }
        if (toolbarPosition != "BOTTOM") {
            root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
            root.addView(progressView, LinearLayout.LayoutParams(-1, dp(2)))
        }
        root.addView(browserTabHost, LinearLayout.LayoutParams(-1, 0, 1f))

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
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            navigationInset.layoutParams = navigationInset.layoutParams.apply {
                height = if (toolbarPosition == "BOTTOM") maxOf(bars.bottom, ime) else bars.bottom
            }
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

    private fun iconButton(icon: ImageVector, description: String, width: Int, action: (View) -> Unit): ComposeView {
        val button = ComposeView(this)
        button.contentDescription = description
        button.setContent {
            IconButton(onClick = { action(button) }, modifier = Modifier.size(48.dp)) {
                Icon(icon, contentDescription = description, tint = androidx.compose.ui.graphics.Color.White)
            }
        }
        button.layoutParams = LinearLayout.LayoutParams(width.coerceAtLeast(dp(48)), dp(48))
        return button
    }

    private fun popupActionButton(symbol: String, description: String, width: Int, action: (View) -> Unit): TextView =
        TextView(this).apply {
            text = symbol
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundedBackground(DARK_PILL, dp(12))
            contentDescription = description
            isClickable = true
            isFocusable = true
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setOnClickListener { action(this) }
            layoutParams = LinearLayout.LayoutParams(width.coerceAtLeast(dp(48)), dp(48))
        }

    private fun refreshButton(width: Int): ComposeView {
        val button = ComposeView(this)
        button.contentDescription = getString(R.string.refresh)
        button.setContent {
            IconButton(onClick = { if (pageLoading) browserWebView?.stopLoading() else browserWebView?.reload() }, modifier = Modifier.size(48.dp)) {
                Icon(
                    if (loadingUiState.value) MaterialSymbols.Rounded.Close else MaterialSymbols.Rounded.Refresh,
                    contentDescription = if (loadingUiState.value) getString(R.string.npmorphe_browser_download_cancel) else getString(R.string.refresh),
                    tint = androidx.compose.ui.graphics.Color.White
                )
            }
        }
        button.layoutParams = LinearLayout.LayoutParams(width.coerceAtLeast(dp(48)), dp(48))
        return button
    }

    private fun showBrowserMenu(anchor: View) {
        lateinit var popup: android.widget.PopupWindow
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val shortcuts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        shortcuts.background = roundedBackground(browserPillColor, dp(16))
        fun addShortcut(symbol: String, label: String, action: () -> Unit) {
            shortcuts.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                contentDescription = label
                setPadding(dp(3), dp(6), dp(3), dp(6))
                addView(popupActionButton(symbol, label, dp(44)) { popup.dismiss(); action() })
                addView(TextView(this@InAppBrowserActivity).apply {
                    text = label
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setTextColor(browserMutedTextColor)
                    maxLines = 1
                }, LinearLayout.LayoutParams(-1, dp(16)))
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val bookmarked = browserData.state.value.bookmarks.firstOrNull { it.url == currentUrl }
        val shortcutActions: List<Pair<String, Triple<String, String, () -> Unit>>> = listOf(
            "FORWARD" to Triple("→", getString(R.string.npmorphe_apk_browser_forward)) {
                val webView = browserWebView
                if (webView?.canGoForward() == true) webView.goForward()
                Unit
            },
            "BOOKMARK" to Triple(if (bookmarked == null) "☆" else "★", getString(R.string.npmorphe_browser_bookmarks_title)) {
                if (bookmarked == null) {
                    browserData.addBookmark(browserWebView?.title.orEmpty(), currentUrl)
                    Toast.makeText(this, R.string.npmorphe_browser_bookmark_added, Toast.LENGTH_SHORT).show()
                } else {
                    browserData.deleteBookmark(bookmarked.id)
                    Toast.makeText(this, R.string.delete, Toast.LENGTH_SHORT).show()
                }
            },
            "DOWNLOADS" to Triple("↓", getString(R.string.npmorphe_downloads_title)) {
                startActivity(DownloadedApksActivity.intent(this))
            },
            "REFRESH" to Triple(if (pageLoading) "×" else "↻", getString(R.string.refresh)) {
                if (pageLoading) browserWebView?.stopLoading() else browserWebView?.reload()
                Unit
            },
            "SHARE" to Triple("↗", getString(R.string.share)) { shareUrls(listOf(currentUrl)) }
        )
        shortcutActions.filter { it.first in quickActions }.forEach { (_, action) ->
            addShortcut(action.first, action.second, action.third)
        }
        content.addView(shortcuts)
        content.addView(View(this).apply { setBackgroundColor(Color.DKGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
        val items: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("+", getString(R.string.npmorphe_browser_new_tab)) { openNewTab(configuredStartupUrl) },
            Triple("☆", getString(R.string.npmorphe_browser_bookmarks_title)) { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_BOOKMARKS)) },
            Triple("◷", getString(R.string.npmorphe_browser_history_title)) { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_HISTORY)) },
            Triple("↓", getString(R.string.npmorphe_downloads_title)) { startActivity(DownloadedApksActivity.intent(this)) },
            Triple("{ }", getString(R.string.npmorphe_browser_userscripts_title)) { startActivity(BrowserSettingsActivity.intent(this, currentUrl, BrowserSettingsActivity.PAGE_USERSCRIPTS)) },
            Triple("◎", getString(R.string.npmorphe_browser_desktop_site)) { setDesktopMode(!desktopMode) },
            Triple("⧉", getString(R.string.npmorphe_browser_copy_link)) { copyCurrentLink() },
            Triple("☆", getString(R.string.home_apk_browser_set_default)) { saveCurrentAsDefault() },
            Triple("↗", getString(R.string.npmorphe_browser_open_external)) { openExternalBrowser() },
            Triple("⋮", getString(R.string.npmorphe_browser_settings_title)) { startActivity(BrowserSettingsActivity.intent(this, currentUrl)) }
        )
        val menuItems = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val visibleMenuItems = items + Triple("▣", getString(R.string.npmorphe_browser_save_page), ::saveCurrentPage)
        visibleMenuItems.forEachIndexed { index, (symbol, label, action) ->
            if (index == 1 || index == 4 || index == 6) menuItems.addView(View(this).apply { setBackgroundColor(Color.DKGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setOnClickListener { popup.dismiss(); action() }
                addView(popupActionButton(symbol, label, dp(44)) { popup.dismiss(); action() })
                addView(TextView(this@InAppBrowserActivity).apply {
                    text = label
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, dp(12), 0)
                }, LinearLayout.LayoutParams(0, -1, 1f))
            }
            menuItems.addView(row, LinearLayout.LayoutParams(-1, dp(48)))
        }
        content.addView(android.widget.ScrollView(this).apply { addView(menuItems) }, LinearLayout.LayoutParams(-1, dp(360)))
        popup = android.widget.PopupWindow(content, dp(304), -2, true).apply {
            setBackgroundDrawable(roundedBackground(browserToolbarColor, dp(18)))
            elevation = dp(12).toFloat()
            isOutsideTouchable = true
        }
        if (toolbarPosition == "BOTTOM") {
            content.measure(
                View.MeasureSpec.makeMeasureSpec(dp(304), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val position = IntArray(2)
            anchor.getLocationOnScreen(position)
            val x = (position[0] + anchor.width - dp(304)).coerceAtLeast(0)
            val y = (position[1] - content.measuredHeight - dp(8)).coerceAtLeast(0)
            popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, x, y)
        } else {
            popup.showAsDropDown(anchor, -dp(260), 0)
        }
    }

    private fun showTabsMenu(anchor: View) {
        val selectedIndexes = linkedSetOf<Int>()
        var multiSelect = false
        lateinit var dialog: android.app.AlertDialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        val topActions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun actionChip(symbol: String, label: String, action: () -> Unit): View = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = roundedBackground(DARK_PILL, dp(14))
            setPadding(dp(4), 0, dp(12), 0)
            addView(popupActionButton(symbol, label, dp(44)) { action() })
            addView(TextView(this@InAppBrowserActivity).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 13f
            })
            setOnClickListener { action() }
        }
        topActions.addView(actionChip("+", getString(R.string.npmorphe_browser_new_tab)) {
            dialog.dismiss(); openNewTab(configuredStartupUrl)
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(0, 0, dp(6), 0) })
        topActions.addView(actionChip("×", getString(R.string.npmorphe_browser_tab_close_all)) {
            dialog.dismiss(); closeAllTabs()
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        content.addView(topActions)
        val selectionActions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        content.addView(selectionActions)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderTabs() {
            rows.removeAllViews()
            selectionActions.removeAllViews()
            selectionActions.visibility = if (multiSelect) View.VISIBLE else View.GONE
            topActions.visibility = if (multiSelect) View.GONE else View.VISIBLE
            if (multiSelect) {
                selectionActions.addView(TextView(this@InAppBrowserActivity).apply {
                    text = getString(R.string.npmorphe_browser_tabs_selected_count, selectedIndexes.size)
                    setTextColor(Color.WHITE)
                    textSize = 14f
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
                selectionActions.addView(actionChip("↗", getString(R.string.npmorphe_browser_tab_share_selected)) {
                    val urls = selectedIndexes.mapNotNull { browserTabs.getOrNull(it)?.url }.distinct()
                    dialog.dismiss()
                    shareUrls(urls)
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(0, dp(6), dp(6), dp(6)) })
                selectionActions.addView(actionChip("×", getString(R.string.npmorphe_browser_tab_close_selected)) {
                    val closing = selectedIndexes.sortedDescending()
                    dialog.dismiss()
                    closing.forEach(::closeTab)
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(0, dp(6), 0, dp(6)) })
            }
            browserTabs.toList().forEachIndexed { index, tab ->
                val url = tab.url.orEmpty()
                val selected = index in selectedIndexes
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBackground(
                        if (index == browserTabs.indexOf(browserWebView)) browserAccentColor else browserToolbarColor,
                        dp(16)
                    )
                    setPadding(dp(6), dp(2), dp(4), dp(2))
                    isClickable = true
                    isFocusable = true
                }
                if (multiSelect) row.addView(popupActionButton(
                    if (selected) "✓" else "○",
                    getString(R.string.npmorphe_browser_tab_selected), dp(44)
                ) { selectedIndexes.remove(index).also { if (!it) selectedIndexes.add(index) }; renderTabs() })
                else row.addView(popupActionButton("◉", getString(R.string.npmorphe_browser_tabs), dp(44)) { switchToTab(index); dialog.dismiss() })
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@InAppBrowserActivity).apply {
                        text = tab.title?.takeIf(String::isNotBlank) ?: cleanAddress(url)
                        setTextColor(browserTextColor)
                        textSize = 14f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@InAppBrowserActivity).apply {
                        text = cleanAddress(url)
                        setTextColor(browserMutedTextColor)
                        textSize = 11f
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }, LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
                row.addView(popupActionButton("×", getString(R.string.close), dp(44)) { dialog.dismiss(); closeTab(index) })
                row.setOnClickListener {
                    if (multiSelect) {
                        if (!selectedIndexes.add(index)) selectedIndexes.remove(index)
                        renderTabs()
                    } else {
                        dialog.dismiss()
                        switchToTab(index)
                    }
                }
                row.setOnLongClickListener {
                    multiSelect = true
                    selectedIndexes += index
                    renderTabs()
                    true
                }
                rows.addView(row, LinearLayout.LayoutParams(-1, dp(66)).apply { setMargins(0, dp(4), 0, dp(4)) })
            }
        }
        renderTabs()
        content.addView(android.widget.ScrollView(this).apply {
            addView(rows)
            layoutParams = LinearLayout.LayoutParams(-1, dp(360))
        })
        dialog = android.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.npmorphe_browser_tabs))
            .setView(content)
            .create()
        dialog.show()
        dialog.window?.setBackgroundDrawable(roundedBackground(browserToolbarColor, dp(24)))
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
        updateBookmarkButton()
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

    private suspend fun loadBrowserPalette() {
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val dark = when (preferences.theme.get().name) {
            "LIGHT" -> false
            "DARK" -> true
            else -> systemDark
        }
        val pureBlack = dark && preferences.pureBlackTheme.get()
        browserSurfaceColor = when {
            pureBlack -> Color.BLACK
            dark -> DARK_BACKGROUND
            else -> 0xFFF7F5FA.toInt()
        }
        browserToolbarColor = when {
            pureBlack -> Color.BLACK
            dark -> DARK_TOOLBAR
            else -> 0xFFEDEAF1.toInt()
        }
        browserPillColor = if (dark) DARK_PILL else 0xFFE5E1E8.toInt()
        browserTextColor = if (dark) Color.WHITE else 0xFF1B1B1F.toInt()
        browserMutedTextColor = if (dark) Color.LTGRAY else 0xFF49454F.toInt()
        browserAccentColor = runCatching {
            Color.parseColor(preferences.customAccentColor.get().takeIf(String::isNotBlank)
                ?: preferences.customThemeColor.get())
        }.getOrDefault(if (dark) 0xFFD0BCFF.toInt() else 0xFF6750A4.toInt())
        window.statusBarColor = browserSurfaceColor
        window.navigationBarColor = browserToolbarColor
        window.decorView.systemUiVisibility = if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        browserRoot?.setBackgroundColor(browserSurfaceColor)
        toolbarView?.setBackgroundColor(browserToolbarColor)
        addressContainer?.background = roundedBackground(browserPillColor, dp(24))
        addressLabel?.setTextColor(browserTextColor)
        toolbarDownloadStatus?.apply { setTextColor(browserTextColor); background = roundedBackground(browserPillColor, dp(12)) }
        tabCounter?.apply { setTextColor(browserTextColor); background = roundedBackground(browserPillColor, dp(10)) }
        updateBookmarkButton()
    }

    private fun installBrowserGestures(view: WebView) {
        var downY = 0f
        var startedAtTop = false
        view.setOnTouchListener { _, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN && addressEditor != null) {
                clearAddressFocusAndHideIme()
            }
            if (pullToRefreshEnabled) {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downY = event.y
                        startedAtTop = view.scrollY == 0
                        if (view === browserWebView) refreshIndicator?.visibility = View.GONE
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val drag = event.y - downY
                        if (view === browserWebView && startedAtTop && view.scrollY == 0 && drag > dp(40) && !pageLoading) {
                            refreshIndicator?.apply {
                                visibility = View.VISIBLE
                                translationY = (drag - dp(44)).coerceAtMost(dp(48).toFloat())
                            }
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        val shouldRefresh = startedAtTop && view.scrollY == 0 && view === browserWebView &&
                            event.y - downY >= dp(88) && !pageLoading
                        if (shouldRefresh) {
                            refreshIndicator?.apply { visibility = View.VISIBLE; translationY = 0f }
                            view.reload()
                        } else if (view === browserWebView) {
                            refreshIndicator?.visibility = View.GONE
                        }
                        startedAtTop = false
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        startedAtTop = false
                        if (view === browserWebView) refreshIndicator?.visibility = View.GONE
                    }
                }
            } else if (view === browserWebView) {
                refreshIndicator?.visibility = View.GONE
            }
            false
        }
        view.setOnScrollChangeListener { _, _, scrollY, _, _ -> updateToolbarForScroll(scrollY) }
    }

    private fun updateToolbarForScroll(scrollY: Int) {
        if (!autoHideToolbar) {
            toolbarHiddenByScroll = false
            toolbarView?.animate()?.cancel()
            toolbarView?.apply { visibility = View.VISIBLE; translationY = 0f; alpha = 1f }
            progressBar?.animate()?.cancel()
            progressBar?.apply { alpha = 1f; visibility = if (pageLoading) View.VISIBLE else View.GONE }
            lastWebScrollY = scrollY
            return
        }
        if (kotlin.math.abs(scrollY - lastWebScrollY) > dp(8)) {
            val hiding = scrollY > lastWebScrollY && scrollY > dp(32)
            if (hiding != toolbarHiddenByScroll) {
                toolbarHiddenByScroll = hiding
                val toolbar = toolbarView ?: return
                val progress = progressBar
                toolbar.animate().cancel()
                progress?.animate()?.cancel()
                if (hiding) {
                    val offset = if (toolbarPosition == "BOTTOM") dp(56).toFloat() else 0f
                    toolbar.animate().translationY(offset).alpha(0f).setDuration(160L).withEndAction {
                        if (toolbarHiddenByScroll) {
                            toolbar.visibility = View.GONE
                            toolbar.translationY = 0f
                            toolbar.alpha = 1f
                        }
                    }.start()
                    progress?.let { bar ->
                        bar.animate()
                            .alpha(0f)
                            .setDuration(160L)
                            .withEndAction {
                            if (toolbarHiddenByScroll) {
                                bar.visibility = View.GONE
                                bar.alpha = 1f
                            }
                            }
                            .start()
                    }
                } else {
                    toolbar.apply {
                        visibility = View.VISIBLE
                        translationY = if (toolbarPosition == "BOTTOM") dp(56).toFloat() else 0f
                        alpha = 0f
                    }
                    toolbar.animate().translationY(0f).alpha(1f).setDuration(160L).start()
                    if (pageLoading) {
                        progress?.apply { visibility = View.VISIBLE; alpha = 0f }
                        progress?.animate()?.alpha(1f)?.setDuration(160L)?.start()
                    } else {
                        progress?.visibility = View.GONE
                    }
                }
            }
        }
        lastWebScrollY = scrollY
    }

    private fun applyToolbarPosition(position: String) {
        val root = browserRoot ?: return
        val toolbar = toolbarView ?: return
        val progress = progressBar ?: return
        val host = browserTabHost ?: return
        val normalizedPosition = if (position == "BOTTOM") "BOTTOM" else "TOP"
        if (normalizedPosition == toolbarPosition) return

        toolbarPosition = normalizedPosition
        toolbar.animate().cancel()
        toolbarHiddenByScroll = false
        toolbar.visibility = View.VISIBLE
        toolbar.translationY = 0f
        toolbar.alpha = 1f
        progress.animate().cancel()
        progress.visibility = if (pageLoading) View.VISIBLE else View.GONE
        progress.alpha = 1f
        root.removeView(toolbar)
        root.removeView(progress)
        root.removeView(host)
        if (normalizedPosition == "BOTTOM") {
            root.addView(host, 1, LinearLayout.LayoutParams(-1, 0, 1f))
            root.addView(progress, 2, LinearLayout.LayoutParams(-1, dp(2)))
            root.addView(toolbar, 3, LinearLayout.LayoutParams(-1, dp(56)))
        } else {
            root.addView(toolbar, 1, LinearLayout.LayoutParams(-1, dp(56)))
            root.addView(progress, 2, LinearLayout.LayoutParams(-1, dp(2)))
            root.addView(host, 3, LinearLayout.LayoutParams(-1, 0, 1f))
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
        container.addView(iconButton(MaterialSymbols.Rounded.Close, getString(R.string.clear), dp(48)) {
            editor.text.clear()
            editor.requestFocus()
        }, FrameLayout.LayoutParams(dp(48), -1, Gravity.END))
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
        editor?.clearFocus()
        editor?.windowToken?.let { token ->
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(token, 0)
        }
        showAddressLabel()
        browserWebView?.loadUrl(destination)
    }

    private fun clearAddressFocusAndHideIme() {
        val editor = addressEditor ?: return
        editor.clearFocus()
        editor.windowToken?.let { token ->
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(token, 0)
        }
        showAddressLabel()
    }

    private fun syncAddress(url: String) {
        if (!isDisplayableAddress(url)) return
        currentUrl = url
        if (addressEditor == null) addressLabel?.text = cleanAddress(url)
        updateBookmarkButton()
    }

    private fun toggleCurrentBookmark() {
        if (!isHttpAddress(currentUrl)) return
        val existing = browserData.state.value.bookmarks.firstOrNull { it.url == currentUrl }
        if (existing == null) {
            browserData.addBookmark(browserWebView?.title.orEmpty(), currentUrl)
            Toast.makeText(this, R.string.npmorphe_browser_bookmark_added, Toast.LENGTH_SHORT).show()
        } else {
            browserData.deleteBookmark(existing.id)
            Toast.makeText(this, R.string.delete, Toast.LENGTH_SHORT).show()
        }
        updateBookmarkButton()
    }

    private fun updateBookmarkButton() {
        val isBookmarked = browserData.state.value.bookmarks.any { it.url == currentUrl }
        bookmarkButton?.apply {
            text = if (isBookmarked) "★" else "☆"
            setTextColor(if (isBookmarked) browserAccentColor else browserMutedTextColor)
            contentDescription = getString(R.string.npmorphe_browser_bookmarks_title)
        }
    }

    private fun saveCurrentPage() {
        val webView = browserWebView ?: return
        val output = File(cacheDir, "npmorphe_page_${System.currentTimeMillis()}.mht")
        webView.saveWebArchive(output.absolutePath, false) { savedPath ->
            if (savedPath.isNullOrBlank()) return@saveWebArchive
            runOnUiThread {
                runCatching {
                    val uri = InstallerFileProvider.getUriForFile(this, File(savedPath))
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/x-mimearchive"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(share, null))
                    Toast.makeText(this, R.string.npmorphe_browser_page_saved, Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    Toast.makeText(this, error.message ?: getString(R.string.npmorphe_browser_page_saved), Toast.LENGTH_LONG).show()
                }
            }
        }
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
        tabCounter?.text = browserTabs.size.coerceAtLeast(1).toString()
        loadingUiState.value = pageLoading
        toolbarDownloadStatus?.apply {
            text = activeDownloadIds.size.toString()
            contentDescription = if (activeDownloadIds.isEmpty()) getString(R.string.npmorphe_downloads_title)
                else getString(R.string.npmorphe_browser_downloads_active, activeDownloadIds.size)
            visibility = if (activeDownloadIds.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun beginDirectDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        referer: String
    ) {
        downloadTriggeredUrls += url
        if (downloadTriggeredUrls.size > 64) downloadTriggeredUrls.remove(downloadTriggeredUrls.first())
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
        Toast.makeText(this, R.string.npmorphe_browser_download_preparing, Toast.LENGTH_SHORT).show()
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

    private fun isDisplayableAddress(url: String): Boolean {
        if (!isHttpAddress(url)) return false
        val fragment = runCatching { Uri.parse(url).fragment.orEmpty() }.getOrDefault("")
        return !fragment.matches(Regex("[A-Fa-f0-9]{20,}"))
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
        const val SESSION_PREFERENCES = "npmorphe_browser_session"
        const val CLEAR_TABS_ON_RESUME = "clear_tabs_on_resume"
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
