package com.notwearable.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.notwearable.app.ble.BondManager
import com.notwearable.app.call.WatchCalls
import com.notwearable.app.ble.ConnectionStateMachine
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.health.HeartRateService
import com.notwearable.app.service.PhoneSwitch
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.ui.screens.BudsScreen
import com.notwearable.app.ui.screens.HealthScreen
import com.notwearable.app.ui.screens.HealthMeasurementScreen
import com.notwearable.app.ui.screens.HeartRateModeScreen
import com.notwearable.app.ui.screens.BREATHE_ROUTE
import com.notwearable.app.ui.screens.StressScreen
import com.notwearable.app.ui.screens.HomeScreen
import com.notwearable.app.ui.screens.NowPlayingScreen
import com.notwearable.app.ui.screens.OnboardingScreen
import com.notwearable.app.ui.screens.PairingScreen
import com.notwearable.app.ui.screens.goalScreens
import com.notwearable.app.ui.screens.wellnessScreens
import com.notwearable.app.ui.screens.SettingsScreen
import com.notwearable.app.ui.theme.NotWearableTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var localSettings: SettingsManager
    private var openHealth by mutableStateOf(false)
    private var permissionsGranted by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Only the required ones decide; the call permissions are optional
        permissionsGranted = requiredPermissions().all { isGranted(it) }
        if (permissionsGranted) {
            startBridgeService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        localSettings = SettingsManager(this)
        handleHealthIntent(intent)

        checkPermissions()

        val startRoute = if (localSettings.isOnboardingComplete) "home" else "onboarding"

        setContent {
            NotWearableTheme {
                val navController = rememberSwipeDismissableNavController()
                LaunchedEffect(openHealth) {
                    if (openHealth) {
                        navController.navigate("health") { launchSingleTop = true }
                        openHealth = false
                    }
                }

                SwipeDismissableNavHost(
                    navController = navController,
                    startDestination = startRoute
                ) {
                    composable("onboarding") {
                        OnboardingScreen(
                            onComplete = {
                                localSettings.setOnboardingComplete()
                                navController.navigate("home") {
                                    popUpTo("onboarding") { inclusive = true }
                                }
                            }
                        )
                    }
                    composable("home") {
                        HomeScreen(
                            onNavigateToPairing = {
                                navController.navigate("pairing")
                            },
                            onNavigateToSettings = {
                                navController.navigate("settings")
                            },
                            onNavigateToMedia = {
                                navController.navigate("media")
                            },
                            onNavigateToHealth = {
                                navController.navigate("health")
                            },
                            onNavigateToPhone = {
                                navController.navigate("phone")
                            },
                            onNavigateToShare = {
                                navController.navigate("share")
                            },
                            onNavigateTo = { navController.navigate(it) },
                            onReconnect = {
                                val sm = NotWearableService.stateMachine
                                val reconnecting = if (sm != null) {
                                    sm.autoConnectToBonded()
                                } else if (BondManager(this@MainActivity).hasPairedPhone()) {
                                    // Service not running: start it, it reconnects to the paired phone
                                    startForegroundService(
                                        Intent(this@MainActivity, NotWearableService::class.java)
                                            .setAction(NotWearableService.ACTION_CONNECT_BONDED)
                                    )
                                    true
                                } else {
                                    false
                                }
                                // Only a watch that never paired a phone goes to pairing
                                if (!reconnecting) navController.navigate("pairing")
                            },
                            onTurnOnBluetooth = { turnOnBluetooth() }
                        )
                    }
                    composable("pairing") {
                        PairingScreen(
                            onStartAdvertising = {
                                PhoneSwitch.use(this@MainActivity, PhoneSwitch.Phone.IPHONE)
                                ensureServiceRunning()
                                val intent = Intent(
                                    this@MainActivity,
                                    NotWearableService::class.java
                                ).apply {
                                    action = NotWearableService.ACTION_START_ADVERTISING
                                }
                                startForegroundService(intent)
                            },
                            onDeviceSelected = { device ->
                                connectToDevice(device)
                            },
                            onConnected = {
                                navController.popBackStack()
                            }
                        )
                    }
                    composable("settings") {
                        val settings = NotWearableService.settingsManager ?: localSettings
                        SettingsScreen(settings = settings)
                    }
                    composable("health") {
                        HealthScreen(onOpen = { navController.navigate(it) })
                    }
                    composable("healthMeasurement") {
                        HealthMeasurementScreen { navController.navigate("heartRateMode") }
                    }
                    composable("heartRateMode") {
                        HeartRateModeScreen { navController.popBackStack() }
                    }
                    composable("stress") {
                        StressScreen { navController.navigate(BREATHE_ROUTE) }
                    }
                    wellnessScreens(navController)
                    goalScreens()
                    composable("share") {
                        com.notwearable.app.ui.screens.ShareScreen()
                    }
                    composable("phone") {
                        com.notwearable.app.ui.screens.PhoneScreen()
                    }
                    composable("voice") {
                        com.notwearable.app.ui.screens.VoiceScreen(onNewEvent = { navController.navigate("event") })
                    }
                    composable("event") {
                        com.notwearable.app.ui.screens.NewEventScreen()
                    }
                    composable("shortcuts") {
                        com.notwearable.app.ui.screens.ShortcutsScreen()
                    }
                    composable("medication") {
                        com.notwearable.app.ui.screens.MedicationScreen()
                    }
                    composable("cycle") {
                        com.notwearable.app.ui.screens.CycleScreen()
                    }
                    composable("buds") { BudsScreen() }
                    composable("media") {
                        NowPlayingScreen(media = NotWearableService.mediaManager)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleHealthIntent(intent)
    }

    private fun handleHealthIntent(intent: Intent) {
        if (intent.action != OPEN_HEALTH) return
        intent.action = null
        openHealth = true
        getSystemService(NotificationManager::class.java).cancel(HEALTH_SETUP_ID)
    }

    override fun onResume() {
        super.onResume()
        HeartRateService.ensure(this)
        PhoneLink.askBattery()
        if (NotWearableService.isRunning) {
            val sm = NotWearableService.stateMachine
            if (sm?.state?.value == ConnectionStateMachine.State.IDLE) {
                sm.autoConnectToBonded()
            }
        }
    }

    private fun requiredPermissions(): List<String> {
        val required = mutableListOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE
        )
        // POST_NOTIFICATIONS required on Android 13+
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return required
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun checkPermissions() {
        val missingRequired = requiredPermissions().filterNot { isGranted(it) }
        // "Answer calls on watch" is on by default, so ask for its permissions once, up front,
        // together with Bluetooth's instead of making the user find the setting later. Without
        // them the bridge still runs (calls are answered on the phone); the setting asks again.
        val missingCall = if (localSettings.isCallsOnWatchEnabled && !localSettings.callPermissionsAsked) {
            WatchCalls.PERMISSIONS.filterNot { isGranted(it) }
        } else {
            emptyList()
        }

        if (missingRequired.isEmpty() && missingCall.isEmpty()) {
            permissionsGranted = true
            startBridgeService()
        } else {
            if (missingCall.isNotEmpty()) localSettings.markCallPermissionsAsked()
            permissionLauncher.launch((missingRequired + missingCall).toTypedArray())
        }
    }

    private fun startBridgeService() {
        if (!NotWearableService.isRunning && localSettings.isOnboardingComplete) {
            // The state machine doesn't exist until the service has started, so let the
            // service connect to the bonded iPhone itself
            Log.i(TAG, "Starting NotWearableService and connecting to bonded iPhone")
            val intent = Intent(this, NotWearableService::class.java).apply {
                action = NotWearableService.ACTION_CONNECT_BONDED
            }
            startForegroundService(intent)
        }
    }

    private fun connectToDevice(device: BluetoothDevice) {
        Log.i(TAG, "connectToDevice: ${device.address}")
        PhoneSwitch.use(this, PhoneSwitch.Phone.IPHONE)
        ensureServiceRunning()

        // Service may need a moment to initialize — poll until ready
        CoroutineScope(Dispatchers.Main).launch {
            var attempts = 0
            while (NotWearableService.stateMachine == null && attempts < 20) {
                delay(100)
                attempts++
            }
            val sm = NotWearableService.stateMachine
            if (sm != null) {
                Log.i(TAG, "Service ready after ${attempts * 100}ms, connecting...")
                sm.connectTo(device)
            } else {
                Log.e(TAG, "Service state machine still null after 2s!")
            }
        }
    }

    /** One-tap "Turn on Bluetooth?" dialog, else the Bluetooth (or main) settings screen. */
    private fun turnOnBluetooth() {
        val actions = listOf(
            BluetoothAdapter.ACTION_REQUEST_ENABLE,
            Settings.ACTION_BLUETOOTH_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        for (action in actions) {
            try {
                startActivity(Intent(action))
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No screen for $action")
            } catch (e: SecurityException) {
                Log.w(TAG, "Not allowed: $action")
            }
        }
    }

    private fun ensureServiceRunning() {
        if (!NotWearableService.isRunning) {
            Log.i(TAG, "Starting NotWearableService")
            val intent = Intent(this, NotWearableService::class.java).apply {
                action = NotWearableService.ACTION_START
            }
            startForegroundService(intent)
        }
    }

    companion object {
        private const val OPEN_HEALTH = "com.notwearable.app.OPEN_HEALTH"
        private const val HEALTH_SETUP_CHANNEL = "health_setup"
        private const val HEALTH_SETUP_ID = 56

        internal fun openHealthFromPhone(context: Context): String {
            val open = Intent(context, MainActivity::class.java).setAction(OPEN_HEALTH).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(HEALTH_SETUP_CHANNEL, "Health setup", NotificationManager.IMPORTANCE_DEFAULT)
            )
            // A visible app can open Health. Android may block a background launch, so offer a tap as well.
            val notified = manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(HEALTH_SETUP_CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
            if (notified) {
                val tap = PendingIntent.getActivity(
                    context, HEALTH_SETUP_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                manager.notify(
                    HEALTH_SETUP_ID,
                    NotificationCompat.Builder(context, HEALTH_SETUP_CHANNEL)
                        .setSmallIcon(R.drawable.ic_notwearable)
                        .setContentTitle("Finish Health Setup")
                        .setContentText("Tap to open Health.")
                        .setContentIntent(tap)
                        .setAutoCancel(true)
                        .build()
                )
            }
            runCatching { context.startActivity(open) }
            return if (notified) {
                "Finish in Health on the watch. If needed, tap the Health Setup notification."
            } else {
                "Open Not Wearable > Health on the watch to finish."
            }
        }

        private const val TAG = "MainActivity"
    }
}
