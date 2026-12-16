package com.notwearable.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.notwearable.app.ble.BondManager
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.ui.screens.NowPlayingScreen
import com.notwearable.app.ui.theme.NotWearableTheme
import kotlinx.coroutines.delay

/**
 * The "Now Playing" launcher icon: a second entry in the app list that opens straight
 * into the media controls. Same app and process as Not Wearable, just its own task.
 */
class MediaActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startBridgeIfNeeded()

        setContent {
            NotWearableTheme {
                // The bridge may still be starting; pick up its media state once it exists
                var media by remember { mutableStateOf(NotWearableService.mediaManager) }
                LaunchedEffect(Unit) {
                    while (media == null) {
                        delay(500)
                        media = NotWearableService.mediaManager
                    }
                }
                NowPlayingScreen(media = media)
            }
        }
    }

    /** Opened straight from the launcher, maybe before Not Wearable itself ever ran. */
    private fun startBridgeIfNeeded() {
        if (NotWearableService.isRunning) return
        if (!SettingsManager(this).isOnboardingComplete) return
        if (BondManager(this).getSavedBondedAddress() == null) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) return

        startForegroundService(
            Intent(this, NotWearableService::class.java)
                .setAction(NotWearableService.ACTION_CONNECT_BONDED)
        )
    }
}
