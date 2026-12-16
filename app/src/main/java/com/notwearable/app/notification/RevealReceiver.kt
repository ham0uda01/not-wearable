package com.notwearable.app.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The user tapped a notification whose details are hidden: show what it says. */
class RevealReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val uids = intent.getIntArrayExtra(EXTRA_UIDS) ?: return
        NotificationRenderer.current?.reveal(uids.map { it.toUInt() })
    }

    companion object {
        const val EXTRA_UIDS = "uids"
    }
}
