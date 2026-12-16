package com.notwearable.app.tile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.notwearable.app.MainActivity
import com.notwearable.app.ble.BondManager
import com.notwearable.app.ble.ConnectionStateMachine
import com.notwearable.app.service.PhoneSwitch
import com.notwearable.app.service.NotWearableService

/**
 * Invisible activity behind the tile's "Reconnect" chip. Tiles can only launch activities,
 * and an activity (unlike a tile) is allowed to start the foreground service.
 */
class ReconnectActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val paired = BondManager(this).getSavedBondedAddress() != null
        val canConnect = ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED

        // Asking for the iPhone means leaving Android mode
        PhoneSwitch.use(this, PhoneSwitch.Phone.IPHONE)
        if (paired && canConnect) {
            startForegroundService(
                Intent(this, NotWearableService::class.java)
                    .setAction(NotWearableService.ACTION_CONNECT_BONDED)
            )
            val connected =
                NotWearableService.stateMachine?.state?.value == ConnectionStateMachine.State.READY
            Toast.makeText(this, if (connected) "Using iPhone" else "Reconnecting…", Toast.LENGTH_SHORT).show()
        } else {
            // Not paired yet, or permissions missing: the app walks the user through it
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }
}
