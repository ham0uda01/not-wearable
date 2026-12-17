package com.notwearable.app.health

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.notwearable.app.R
import com.notwearable.app.phone.PhoneLink

object SamsungHealthSettings {
    const val OPEN = "openSamsungHealth"
    const val RESULT = "samsungHealthOpened"
    private const val CHANNEL = "health_shortcuts"
    private const val NOTICE = 58
    internal const val FROM_PHONE = "from_phone"
    private const val PACKAGE = "com.samsung.android.wear.shealth"

    private fun shortcut(context: Context) = Intent(context, SamsungHealthShortcutActivity::class.java)

    fun open(context: Context) {
        context.startActivity(shortcut(context))
    }

    internal fun settingsIntent() = Intent(Intent.ACTION_VIEW, Uri.parse("samsunghealthsettings://shealth.samsung.com"))
        .setClassName(PACKAGE, "$PACKAGE.app.settings.SettingsExportedActivity")

    internal fun homeIntent() = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setPackage(PACKAGE)

    fun notifyWatch(context: Context): String {
        if (settingsIntent().resolveActivity(context.packageManager) == null &&
            homeIntent().resolveActivity(context.packageManager) == null) return "Samsung Health isn't available on the watch."
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Health shortcuts", NotificationManager.IMPORTANCE_DEFAULT)
        )
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            return "Open Samsung Health from Health Measurement on the watch."
        }
        val tap = PendingIntent.getActivity(
            context, NOTICE, shortcut(context).putExtra(FROM_PHONE, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            NOTICE, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_health)
                .setContentTitle("Samsung Health Settings")
                .setContentText("Tap to open on the watch.")
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
        )
        return "Tap the Samsung Health notification on your watch."
    }
}

/** Some Samsung builds resolve the settings intent but immediately finish the activity. */
class SamsungHealthShortcutActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var attemptedAt = 0L
    private var resumed = false
    private val check = Runnable { if (resumed && !isFinishing) openHome() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        attemptedAt = savedInstanceState?.getLong("attempted") ?: 0L
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("attempted", attemptedAt)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (attemptedAt == 0L) {
            attemptedAt = SystemClock.elapsedRealtime()
            if (launch(SamsungHealthSettings.settingsIntent())) handler.postDelayed(check, 1_500L)
            else openHome()
        } else if (SystemClock.elapsedRealtime() - attemptedAt < 1_500L) {
            openHome()
        } else {
            finish()
        }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(check)
        super.onDestroy()
    }

    private fun openHome() {
        val say = if (launch(SamsungHealthSettings.homeIntent())) {
            "Opened Samsung Health. Choose Settings there."
        } else {
            "Couldn't open Samsung Health."
        }
        Toast.makeText(this, say, Toast.LENGTH_LONG).show()
        if (intent.getBooleanExtra(SamsungHealthSettings.FROM_PHONE, false)) {
            PhoneLink.send(SamsungHealthSettings.RESULT) { put("say", say) }
        }
        finish()
    }

    private fun launch(target: Intent): Boolean = try {
        startActivity(target)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
