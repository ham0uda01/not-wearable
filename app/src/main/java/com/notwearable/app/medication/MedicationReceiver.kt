package com.notwearable.app.medication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The alarm for the next reminder, the buttons on a reminder, and the clock or the time zone
 * changing. After a reboot or an update, [com.notwearable.app.service.BootReceiver] does the same.
 */
class MedicationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(MedicationAlarms.EXTRA_KEY)
        when (intent.action) {
            MedicationAlarms.ACTION_ALARM, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                MedicationAlarms.refresh(context)
            MedicationAlarms.ACTION_TAKEN -> if (key != null) MedicationAlarms.answer(context, key, DoseState.TAKEN)
            MedicationAlarms.ACTION_SKIP -> if (key != null) MedicationAlarms.answer(context, key, DoseState.SKIPPED)
            MedicationAlarms.ACTION_SNOOZE -> if (key != null) MedicationAlarms.snooze(context, key)
        }
    }
}
