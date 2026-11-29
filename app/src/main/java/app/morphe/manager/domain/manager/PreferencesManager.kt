/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 *
 * Original hard forked code:
 * https://github.com/Jman-Github/Universal-ReVanced-Manager/blob/597b3173a004f5a9aae54326046dd7fd4c5b7777/app/src/main/java/app/revanced/manager/domain/manager/PreferencesManager.kt
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.manager.domain.manager

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import app.morphe.manager.BuildConfig
import app.morphe.manager.domain.batch.BatchInstallPolicy
import app.morphe.manager.domain.manager.base.BasePreferencesManager
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.ui.screen.settings.system.ApkSortMode
import app.morphe.manager.ui.screen.shared.BackgroundType
import app.morphe.manager.ui.theme.SeasonalEvent
import app.morphe.manager.ui.theme.Theme
import app.morphe.manager.ui.theme.ThemeStyle
import app.morphe.manager.ui.theme.UI_SCALE_DEFAULT
import app.morphe.manager.ui.theme.coerceToUiScale
import app.morphe.manager.ui.viewmodel.BundleSnapshot
import app.morphe.manager.ui.viewmodel.RandomInterval
import app.morphe.manager.util.ApkDownloadHelperContract
import app.morphe.manager.util.AppCardColorMode
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.worker.ScheduleInterval
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable

/**
 * Parts of the manager settings a backup can carry or leave out. Each setting belongs to exactly
 * one, as [PreferencesManager.SettingsSnapshot.restrictedTo] spells out.
 */
enum class SettingsSection {
    APPEARANCE,
    HOME,
    PATCHING,
    UPDATES,
    SOURCES,

    /** Chosen patches and their options, carried next to the snapshot rather than in it. */
    PATCH_SELECTIONS
}

const val APK_BROWSER_APP_DEFAULT_URL_SEPARATOR = '\u001f'

class PreferencesManager(
    private val context: Context
) : BasePreferencesManager(context, "settings") {

    // Appearance tab
    val backgroundType = enumPreference("background_type", BackgroundType.CIRCLES)
    val enableBackgroundParallax = booleanPreference("enable_background_parallax", true)
    val randomBackgroundInterval = enumPreference("random_background_interval", RandomInterval.ON_LAUNCH)

    /** The background the last launch drew for RANDOM, which the next launch steers clear of. */
    val lastRandomBackground = stringPreference("last_random_background", "")

    /** Whether the hidden Matrix background has been found and taken. */
    val matrixBackgroundUnlocked = booleanPreference("matrix_background_unlocked", false)

    /** Whether a running [SeasonalEvent] dresses up the background and the home greetings. */
    val seasonalThemes = booleanPreference("seasonal_themes", true)

    val pureBlackTheme = booleanPreference("pure_black_theme", false)

    /** Whether apps and sources wear their own colors, or the theme's accent in their place. */
    val colorAccents = booleanPreference("color_accents", true)

    /** Whether cards, panels and buttons draw the hairline edge around them. */
    val outlines = booleanPreference("outlines", true)

    /** Whether headers, bars and panels blur what scrolls under them, or stand solid over it. */
    val blur = booleanPreference("blur", true)
    val showGreetingPhrases = booleanPreference("show_greeting_phrases", true)

    /** The per-app badges carry the same news, so the banner is worth turning off. */
    val showRepatchNotice = booleanPreference("show_repatch_notice", true)

    /** Whether the apps list ends on a card leading to the community patches for more apps. */
    val showMoreAppsCard = booleanPreference("show_more_apps_card", true)
    val customAccentColor = stringPreference("custom_accent_color", "")
    val customThemeColor = stringPreference("custom_theme_color", "")
    val appCardColorMode = enumPreference("app_card_color_mode", AppCardColorMode.DEFAULT)
    val customAppCardColors = stringPreference("custom_app_card_colors", "")
    val theme = enumPreference("theme", Theme.SYSTEM)
    val themeStyle = enumPreference("theme_style", ThemeStyle.MORPHE)

    /** Display scale of the whole interface, applied on top of the system screen zoom. */
    val uiScale = floatPreference("ui_scale", UI_SCALE_DEFAULT)

    /** Guards the one-shot migration that folds the retired `dynamic_color` toggle into [themeStyle]. */
    private val themeStyleMigrated = booleanPreference("theme_style_migrated_v1", false)

    // Advanced tab
    val useManagerPrereleases = booleanPreference("manager_prereleases", false)

    /** UIDs of bundles that have prereleases (dev branch) enabled. Stored as strings. */
    val bundlePrereleasesEnabled = stringSetPreference("bundle_prereleases_enabled", emptySet())

    /** UIDs of bundles for which experimental app versions are preferred as the recommended target. */
    val bundleExperimentalVersionsEnabled = stringSetPreference("bundle_experimental_versions_enabled", emptySet())

    /** UIDs of remote bundles excluded from automatic release checks and downloads. */
    val bundleAutoUpdatesDisabled = stringSetPreference("bundle_auto_updates_disabled", emptySet())

    /** Remote bundle sources whose local patch bundle is removed and whose auto-load is paused. */
    val bundleLoadingPaused = stringSetPreference("bundle_loading_paused", emptySet())

    /** UIDs and source endpoints a release tag pin should return to when automatic updates resume. */
    val bundleVersionPins = stringSetPreference("bundle_version_pins", emptySet())

    /** Global and per-app controls for the durable patch/install history. */
    val patchHistoryEnabled = booleanPreference("patch_history_enabled", true)
    val patchHistoryDisabledApps = stringSetPreference("patch_history_disabled_apps", emptySet())

    /** Keep one rollback APK set before overwriting an installed app. */
    val rollbackBackupsEnabled = booleanPreference("rollback_backups_enabled", true)
    val rollbackBackupDisabledApps = stringSetPreference("rollback_backup_disabled_apps", emptySet())
    /** Ask whether to clear a rollback set after the user opens the newly installed app. */
    val rollbackAutoCleanupEnabled = booleanPreference("rollback_auto_cleanup_enabled", true)
    val rollbackAutoCleanupDisabledApps = stringSetPreference("rollback_auto_cleanup_disabled_apps", emptySet())
    /** Backup cleanup prompts already raised after a confirmed update. */
    val rollbackCleanupPendingPackages = stringSetPreference("rollback_cleanup_pending_packages", emptySet())
    /** Prompts dismissed once; these remain as actionable banners instead of returning as dialogs. */
    val rollbackCleanupBannerPackages = stringSetPreference("rollback_cleanup_banner_packages", emptySet())

    /** Packages whose experimental version warning was confirmed, which is asked once per app. */
    val experimentalVersionsConfirmed = stringSetPreference("experimental_versions_confirmed", emptySet())

    /**  Whether to send Android system notifications when updates are available in the background. */
    val backgroundUpdateNotifications = booleanPreference("background_update_notifications", false)

    /**  How often the background update check should run. */
    val updateCheckInterval = enumPreference("update_check_interval", ScheduleInterval.DAILY)

    /** Whether other apps may start a batch patch run through an intent. */
    val externalBatchPatchEnabled = booleanPreference("external_batch_patch_enabled", false)

    /** Packages allowed to start a batch patch run without a confirmation dialog. */
    val externalBatchPatchAllowlist = stringSetPreference("external_batch_patch_allowlist", emptySet())

    /** Tracks whether the POST_NOTIFICATIONS runtime permission dialog has already been shown at least once on first launch (Android 13+). */
    val notificationPermissionRequested = booleanPreference("notification_permission_requested", false)

    /** Tracks whether the battery optimization exclusion dialog has been shown at least once. */
    val batteryOptimizationRequested = booleanPreference("battery_optimization_requested", false)

    /** Set once the user has agreed to the third-party notice, after which the community website opens at once. */
    val communityNoticeAcknowledged = booleanPreference("community_notice_acknowledged", false)

    val useExpertMode = booleanPreference("use_expert_mode", false)

    val stripUnusedNativeLibs = booleanPreference("strip_unused_native_libs", false)

    // System tab
    val installerPrimary = stringPreference("installer_primary", InstallerPreferenceTokens.INTERNAL)
    val rootPatchMode = enumPreference("root_patch_mode", RootPatchMode.ASK)
    val afterPatching = enumPreference("after_patching", AfterPatching.MANUAL)
    /** Guards the one-shot migration of the install settings into [rootPatchMode] and [afterPatching]. */
    private val installModesMigrated = booleanPreference("install_modes_migrated_v1", false)
    val noMountOnly = booleanPreference("nomount_only", false)
    /** Lets an expert run on a rooted device pick patches regardless of what its install target requires or rules out. */
    val ignoreInstallTargetRules = booleanPreference("ignore_install_target_rules", false)
    val installerCustomComponents = stringSetPreference("installer_custom_components", emptySet())
    val installerHiddenComponents = stringSetPreference("installer_hidden_components", emptySet())

    val autoUninstallWithShizuku = booleanPreference("auto_uninstall_with_shizuku", false)

    /**
     * Whether patching runs in the embedded JVM where the device has one. A key of its own, as
     * the process runtime it replaced was turned off for reasons that do not apply to it.
     */
    val useJvmRuntime = booleanPreference("patcher_jvm", true)

    /**
     * Whether changelogs and patch descriptions show in the app language. Needs the translation
     * model on this device, so never exported.
     */
    val translateContent = booleanPreference("translate_content", false)

    val keystoreAlias = stringPreference("keystore_alias", KeystoreManager.DEFAULT)
    val keystorePass = stringPreference("keystore_pass", KeystoreManager.DEFAULT)
    val keystorePassword = stringPreference("keystore_password", "")

    // Automatic backups, tied to this device and the folder it was granted, so never exported

    /** Folder automatic backups go to, a granted tree or a path. Empty while they are off. */
    val autoBackupFolder = stringPreference("auto_backup_folder", "")

    /** Shortest time between two automatic backups. */
    val autoBackupInterval = enumPreference("auto_backup_interval", ScheduleInterval.DAILY)

    /** Whether automatic backups keep a copy of the signing key beside the settings. */
    val autoBackupSigningKey = booleanPreference("auto_backup_signing_key", false)

    /** When the last automatic backup was written, 0 before the first. */
    val lastAutoBackupAt = longPreference("last_auto_backup_at", 0L)

    /** What the last automatic backup held, so an unchanged one is not written again. */
    val lastAutoBackupDigest = stringPreference("last_auto_backup_digest", "")

    /** Whether the last automatic backup failed, most often because its folder is gone. */
    val autoBackupFailed = booleanPreference("auto_backup_failed", false)

    // Other hidden settings
    val gitHubPat = stringPreference("github_pat", "")
    val includeGitHubPatInExports = booleanPreference("include_github_pat_in_exports", false)

    val autoUpdates = enumPreference("auto_updates", AutoUpdates.DOWNLOAD)

    /** Home alerts swiped aside behind the bell, kept across launches, see HomeAlerts. Never exported. */
    val snoozedAlerts = stringSetPreference("snoozed_alerts", emptySet())
    val firstLaunch = booleanPreference("first_launch", true)

    val installationTime = longPreference("manager_installation_time", 0L)
    val disablePatchVersionCompatCheck = booleanPreference("disable_patch_version_compatibility_check", false)

    val useCustomFilePicker = booleanPreference("use_custom_file_picker", false)

    /** Packages whose unverified web links the user chose not to be warned about. Tied to the installs, so never exported. */
    val ignoredAppLinksPackages = stringSetPreference("ignored_app_links_packages", emptySet())

    /** Packages of the third-party APK download helpers the user trusts to be offered. */
    val trustedApkDownloadHelpers = stringSetPreference("trusted_apk_download_helpers", emptySet())

    /** Whether asking for an APK starts the helper flow at once, over the download instructions. */
    val openApkDownloadHelperDirectly = booleanPreference("open_apk_download_helper_directly", false)

    /** Where APK search pages open; ASK leaves the choice with the user each time. */
    val apkBrowserPreference = enumPreference("apk_browser_preference", ApkBrowserPreference.ASK)

    /** User-selected default site opened by the in-app APK browser; blank uses APKMirror. */
    val apkBrowserDefaultUrl = stringPreference("apk_browser_default_url", "")

    /** Per-app browser start pages, stored as package-name/unit-separator/URL records. */
    val apkBrowserAppDefaultUrls = stringSetPreference("apk_browser_app_default_urls", emptySet())

    /** Policy applied to private downloaded base APKs after patching or installation. */
    val downloadAutoDeleteMode = enumPreference("download_auto_delete_mode", DownloadAutoDeleteMode.KEEP_MANUALLY)

    val browserToolbarPosition = stringPreference("browser_toolbar_position", "BOTTOM")
    val browserShowUrlBar = booleanPreference("browser_show_url_bar", true)
    val browserShowTabStrip = booleanPreference("browser_show_tab_strip", true)
    val browserShowNavigationBar = booleanPreference("browser_show_navigation_bar", true)
    val browserAutoHideToolbar = booleanPreference("browser_auto_hide_toolbar", false)
    val browserPullToRefresh = booleanPreference("browser_pull_to_refresh", true)
    val browserDesktopModeDefault = booleanPreference("browser_desktop_mode_default", false)
    val browserUserAgentMode = stringPreference("browser_user_agent_mode", "MOBILE")
    val browserCustomUserAgent = stringPreference("browser_custom_user_agent", "")
    val browserStartupPage = stringPreference("browser_startup_page", "DEFAULT_APK")
    val browserCustomHomepage = stringPreference("browser_custom_homepage", "")
    val browserQuickActions = stringSetPreference(
        "browser_quick_actions",
        setOf("FORWARD", "BOOKMARK", "DOWNLOADS", "REFRESH", "SHARE")
    )
    val browserQuickActionOrder = stringPreference("browser_quick_action_order", "FORWARD,BOOKMARK,DOWNLOADS,REFRESH,SHARE")

    /** Whether a batch queue asks the trusted helper for APKs that are missing or behind on its own. */
    val autoDownloadApkHelpersInBatch = booleanPreference("auto_download_apk_helpers_in_batch", false)

    val lastFilePickerPath = stringPreference("last_file_picker_path", "")
    val filePickerSortMode = stringPreference("file_picker_sort_mode", "DATE_DESC")
    val filePickerShowHiddenFiles = booleanPreference("file_picker_show_hidden_files", false)

    /** Order of the saved APK lists in storage management, shared by both of them. */
    val apkManagementSortMode = enumPreference("apk_management_sort_mode", ApkSortMode.NAME)

    /** Persist the pre-patch APK so it can be reused for repatching without asking the user to reselect it. */
    val saveOriginalApks = booleanPreference("save_original_apks", true)

    /** Persist the post-patch APK so it can be exported or reinstalled after the patcher screen is closed. */
    val savePatchedApks = booleanPreference("save_patched_apks", true)

    /** Play a distinct notification sound when patching finishes. Off until asked for, as a sound can startle. */
    val patcherCompletionSound = booleanPreference("patcher_completion_sound", false)

    /** URI of a user-picked success tone. Empty falls back to the bundled `R.raw.success`. */
    val patcherSuccessSoundUri = stringPreference("patcher_success_sound_uri", "")

    /** URI of a user-picked failure tone. Empty falls back to the bundled `R.raw.error`. */
    val patcherErrorSoundUri = stringPreference("patcher_error_sound_uri", "")

    /** Patch source list ordering mode */
    val sourceBundleSortMode = stringPreference("source_bundle_sort_mode", SourceBundleSortMode.MANUAL.name)

    /** Last selected Sources filter. Stored by enum name so it survives process recreation. */
    val sourceFilterMode = stringPreference("source_filter_mode", "ALL")

    /** User-defined source groups serialized as a small JSON document. */
    val customSourceGroups = stringPreference("custom_source_groups", "[]")
    val sourceGroupFilter = stringPreference("source_group_filter", "ALL")

    /** On-disk cache of the remote source blocklist (JSON), so offline launches still enforce it. */
    val blocklistCache = stringPreference("blocklist_cache", "")

    /** Batch queue prepared but not started yet (JSON), empty when there is none. */
    val batchQueue = stringPreference("batch_queue", "")

    /** What the last batch queue did with its patched APKs, which the next queue starts from. */
    val batchInstallPolicy = enumPreference("batch_install_policy", BatchInstallPolicy.SAVE_ONLY)

    /** Tracks whether the user has explicitly toggled the custom file picker preference. */
    val customFilePickerUserConfigured = booleanPreference("custom_file_picker_user_configured", false)

    // Mini-game high scores
    val miniGame2048HighScore   = intPreference("mini_game_2048_high_score", 0)
    val miniGameFlappyHighScore = intPreference("mini_game_flappy_high_score", 0)
    val miniGameSnakeHighScore  = intPreference("mini_game_snake_high_score", 0)
    val miniGameDinoHighScore   = intPreference("mini_game_dino_high_score", 0)
    val miniGameBlocksHighScore = intPreference("mini_game_blocks_high_score", 0)
    val miniGameBricksHighScore = intPreference("mini_game_bricks_high_score", 0)
    val miniGameMinerHighScore  = intPreference("mini_game_miner_high_score", 0)
    val miniGamePairsHighScore  = intPreference("mini_game_pairs_high_score", 0)

    /**  Hidden preference to track if prerelease was auto-enabled. */
    private val prereleaseAutoEnabled = booleanPreference("prerelease_auto_enabled", false)

    init {
        runBlocking {
            val freshInstall = installationTime.get() == 0L
            if (freshInstall) {
                val now = System.currentTimeMillis()
                installationTime.update(now)
                Log.d(LOG_TAG, "Installation time set to $now")
            }

            // Existing installs stored their Material You preference in `dynamic_color`;
            // fold it into [themeStyle] once so the new selector reflects the user's choice
            if (!themeStyleMigrated.get()) {
                val raw = dataStore.data.first()
                val legacyDynamicColor = raw[booleanPreferencesKey("dynamic_color")] ?: true
                if (legacyDynamicColor && themeStyle.get() == ThemeStyle.MORPHE) {
                    themeStyle.update(ThemeStyle.MATERIAL_YOU)
                }
                themeStyleMigrated.update(true)
            }

            if (!installModesMigrated.get()) {
                if (!freshInstall) migrateInstallModes()
                installModesMigrated.update(true)
            }

            // Helpers used to share a single switch; whoever had it on keeps every helper it let in
            val legacyHelperKey = booleanPreferencesKey("use_apk_download_helper")
            dataStore.data.first()[legacyHelperKey]?.let { legacyEnabled ->
                if (legacyEnabled) trustedApkDownloadHelpers.update(installedApkDownloadHelpers())
                dataStore.edit { it.remove(legacyHelperKey) }
            }

            // Mobile data updates used to be a switch, and whoever turned it off still downloads on Wi-Fi only
            val legacyMeteredKey = booleanPreferencesKey("allow_metered_updates")
            dataStore.data.first()[legacyMeteredKey]?.let { allowed ->
                autoUpdates.update(autoUpdatesFromMeteredSwitch(allowed))
                dataStore.edit { it.remove(legacyMeteredKey) }
            }

            // Auto-enable prereleases for dev versions
            if (isDevVersion() && !prereleaseAutoEnabled.get()) {
                Log.d(LOG_TAG, "Dev version detected (${BuildConfig.VERSION_NAME}), auto-enabling prereleases")
                edit {
                    useManagerPrereleases.value = true
                    bundlePrereleasesEnabled += DEFAULT_SOURCE_UID.toString()
                    prereleaseAutoEnabled.value = true
                }
            }
        }
    }

    /**
     * Folds the installer prompt and auto-install switches, and root mount stored as the installer,
     * into [rootPatchMode] and [afterPatching], keeping what each install did before.
     */
    private suspend fun migrateInstallModes() {
        val promptKey = booleanPreferencesKey("prompt_installer_on_install")
        val autoInstallKey = booleanPreferencesKey("auto_install_with_shizuku")
        val raw = dataStore.data.first()
        val prompt = raw[promptKey] ?: false
        val legacyInstaller = legacyRootMountInstaller(installerPrimary.get())
        edit {
            legacyInstaller?.let { installerPrimary.value = it }
            rootPatchMode.value = when {
                prompt -> RootPatchMode.ASK
                legacyInstaller != null -> RootPatchMode.MOUNT
                else -> RootPatchMode.STANDARD
            }
            afterPatching.value = when {
                raw[autoInstallKey] == true -> AfterPatching.INSTALL
                prompt -> AfterPatching.ASK_INSTALLER
                else -> AfterPatching.MANUAL
            }
        }
        dataStore.edit {
            it.remove(promptKey)
            it.remove(autoInstallKey)
        }
    }

    @Serializable
    data class SettingsSnapshot(
        val dynamicColor: Boolean? = null,
        val pureBlackTheme: Boolean? = null,
        val colorAccents: Boolean? = null,
        val outlines: Boolean? = null,
        val blur: Boolean? = null,
        val customAccentColor: String? = null,
        val customThemeColor: String? = null,
        val appCardColorMode: AppCardColorMode? = null,
        val customAppCardColors: String? = null,
        val stripUnusedNativeLibs: Boolean? = null,
        val theme: Theme? = null,
        val themeStyle: ThemeStyle? = null,
        val uiScale: Float? = null,
        val appLanguage: String? = null,
        val gitHubPat: String? = null,
        val includeGitHubPatInExports: Boolean? = null,
        val useJvmRuntime: Boolean? = null,
        val autoUpdates: AutoUpdates? = null,
        // Read from exports older than [autoUpdates], never written
        val allowMeteredUpdates: Boolean? = null,
        val installerPrimary: String? = null,
        val rootPatchMode: RootPatchMode? = null,
        val afterPatching: AfterPatching? = null,
        val noMountOnly: Boolean? = null,
        val installerCustomComponents: Set<String>? = null,
        val installerHiddenComponents: Set<String>? = null,
        val keystoreAlias: String? = null,
        val keystorePass: String? = null,
        val keystorePassword: String? = null,
        val firstLaunch: Boolean? = null,
        val useManagerPrereleases: Boolean? = null,
        val officialBundlePrerelease: Boolean? = null,
        val officialBundleExperimentalVersions: Boolean? = null,
        val bundlePrereleasesEnabled: Set<String>? = null,
        val bundleExperimentalVersionsEnabled: Set<String>? = null,
        val disablePatchVersionCompatCheck: Boolean? = null,
        val showGreetingPhrases: Boolean? = null,
        val showRepatchNotice: Boolean? = null,
        val backgroundType: BackgroundType? = null,
        val randomBackgroundInterval: RandomInterval? = null,
        val matrixBackgroundUnlocked: Boolean? = null,
        val seasonalThemes: Boolean? = null,
        val useExpertMode: Boolean? = null,
        val updateCheckInterval: ScheduleInterval? = null,
        val externalBatchPatchEnabled: Boolean? = null,
        val externalBatchPatchAllowlist: Set<String>? = null,
        val customBundles: List<BundleSnapshot>? = null,
        val filePickerSortMode: String? = null,
        val filePickerShowHiddenFiles: Boolean? = null,
        val useCustomFilePicker: Boolean? = null,
        val customFilePickerUserConfigured: Boolean? = null,
        /** Legacy all-or-nothing helper switch, read only from older exports. */
        val useApkDownloadHelper: Boolean? = null,
        val trustedApkDownloadHelpers: Set<String>? = null,
        val openApkDownloadHelperDirectly: Boolean? = null,
        val autoDownloadApkHelpersInBatch: Boolean? = null,
        val sourceBundleSortMode: String? = null,
        val sourceFilterMode: String? = null,
        val customSourceGroups: String? = null,
        val sourceGroupFilter: String? = null,
        val saveOriginalApks: Boolean? = null,
        val savePatchedApks: Boolean? = null,
        val apkBrowserPreference: ApkBrowserPreference? = null,
        val apkBrowserDefaultUrl: String? = null,
        val apkBrowserAppDefaultUrls: Set<String>? = null,
        val downloadAutoDeleteMode: DownloadAutoDeleteMode? = null,
        val browserToolbarPosition: String? = null,
        val browserAutoHideToolbar: Boolean? = null,
        val browserPullToRefresh: Boolean? = null,
        val browserDesktopModeDefault: Boolean? = null,
        val browserUserAgentMode: String? = null,
        val browserCustomUserAgent: String? = null,
        val browserStartupPage: String? = null,
        val browserCustomHomepage: String? = null,
        val browserQuickActions: Set<String>? = null,
        val patcherCompletionSound: Boolean? = null,
        val patcherSuccessSoundUri: String? = null,
        val patcherErrorSoundUri: String? = null,
        val homeAppButtons: HomeAppButtonSnapshot? = null,
        val browserShowUrlBar: Boolean? = null,
        val browserShowTabStrip: Boolean? = null,
        val browserShowNavigationBar: Boolean? = null,
        val browserQuickActionOrder: String? = null
    ) {
        /**
         * This snapshot with only the settings of [sections] left in it. Import skips whatever is
         * null, so the same cut serves an export that leaves a section out and an import that
         * declines one the file carries.
         */
        fun restrictedTo(sections: Set<SettingsSection>): SettingsSnapshot {
            val appearance = SettingsSection.APPEARANCE in sections
            val home = SettingsSection.HOME in sections
            val patching = SettingsSection.PATCHING in sections
            val updates = SettingsSection.UPDATES in sections
            val sources = SettingsSection.SOURCES in sections
            return SettingsSnapshot(
                dynamicColor = dynamicColor.takeIf { appearance },
                pureBlackTheme = pureBlackTheme.takeIf { appearance },
                colorAccents = colorAccents.takeIf { appearance },
                outlines = outlines.takeIf { appearance },
                blur = blur.takeIf { appearance },
                customAccentColor = customAccentColor.takeIf { appearance },
                customThemeColor = customThemeColor.takeIf { appearance },
                appCardColorMode = appCardColorMode.takeIf { appearance },
                customAppCardColors = customAppCardColors.takeIf { appearance },
                stripUnusedNativeLibs = stripUnusedNativeLibs.takeIf { patching },
                theme = theme.takeIf { appearance },
                themeStyle = themeStyle.takeIf { appearance },
                uiScale = uiScale.takeIf { appearance },
                appLanguage = appLanguage.takeIf { appearance },
                gitHubPat = gitHubPat.takeIf { sources },
                includeGitHubPatInExports = includeGitHubPatInExports.takeIf { sources },
                useJvmRuntime = useJvmRuntime.takeIf { patching },
                autoUpdates = autoUpdates.takeIf { updates },
                installerPrimary = installerPrimary.takeIf { patching },
                rootPatchMode = rootPatchMode.takeIf { patching },
                afterPatching = afterPatching.takeIf { patching },
                noMountOnly = noMountOnly.takeIf { patching },
                installerCustomComponents = installerCustomComponents.takeIf { patching },
                installerHiddenComponents = installerHiddenComponents.takeIf { patching },
                keystoreAlias = keystoreAlias.takeIf { patching },
                keystorePass = keystorePass.takeIf { patching },
                keystorePassword = keystorePassword.takeIf { patching },
                firstLaunch = firstLaunch.takeIf { home },
                useManagerPrereleases = useManagerPrereleases.takeIf { updates },
                officialBundlePrerelease = officialBundlePrerelease.takeIf { sources },
                officialBundleExperimentalVersions = officialBundleExperimentalVersions.takeIf { sources },
                bundlePrereleasesEnabled = bundlePrereleasesEnabled.takeIf { sources },
                bundleExperimentalVersionsEnabled = bundleExperimentalVersionsEnabled.takeIf { sources },
                disablePatchVersionCompatCheck = disablePatchVersionCompatCheck.takeIf { patching },
                showGreetingPhrases = showGreetingPhrases.takeIf { home },
                showRepatchNotice = showRepatchNotice.takeIf { home },
                backgroundType = backgroundType.takeIf { appearance },
                randomBackgroundInterval = randomBackgroundInterval.takeIf { appearance },
                matrixBackgroundUnlocked = matrixBackgroundUnlocked.takeIf { appearance },
                seasonalThemes = seasonalThemes.takeIf { appearance },
                useExpertMode = useExpertMode.takeIf { patching },
                updateCheckInterval = updateCheckInterval.takeIf { updates },
                externalBatchPatchEnabled = externalBatchPatchEnabled.takeIf { patching },
                externalBatchPatchAllowlist = externalBatchPatchAllowlist.takeIf { patching },
                customBundles = customBundles.takeIf { sources },
                filePickerSortMode = filePickerSortMode.takeIf { patching },
                filePickerShowHiddenFiles = filePickerShowHiddenFiles.takeIf { patching },
                useCustomFilePicker = useCustomFilePicker.takeIf { patching },
                customFilePickerUserConfigured = customFilePickerUserConfigured.takeIf { patching },
                useApkDownloadHelper = useApkDownloadHelper.takeIf { patching },
                trustedApkDownloadHelpers = trustedApkDownloadHelpers.takeIf { patching },
                openApkDownloadHelperDirectly = openApkDownloadHelperDirectly.takeIf { patching },
                autoDownloadApkHelpersInBatch = autoDownloadApkHelpersInBatch.takeIf { patching },
                sourceBundleSortMode = sourceBundleSortMode.takeIf { sources },
                sourceFilterMode = sourceFilterMode.takeIf { sources },
                customSourceGroups = customSourceGroups.takeIf { sources },
                sourceGroupFilter = sourceGroupFilter.takeIf { sources },
                saveOriginalApks = saveOriginalApks.takeIf { patching },
                savePatchedApks = savePatchedApks.takeIf { patching },
                apkBrowserPreference = apkBrowserPreference.takeIf { patching },
                apkBrowserDefaultUrl = apkBrowserDefaultUrl.takeIf { patching },
                apkBrowserAppDefaultUrls = apkBrowserAppDefaultUrls.takeIf { patching },
                downloadAutoDeleteMode = downloadAutoDeleteMode.takeIf { patching },
                browserToolbarPosition = browserToolbarPosition.takeIf { patching },
                browserShowUrlBar = browserShowUrlBar.takeIf { patching },
                browserShowTabStrip = browserShowTabStrip.takeIf { patching },
                browserShowNavigationBar = browserShowNavigationBar.takeIf { patching },
                browserAutoHideToolbar = browserAutoHideToolbar.takeIf { patching },
                browserPullToRefresh = browserPullToRefresh.takeIf { patching },
                browserDesktopModeDefault = browserDesktopModeDefault.takeIf { patching },
                browserUserAgentMode = browserUserAgentMode.takeIf { patching },
                browserCustomUserAgent = browserCustomUserAgent.takeIf { patching },
                browserStartupPage = browserStartupPage.takeIf { patching },
                browserCustomHomepage = browserCustomHomepage.takeIf { patching },
                browserQuickActions = browserQuickActions.takeIf { patching },
                browserQuickActionOrder = browserQuickActionOrder.takeIf { patching },
                patcherCompletionSound = patcherCompletionSound.takeIf { patching },
                patcherSuccessSoundUri = patcherSuccessSoundUri.takeIf { patching },
                patcherErrorSoundUri = patcherErrorSoundUri.takeIf { patching },
                homeAppButtons = homeAppButtons.takeIf { home }
            )
        }
    }

    suspend fun exportSettings() = SettingsSnapshot(
        dynamicColor = themeStyle.get() == ThemeStyle.MATERIAL_YOU,
        pureBlackTheme = pureBlackTheme.get(),
        colorAccents = colorAccents.get(),
        outlines = outlines.get(),
        blur = blur.get(),
        customAccentColor = customAccentColor.get(),
        customThemeColor = customThemeColor.get(),
        appCardColorMode = appCardColorMode.get(),
        customAppCardColors = customAppCardColors.get(),
        stripUnusedNativeLibs = stripUnusedNativeLibs.get(),
        theme = theme.get(),
        themeStyle = themeStyle.get(),
        uiScale = uiScale.get(),
        gitHubPat = gitHubPat.get().takeIf { includeGitHubPatInExports.get() },
        includeGitHubPatInExports = includeGitHubPatInExports.get(),
        useJvmRuntime = useJvmRuntime.get(),
        autoUpdates = autoUpdates.get(),
        installerPrimary = installerPrimary.get(),
        rootPatchMode = rootPatchMode.get(),
        afterPatching = afterPatching.get(),
        noMountOnly = noMountOnly.get(),
        installerCustomComponents = installerCustomComponents.get(),
        installerHiddenComponents = installerHiddenComponents.get(),
        firstLaunch = firstLaunch.get(),
        useManagerPrereleases = useManagerPrereleases.get(),
        // Custom sources carry prerelease/experimental toggles in customBundles, and the official
        // source (UID 0) gets readable booleans below - so raw UID sets are no longer exported
        officialBundlePrerelease = bundlePrereleasesEnabled.get().contains(DEFAULT_SOURCE_UID.toString()),
        officialBundleExperimentalVersions =
            bundleExperimentalVersionsEnabled.get().contains(DEFAULT_SOURCE_UID.toString()),
        disablePatchVersionCompatCheck = disablePatchVersionCompatCheck.get(),
        showGreetingPhrases = showGreetingPhrases.get(),
        showRepatchNotice = showRepatchNotice.get(),
        backgroundType = backgroundType.get(),
        randomBackgroundInterval = randomBackgroundInterval.get(),
        matrixBackgroundUnlocked = matrixBackgroundUnlocked.get(),
        seasonalThemes = seasonalThemes.get(),
        useExpertMode = useExpertMode.get(),
        updateCheckInterval = updateCheckInterval.get(),
        externalBatchPatchEnabled = externalBatchPatchEnabled.get(),
        externalBatchPatchAllowlist = externalBatchPatchAllowlist.get(),
        filePickerSortMode = filePickerSortMode.get(),
        filePickerShowHiddenFiles = filePickerShowHiddenFiles.get(),
        useCustomFilePicker = useCustomFilePicker.get(),
        customFilePickerUserConfigured = customFilePickerUserConfigured.get(),
        trustedApkDownloadHelpers = trustedApkDownloadHelpers.get(),
        openApkDownloadHelperDirectly = openApkDownloadHelperDirectly.get(),
        autoDownloadApkHelpersInBatch = autoDownloadApkHelpersInBatch.get(),
        sourceBundleSortMode = sourceBundleSortMode.get(),
        sourceFilterMode = sourceFilterMode.get(),
        customSourceGroups = customSourceGroups.get(),
        sourceGroupFilter = sourceGroupFilter.get(),
        saveOriginalApks = saveOriginalApks.get(),
        savePatchedApks = savePatchedApks.get(),
        apkBrowserPreference = apkBrowserPreference.get(),
        apkBrowserDefaultUrl = apkBrowserDefaultUrl.get(),
        apkBrowserAppDefaultUrls = apkBrowserAppDefaultUrls.get(),
        downloadAutoDeleteMode = downloadAutoDeleteMode.get(),
        browserToolbarPosition = browserToolbarPosition.get(),
        browserShowUrlBar = browserShowUrlBar.get(),
        browserShowTabStrip = browserShowTabStrip.get(),
        browserShowNavigationBar = browserShowNavigationBar.get(),
        browserAutoHideToolbar = browserAutoHideToolbar.get(),
        browserPullToRefresh = browserPullToRefresh.get(),
        browserDesktopModeDefault = browserDesktopModeDefault.get(),
        browserUserAgentMode = browserUserAgentMode.get(),
        browserCustomUserAgent = browserCustomUserAgent.get(),
        browserStartupPage = browserStartupPage.get(),
        browserCustomHomepage = browserCustomHomepage.get(),
        browserQuickActions = browserQuickActions.get(),
        browserQuickActionOrder = browserQuickActionOrder.get(),
        patcherCompletionSound = patcherCompletionSound.get(),
        patcherSuccessSoundUri = patcherSuccessSoundUri.get(),
        patcherErrorSoundUri = patcherErrorSoundUri.get()
    )

    suspend fun importSettings(snapshot: SettingsSnapshot) = edit {
        snapshot.pureBlackTheme?.let { pureBlackTheme.value = it }
        snapshot.colorAccents?.let { colorAccents.value = it }
        snapshot.outlines?.let { outlines.value = it }
        snapshot.blur?.let { blur.value = it }
        snapshot.customAccentColor?.let { customAccentColor.value = it }
        snapshot.customThemeColor?.let { customThemeColor.value = it }
        snapshot.appCardColorMode?.let { appCardColorMode.value = it }
        snapshot.customAppCardColors?.let { customAppCardColors.value = it }
        snapshot.stripUnusedNativeLibs?.let { stripUnusedNativeLibs.value = it }
        snapshot.theme?.let { theme.value = it }
        snapshot.themeStyle?.let { themeStyle.value = it }
            ?: run {
                // Pre-migration snapshots only carry `dynamicColor`; treat it as the missing style
                if (snapshot.dynamicColor == true) themeStyle.value = ThemeStyle.MATERIAL_YOU
            }
        // Snapped rather than taken as-is, so a scale from a build with a different range still fits
        snapshot.uiScale?.let { uiScale.value = it.coerceToUiScale() }
        snapshot.gitHubPat?.let { gitHubPat.value = it }
        snapshot.includeGitHubPatInExports?.let { includeGitHubPatInExports.value = it }
        snapshot.useJvmRuntime?.let { useJvmRuntime.value = it }
        (snapshot.autoUpdates ?: snapshot.allowMeteredUpdates?.let(::autoUpdatesFromMeteredSwitch))
            ?.let { autoUpdates.value = it }
        // Older exports store root mount as the installer
        val legacyInstaller = snapshot.installerPrimary
            ?.takeIf { snapshot.rootPatchMode == null }
            ?.let(::legacyRootMountInstaller)
        snapshot.installerPrimary?.let { installerPrimary.value = legacyInstaller ?: it }
        (snapshot.rootPatchMode ?: legacyInstaller?.let { RootPatchMode.MOUNT })?.let { rootPatchMode.value = it }
        snapshot.afterPatching?.let { afterPatching.value = it }
        snapshot.noMountOnly?.let { noMountOnly.value = it }
        snapshot.installerCustomComponents?.let { installerCustomComponents.value = it }
        snapshot.installerHiddenComponents?.let { installerHiddenComponents.value = it }
        snapshot.keystoreAlias?.let { keystoreAlias.value = it }
        snapshot.keystorePass?.let { keystorePass.value = it }
        snapshot.keystorePassword?.let { keystorePassword.value = it }
        snapshot.firstLaunch?.let { firstLaunch.value = it }
        snapshot.useManagerPrereleases?.let { useManagerPrereleases.value = it }
        // Exports carry the official source's toggles as readable booleans; older ones only have
        // the UID sets, where the official source is the one UID that is stable across devices
        val officialUid = DEFAULT_SOURCE_UID.toString()
        val officialPrerelease = snapshot.officialBundlePrerelease
            ?: snapshot.bundlePrereleasesEnabled?.contains(officialUid)
        val officialExperimental = snapshot.officialBundleExperimentalVersions
            ?: snapshot.bundleExperimentalVersionsEnabled?.contains(officialUid)
        officialPrerelease?.let { enabled ->
            val current = bundlePrereleasesEnabled.value.toMutableSet()
            if (enabled) current.add(officialUid) else current.remove(officialUid)
            bundlePrereleasesEnabled.value = current
        }
        officialExperimental?.let { enabled ->
            val current = bundleExperimentalVersionsEnabled.value.toMutableSet()
            if (enabled) current.add(officialUid) else current.remove(officialUid)
            bundleExperimentalVersionsEnabled.value = current
        }
        snapshot.disablePatchVersionCompatCheck?.let { disablePatchVersionCompatCheck.value = it }
        snapshot.showGreetingPhrases?.let { showGreetingPhrases.value = it }
        snapshot.showRepatchNotice?.let { showRepatchNotice.value = it }
        snapshot.backgroundType?.let { backgroundType.value = it }
        snapshot.randomBackgroundInterval?.let { randomBackgroundInterval.value = it }
        snapshot.matrixBackgroundUnlocked?.let { matrixBackgroundUnlocked.value = it }
        snapshot.seasonalThemes?.let { seasonalThemes.value = it }
        snapshot.useExpertMode?.let { useExpertMode.value = it }
        snapshot.updateCheckInterval?.let { updateCheckInterval.value = it }
        snapshot.externalBatchPatchEnabled?.let { externalBatchPatchEnabled.value = it }
        snapshot.externalBatchPatchAllowlist?.let { externalBatchPatchAllowlist.value = it }
        snapshot.filePickerSortMode?.let { filePickerSortMode.value = it }
        snapshot.filePickerShowHiddenFiles?.let { filePickerShowHiddenFiles.value = it }
        snapshot.useCustomFilePicker?.let { useCustomFilePicker.value = it }
        snapshot.customFilePickerUserConfigured?.let { customFilePickerUserConfigured.value = it }
        snapshot.trustedApkDownloadHelpers?.let { trustedApkDownloadHelpers.value = it }
            ?: run {
                if (snapshot.useApkDownloadHelper == true) {
                    trustedApkDownloadHelpers.value = installedApkDownloadHelpers()
                }
            }
        snapshot.openApkDownloadHelperDirectly?.let { openApkDownloadHelperDirectly.value = it }
        snapshot.autoDownloadApkHelpersInBatch?.let { autoDownloadApkHelpersInBatch.value = it }
        snapshot.sourceBundleSortMode?.let { sourceBundleSortMode.value = it }
        snapshot.sourceFilterMode?.let { sourceFilterMode.value = it }
        snapshot.customSourceGroups?.let { customSourceGroups.value = it }
        snapshot.sourceGroupFilter?.let { sourceGroupFilter.value = it }
        snapshot.saveOriginalApks?.let { saveOriginalApks.value = it }
        snapshot.savePatchedApks?.let { savePatchedApks.value = it }
        snapshot.apkBrowserPreference?.let { apkBrowserPreference.value = it }
        snapshot.apkBrowserDefaultUrl?.let { apkBrowserDefaultUrl.value = it }
        snapshot.apkBrowserAppDefaultUrls?.let { apkBrowserAppDefaultUrls.value = it }
        snapshot.downloadAutoDeleteMode?.let { downloadAutoDeleteMode.value = it }
        snapshot.browserToolbarPosition?.let { browserToolbarPosition.value = it }
        snapshot.browserShowUrlBar?.let { browserShowUrlBar.value = it }
        snapshot.browserShowTabStrip?.let { browserShowTabStrip.value = it }
        snapshot.browserShowNavigationBar?.let { browserShowNavigationBar.value = it }
        snapshot.browserAutoHideToolbar?.let { browserAutoHideToolbar.value = it }
        snapshot.browserPullToRefresh?.let { browserPullToRefresh.value = it }
        snapshot.browserDesktopModeDefault?.let { browserDesktopModeDefault.value = it }
        snapshot.browserUserAgentMode?.let { browserUserAgentMode.value = it }
        snapshot.browserCustomUserAgent?.let { browserCustomUserAgent.value = it }
        snapshot.browserStartupPage?.let { browserStartupPage.value = it }
        snapshot.browserCustomHomepage?.let { browserCustomHomepage.value = it }
        snapshot.browserQuickActions?.let { browserQuickActions.value = it }
        snapshot.browserQuickActionOrder?.let { browserQuickActionOrder.value = it }
        snapshot.patcherCompletionSound?.let { patcherCompletionSound.value = it }
        snapshot.patcherSuccessSoundUri?.let { patcherSuccessSoundUri.value = it }
        snapshot.patcherErrorSoundUri?.let { patcherErrorSoundUri.value = it }
    }

    private fun installedApkDownloadHelpers() =
        ApkDownloadHelperContract.findHelpers(context).mapTo(mutableSetOf()) { it.componentName.packageName }

    companion object {
        /** Check if current version is a development/prerelease version. */
        fun isDevVersion(): Boolean {
            return BuildConfig.VERSION_NAME.contains("-dev", ignoreCase = true)
        }
    }
}

/** What the mobile data updates switch, [allowed] or not, stands for among [AutoUpdates]. */
private fun autoUpdatesFromMeteredSwitch(allowed: Boolean) =
    if (allowed) AutoUpdates.DOWNLOAD else AutoUpdates.WIFI_ONLY

/** The installer standard builds used while [installer] stored root mount, null for any other value. */
private fun legacyRootMountInstaller(installer: String): String? = when (installer) {
    InstallerPreferenceTokens.LEGACY_ROOT,
    InstallerPreferenceTokens.LEGACY_AUTO_SAVED -> InstallerPreferenceTokens.INTERNAL
    InstallerPreferenceTokens.ROOT_PLAY_STORE -> InstallerPreferenceTokens.ROOT_PLAY_STORE
    else -> null
}

object InstallerPreferenceTokens {
    const val INTERNAL = ":internal:"
    const val SYSTEM = ":system:"
    // Root mount as the default installer, see legacyRootMountInstaller
    const val LEGACY_ROOT = ":root:"
    const val LEGACY_AUTO_SAVED = ":auto_saved:"
    const val ROOT = ":root_install:"
    const val PLAY_STORE = ":play_store:"
    const val ROOT_PLAY_STORE = ":root_play_store:"
    const val SHIZUKU = ":shizuku:"
    const val SHIZUKU_PLAY_STORE = ":shizuku_play_store:"
    const val NONE = ":none:"
}
