package com.notwearable.app.medication

import com.notwearable.app.notification.NotificationSounds
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.notwearable.app.MainActivity
import com.notwearable.app.R
import com.notwearable.app.phone.PersonalLink
import java.time.ZoneId

/**
 * The reminders, on the watch itself: they work without the iPhone. One exact alarm is always
 * set for whatever is due next (like [com.notwearable.app.timer.RestTimer]'s), and everything that
 * can disturb it starts [refresh] again: the alarm, a reboot, an app update, a change of the
 * clock or the time zone, and the app starting. [refresh] is safe to repeat: see [MedicationLedger].
 *
 * Nothing about the medicines goes in the log. A reminder says "Medication reminder" and no more
 * unless the iPhone's setting for names is on.
 */
object MedicationAlarms {
    private const val CHANNEL = "notwearable_medication"
    private const val ALARM_CODE = 4101
    /** The same for all: the dose's key is the tag, so two due at once never replace each other. */
    private const val NOTIFICATION_ID = 41000
    const val ACTION_ALARM = "com.notwearable.app.medication.DUE"
    const val ACTION_TAKEN = "com.notwearable.app.medication.TAKEN"
    const val ACTION_SKIP = "com.notwearable.app.medication.SKIP"
    const val ACTION_SNOOZE = "com.notwearable.app.medication.SNOOZE"
    const val EXTRA_KEY = "key"

    /** Brings everything up to date: gives the reminders that are due, and sets the alarm for the next. */
    fun refresh(context: Context, now: Long = System.currentTimeMillis()) {
        val zone = ZoneId.systemDefault()
        val work = MedicationStore.use(context) { data ->
            val config = data.config
            if (!config.on) return@use Work(config, emptyList(), emptyList(), null, false)
            val outcome = data.ledger.process(config, now, zone)
            outcome.events.forEach { data.outbox.add(it.toJson()) }
            data.ledger.prune(now)
            Work(config, outcome.notify, outcome.closed, data.ledger.nextWake(config, now, zone), outcome.events.isNotEmpty())
        }
        val notifications = context.getSystemService(NotificationManager::class.java)
        work.closed.forEach { notifications.cancel(it.key, NOTIFICATION_ID) }
        work.notify.forEach { show(context, work.config, it) }
        setAlarm(context, work.wake)
        if (work.sendsEvents) PersonalLink.sendMedication()
    }

    private class Work(
        val config: MedicationConfig, val notify: List<Dose>, val closed: List<Dose>, val wake: Long?, val sendsEvents: Boolean
    )

    /** A new setup from the iPhone, or the feature turned off. */
    fun apply(context: Context, config: MedicationConfig) {
        if (!config.on) {
            turnOff(context)
            return
        }
        // Reminders that came due under the old setup are given first, so that a time changed
        // to earlier today doesn't remind straight away for a slot that has already passed
        refresh(context)
        val now = System.currentTimeMillis()
        val removed = MedicationStore.use(context) { data ->
            if (!data.config.on) data.ledger.cursor = now
            data.config = config
            val before = data.ledger.doses.map { it.key }
            data.ledger.forget(config)
            before.filter { data.ledger.dose(it) == null }
        }
        // A reminder for a medicine that was taken out: its buttons would do nothing
        val notifications = context.getSystemService(NotificationManager::class.java)
        removed.forEach { notifications.cancel(it, NOTIFICATION_ID) }
        refresh(context, now)
    }

    /** Cancels the alarm and the notifications, and removes everything that was kept. */
    fun turnOff(context: Context) {
        val keys = MedicationStore.use(context) { data -> data.ledger.doses.map { it.key } }
        val notifications = context.getSystemService(NotificationManager::class.java)
        keys.forEach { notifications.cancel(it, NOTIFICATION_ID) }
        setAlarm(context, null)
        MedicationStore.wipe(context)
    }

    /** Taken or skipped, from the list. */
    fun answer(context: Context, slot: Slot, state: DoseState) = record(context, slot.key, slot.medicine, slot.at, state)

    /** Taken or skipped, from a notification, which only knows the key. */
    fun answer(context: Context, key: String, state: DoseState) {
        val dose = MedicationStore.use(context) { it.ledger.dose(key) } ?: return
        record(context, key, dose.medicine, dose.at, state)
    }

    private fun record(context: Context, key: String, medicine: String, at: Long, state: DoseState) {
        val now = System.currentTimeMillis()
        val event = MedicationStore.use(context) { data ->
            data.ledger.answer(key, medicine, at, state, now)?.also { data.outbox.add(it.toJson()) }
        }
        context.getSystemService(NotificationManager::class.java).cancel(key, NOTIFICATION_ID)
        refresh(context, now)
        if (event != null) PersonalLink.sendMedication()
    }

    fun snooze(context: Context, key: String) {
        val now = System.currentTimeMillis()
        val done = MedicationStore.use(context) { it.ledger.snooze(key, now) }
        if (done) context.getSystemService(NotificationManager::class.java).cancel(key, NOTIFICATION_ID)
        refresh(context, now)
    }

    private fun show(context: Context, config: MedicationConfig, dose: Dose) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Medication", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders to take your medication"
                setShowBadge(false)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 150, 300, 150, 300)
            }
        )
        val medicine = config.medicine(dose.medicine)
        val text = if (config.showNames && medicine != null) {
            listOf(medicine.name, medicine.dose).filter { it.isNotBlank() }.joinToString(" · ")
        } else null
        val open = PendingIntent.getActivity(
            context, ALARM_CODE, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun action(action: String, label: String) = NotificationCompat.Action.Builder(
            0, label,
            PendingIntent.getBroadcast(
                context, (action + dose.key).hashCode(),
                Intent(context, MedicationReceiver::class.java).setAction(action).putExtra(EXTRA_KEY, dose.key),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        ).build()
        val channel = NotificationSounds.channel(context, CHANNEL)
        val plain = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notif_schedule)
            .setContentTitle("Medication reminder")
            .build()
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notif_schedule)
            .setContentTitle("Medication reminder")
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(plain)
            .setWhen(dose.at)
            .setAutoCancel(true)
            .addAction(action(ACTION_TAKEN, "Taken"))
            .addAction(action(ACTION_SKIP, "Skip"))
            .addAction(action(ACTION_SNOOZE, "Snooze"))
        if (text != null) builder.setContentText(text)
        notifications.notify(dose.key, NOTIFICATION_ID, builder.build())
    }

    private fun setAlarm(context: Context, at: Long?) {
        val am = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, ALARM_CODE, Intent(context, MedicationReceiver::class.java).setAction(ACTION_ALARM),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (at == null) {
            am.cancel(intent)
            return
        }
        // Wall-clock time, not time since boot: the reminders are for times on the clock
        if (am.canScheduleExactAlarms()) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            am.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000L, intent)
        }
    }
}
