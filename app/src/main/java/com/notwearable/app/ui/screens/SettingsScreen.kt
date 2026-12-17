package com.notwearable.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Text
import com.notwearable.app.R
import com.notwearable.app.ancs.AncsConstants
import com.notwearable.app.call.WatchCalls
import com.notwearable.app.health.HealthAlertSettings
import com.notwearable.app.notification.AppAlerts
import com.notwearable.app.notification.AppMode
import com.notwearable.app.notification.AppNameResolver
import com.notwearable.app.notification.NotificationIcons
import com.notwearable.app.notification.VibrationPreview
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.SwitchRow
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import com.notwearable.app.update.AppUpdater
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The pages of Settings: short lists instead of one long one. */
private enum class Page(val title: String) {
    MAIN("Settings"), NOTIFICATIONS("Notifications"), APPS("Apps"), ALERTS("Alerts"), MOBILE_PLAN("Mobile Plan"),
    DISPLAY("Display and Buttons")
}

@Composable
fun SettingsScreen(settings: SettingsManager) {
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    BackHandler(page != Page.MAIN) { page = if (page == Page.APPS) Page.NOTIFICATIONS else Page.MAIN }
    // Every page starts at its top
    key(page) {
        when (page) {
            Page.MAIN -> MainSettings(settings) { page = it }
            Page.NOTIFICATIONS -> NotificationSettings(settings) { page = Page.APPS }
            Page.APPS -> AppSettings()
            Page.ALERTS -> AlertSettings(settings)
            Page.MOBILE_PLAN -> MobilePlanSettings(Page.MOBILE_PLAN.title)
            Page.DISPLAY -> DisplaySettings(Page.DISPLAY.title)
        }
    }
}

@Composable
private fun MainSettings(settings: SettingsManager, onOpen: (Page) -> Unit) {
    val callsOnWatch by settings.callsOnWatch.collectAsState()
    val showPhoneInfo by settings.showPhoneInfo.collectAsState()
    val context = LocalContext.current
    // Turning "Calls on Watch" on needs the phone permissions first
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results -> settings.setCallsOnWatch(results.values.all { it }) }
    val updateState by AppUpdater.state.collectAsState()
    var canInstall by remember { mutableStateOf(AppUpdater.canInstallUpdates(context)) }
    var showAdbHint by remember { mutableStateOf(false) }
    val openInstallSettings = {
        if (!AppUpdater.openInstallPermissionSettings(context)) showAdbHint = true
    }

    // Check once when Settings opens, so an available update shows up right away
    LaunchedEffect(Unit) {
        if (AppUpdater.state.value == AppUpdater.State.Idle) AppUpdater.checkForUpdate(context)
    }
    // Back from the system "Install unknown apps" screen: refresh, and continue a waiting update
    LifecycleResumeEffect(Unit) {
        canInstall = AppUpdater.canInstallUpdates(context)
        val waiting = AppUpdater.state.value as? AppUpdater.State.NeedsInstallPermission
        if (waiting != null && canInstall) AppUpdater.downloadAndInstall(context, waiting.release)
        onPauseOrDispose { }
    }

    WatchList(Page.MAIN.title) {
        item {
            NavigationRow("Notifications", R.drawable.ic_notif_other, SystemColors.Red) { onOpen(Page.NOTIFICATIONS) }
        }
        item { NavigationRow("Alerts", R.drawable.ic_flash, SystemColors.Orange) { onOpen(Page.ALERTS) } }
        item { NavigationRow("Mobile Plan", R.drawable.ic_phone, SystemColors.Green) { onOpen(Page.MOBILE_PLAN) } }
        item {
            NavigationRow("Display and Buttons", R.drawable.ic_settings, SystemColors.Gray) { onOpen(Page.DISPLAY) }
        }
        item {
            SwitchRow(
                "Calls on Watch", callsOnWatch && WatchCalls.hasPermissions(context),
                "Talk on the watch when it's your iPhone's Bluetooth audio"
            ) { enable ->
                if (enable && !WatchCalls.hasPermissions(context)) callPermissionLauncher.launch(WatchCalls.PERMISSIONS)
                else settings.setCallsOnWatch(enable)
            }
        }
        if (callsOnWatch) item {
            Footnote("Connect the watch for call audio once: on your iPhone, Settings → Bluetooth → tap this watch")
        }
        item {
            SwitchRow("iPhone on Tile", showPhoneInfo, "Its name and battery on the connection tile") {
                settings.setShowPhoneInfo(it)
            }
        }

        if (AppUpdater.ENABLED) {
            item { SectionHeader("Software Update") }
            item {
                UpdateRow(
                    updateState, remember { AppUpdater.installedVersion(context) },
                    onCheck = { AppUpdater.checkForUpdate(context) },
                    onInstall = { AppUpdater.downloadAndInstall(context, it) },
                    onAllowInstalls = openInstallSettings
                )
            }
            (updateState as? AppUpdater.State.Failed)?.let { failed -> item { Footnote(failed.message) } }
            if (!canInstall) item {
                NavigationRow(
                    "Allow Updates", R.drawable.ic_install_apps, SystemColors.Blue, "So Not Wearable can install them",
                    onClick = openInstallSettings
                )
            }
            if (showAdbHint && !canInstall) item {
                Footnote(
                    "This watch has no screen for it. Allow it once from a computer:\n" +
                        AppUpdater.installPermissionAdbCommand(context)
                )
            }
        }
    }
}

@Composable
private fun AlertSettings(settings: SettingsManager) {
    val phoneBatteryAlert by settings.phoneBatteryAlert.collectAsState()
    val leftBehind by settings.leftBehind.collectAsState()
    val appContext = LocalContext.current
    val healthAlerts by HealthAlertSettings.config(appContext).collectAsState()
    WatchList(Page.ALERTS.title) {
        item {
            SwitchRow("iPhone Battery", phoneBatteryAlert, "A tap on the wrist below 20%") {
                settings.setPhoneBatteryAlert(it)
            }
        }
        item {
            NavigationRow("iPhone Left Behind", R.drawable.ic_phone, SystemColors.Blue, leftBehind.title) {
                settings.setLeftBehindMode(leftBehind.next)
            }
        }
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            var morning by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.notwearable.app.phone.Morning.isOn(context)) }
            SwitchRow("Morning Summary", morning, "Weather, first event, sleep and iPhone battery") {
                com.notwearable.app.phone.Morning.setOn(context, it)
                morning = it
            }
        }
        healthAlertItems(appContext, healthAlerts)
    }
}

private val CATEGORIES = listOf(
    AncsConstants.CATEGORY_INCOMING_CALL to "Incoming Calls",
    AncsConstants.CATEGORY_MISSED_CALL to "Missed Calls",
    AncsConstants.CATEGORY_VOICEMAIL to "Voicemail",
    AncsConstants.CATEGORY_SOCIAL to "Social",
    AncsConstants.CATEGORY_SCHEDULE to "Schedule",
    AncsConstants.CATEGORY_EMAIL to "Email",
    AncsConstants.CATEGORY_NEWS to "News",
    AncsConstants.CATEGORY_HEALTH_AND_FITNESS to "Health & Fitness",
    AncsConstants.CATEGORY_BUSINESS_AND_FINANCE to "Business & Finance",
    AncsConstants.CATEGORY_LOCATION to "Location",
    AncsConstants.CATEGORY_ENTERTAINMENT to "Entertainment",
    AncsConstants.CATEGORY_OTHER to "Other"
)

@Composable
private fun NotificationSettings(settings: SettingsManager, onApps: () -> Unit) {
    val vibration by settings.vibrationEnabled.collectAsState()
    val pattern by settings.vibrationPattern.collectAsState()
    val calls by settings.callPattern.collectAsState()
    val context = LocalContext.current
    val respectDnd by settings.respectDnd.collectAsState()
    val showPreExisting by settings.showPreExisting.collectAsState()
    val showSilent by settings.showSilent.collectAsState()
    val rules by AppAlerts.rules.collectAsState()
    val categories = settings.getAllCategoryFilters()
    WatchList(Page.NOTIFICATIONS.title) {
        item {
            NavigationRow(
                "Apps", R.drawable.ic_install_apps, SystemColors.Blue,
                listOfNotNull(
                    "${rules.silent.size} silent".takeIf { rules.silent.isNotEmpty() },
                    "${rules.off.size} off".takeIf { rules.off.isNotEmpty() }
                ).joinToString().ifEmpty { "All buzz" },
                onApps
            )
        }
        item {
            SwitchRow("Vibration", vibration, "Calls always vibrate") { settings.setVibrationEnabled(it) }
        }
        if (vibration) item {
            // Each tap picks the next one and buzzes it
            NavigationRow("Notification Vibration", R.drawable.ic_notif_other, SystemColors.Red, pattern.title) {
                val next = pattern.next
                settings.setVibrationPattern(next)
                VibrationPreview.play(context, next)
            }
        }
        item {
            NavigationRow("Call Vibration", R.drawable.ic_phone, SystemColors.Red, calls.title) {
                settings.setCallPattern(calls.next)
                VibrationPreview.play(context, calls.next)
            }
        }
        item {
            SwitchRow(
                "Quiet While iPhone Is Unlocked", rules.quietWhileUnlocked,
                "Shown without a buzz. Needs the iPhone app and a passcode"
            ) { AppAlerts.setQuietWhileUnlocked(it) }
        }
        item {
            SwitchRow(
                "Pop Up on Screen", rules.turnOnScreen,
                "Lights the screen. Off: it waits in the list. Silent ones never pop up"
            ) { AppAlerts.setTurnOnScreen(it) }
        }
        item {
            SwitchRow("Show Full Text", rules.fullText, "Off: a short version") { AppAlerts.setFullText(it) }
        }
        item {
            SwitchRow("Hide Details", rules.hideDetails, "Only the app's name, until you tap it") {
                AppAlerts.setHideDetails(it)
            }
        }
        item {
            SwitchRow("Respect Do Not Disturb", respectDnd, "Only calls come through") { settings.setRespectDnd(it) }
        }
        item {
            SwitchRow("Show Silent Ones", showSilent) { settings.setShowSilent(it) }
        }
        item {
            SwitchRow("Show Earlier Ones", showPreExisting, "From before the watch connected") {
                settings.setShowPreExisting(it)
            }
        }
        item { SectionHeader("Kinds") }
        items(CATEGORIES) { (category, name) ->
            SwitchRow(name, categories[category] ?: true, icon = NotificationIcons.iconForCategory(category)) {
                settings.setCategoryEnabled(category, it)
            }
        }
    }
}

/** One row per chosen or seen iPhone app. Each tap moves it to the next mode. */
@Composable
private fun AppSettings() {
    val context = LocalContext.current
    val rules by AppAlerts.rules.collectAsState()
    val names by remember(context) { AppNameResolver.names(context) }
        .collectAsState(initial = AppNameResolver.knownApps(context))
    val apps = AppAlerts.listedApps(rules, names)
    WatchList(Page.APPS.title) {
        item { Footnote("Tap to change: Buzz, Silent (shown without a buzz) or Off") }
        item { ModeRow("New Apps", rules.newApps) { AppAlerts.setNewApps(it) } }
        item { SectionHeader("Apps") }
        if (apps.isEmpty()) item { Footnote("Add apps on iPhone, or wait for their first notification.") }
        items(apps, key = { it.id }) { app ->
            ModeRow(app.name, app.mode) { AppAlerts.setMode(app.id, it) }
        }
    }
}

@Composable
private fun ModeRow(title: String, mode: AppMode, onChange: (AppMode) -> Unit) {
    val (icon, color) = when (mode) {
        AppMode.BUZZ -> R.drawable.ic_notif_other to SystemColors.Green
        AppMode.SILENT -> R.drawable.ic_w_moon to SystemColors.Orange
        AppMode.OFF -> R.drawable.ic_close to SystemColors.Gray
    }
    NavigationRow(title, icon, color, mode.title) { onChange(mode.next) }
}

@Composable
private fun UpdateRow(
    state: AppUpdater.State,
    installedVersion: String,
    onCheck: () -> Unit,
    onInstall: (AppUpdater.Release) -> Unit,
    onAllowInstalls: () -> Unit
) {
    // label, detail, and what tapping does (null = busy, not tappable)
    val (label, detail, onClick) = when (state) {
        AppUpdater.State.Idle -> Triple("Check for Updates", "Version $installedVersion", onCheck)
        AppUpdater.State.Checking -> Triple("Checking…", "Version $installedVersion", null)
        is AppUpdater.State.UpToDate -> Triple("Up to Date", "Version $installedVersion", onCheck)
        is AppUpdater.State.Available -> Triple(
            "Update to ${state.release.version}",
            "${formatMegabytes(state.release.apkSizeBytes)} · tap to install",
            { onInstall(state.release) }
        )
        is AppUpdater.State.Downloading -> Triple(
            "Downloading ${(state.progress * 100).roundToInt()}%", "Version ${state.release.version}", null
        )
        AppUpdater.State.Installing -> Triple("Installing…", "Confirm on the next screen", null)
        is AppUpdater.State.NeedsInstallPermission ->
            Triple("Allow Updates", "Then the update continues", onAllowInstalls)
        is AppUpdater.State.Failed -> Triple(
            "Update Failed", "Tap to try again",
            state.release?.let { release -> { onInstall(release) } } ?: onCheck
        )
    }
    NavigationRow(
        label, R.drawable.ic_system_update,
        if (state is AppUpdater.State.Available) SystemColors.Green else SystemColors.Gray, detail
    ) { onClick?.invoke() }
}

private fun formatMegabytes(bytes: Long): String =
    if (bytes > 0) "%.1f MB".format(bytes / 1_048_576f) else "Unknown size"
