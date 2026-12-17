package com.notwearable.app.complication

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import com.notwearable.app.MainActivity
import com.notwearable.app.R
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HealthStore
import com.notwearable.app.health.HealthSummary
import com.notwearable.app.phone.Agenda
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.phone.Condition
import com.notwearable.app.phone.PhoneBattery
import com.notwearable.app.phone.PhoneLink
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.ui.BudsActivity
import com.notwearable.app.ui.FindPhoneActivity
import com.notwearable.app.ui.GlanceActivity
import com.notwearable.app.ui.MediaActivity
import com.notwearable.app.ui.screens.timeOfDay

/** What Not Wearable offers for the watch face: the iPhone's battery, the weather, the next event, health. */
object Complications {
    fun update(context: Context) = update(
        context, PhoneBatteryComplication::class.java, WeatherComplication::class.java,
        NextEventComplication::class.java
    )

    fun updateBuds(context: Context) = update(context, BudsComplication::class.java)

    /** The track changed. */
    fun updateMusic(context: Context) = update(context, NowPlayingComplication::class.java)

    /** New steps or heart rates. */
    fun updateHealth(context: Context) =
        update(context, StepsComplication::class.java, HeartRateComplication::class.java)

    private fun update(context: Context, vararg sources: Class<out PhoneComplication>) = sources.forEach {
        ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll()
    }
}

abstract class PhoneComplication : ComplicationDataSourceService() {
    protected abstract fun data(type: ComplicationType): ComplicationData?

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) =
        listener.onComplicationData(data(request.complicationType) ?: NoDataComplicationData())

    protected fun text(value: String) = PlainComplicationText.Builder(value).build()

    protected fun image(@DrawableRes icon: Int) =
        MonochromaticImage.Builder(Icon.createWithResource(this, icon)).build()

    protected fun open(intent: Intent): PendingIntent = PendingIntent.getActivity(
        this, javaClass.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class PhoneBatteryComplication : PhoneComplication() {
    override fun data(type: ComplicationType) =
        NotWearableService.connectionManager?.phoneBattery?.value?.let { battery(type, it) }

    override fun getPreviewData(type: ComplicationType) = battery(type, PhoneBattery(82))

    private fun battery(type: ComplicationType, battery: PhoneBattery): ComplicationData? {
        val description = text(battery.description)
        val label = text("${battery.level}%")
        val icon = image(if (battery.isCharging) R.drawable.ic_phone_charging else R.drawable.ic_phone)
        val tap = open(Intent(this, FindPhoneActivity::class.java))
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(battery.level.toFloat(), 0f, 100f, description)
                .setText(label).setMonochromaticImage(icon).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(label, description)
                .setMonochromaticImage(icon).setTapAction(tap).build()
            else -> null
        }
    }
}

/** The emptier earbud's battery. A tap opens the noise controls. */
class BudsComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        val buds = BudsRemote.view.value.snapshot ?: return null
        return buds(type, listOfNotNull(buds.left, buds.right).minOrNull(), buds.name)
    }

    override fun getPreviewData(type: ComplicationType) = buds(type, 85, "Galaxy Buds")

    private fun buds(type: ComplicationType, level: Int?, name: String): ComplicationData? {
        val description = text(if (level == null) name else "$name, $level%")
        val label = text(level?.let { "$it%" } ?: "Buds")
        val icon = image(R.drawable.ic_buds)
        val tap = open(Intent(this, BudsActivity::class.java))
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder((level ?: 0).toFloat(), 0f, 100f, description)
                .setText(label).setMonochromaticImage(icon).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(label, description)
                .setMonochromaticImage(icon).setTapAction(tap).build()
            else -> null
        }
    }
}

/** The track on the iPhone. A tap opens the player. */
class NowPlayingComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        val media = NotWearableService.mediaManager?.state?.value
        return track(type, media?.title?.ifEmpty { null }, media?.artist?.ifEmpty { null })
    }

    override fun getPreviewData(type: ComplicationType) = track(type, "Song", "Artist")

    private fun track(type: ComplicationType, title: String?, artist: String?): ComplicationData? {
        val label = text(title ?: "Music")
        val icon = image(R.drawable.ic_music_note)
        val tap = open(Intent(this, MediaActivity::class.java))
        return when (type) {
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(label, label)
                .apply { if (artist != null) setTitle(text(artist)) }
                .setMonochromaticImage(icon).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(label, label)
                .setMonochromaticImage(icon).setTapAction(tap).build()
            else -> null
        }
    }
}

class StepsComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        if (!HealthRecorder.isEnabled(this)) return null
        return steps(type, HealthSummary.read(HealthStore.get(this)).steps, PhoneLink.stepGoal.value)
    }

    override fun getPreviewData(type: ComplicationType) = steps(type, 6240, 8000)

    private fun steps(type: ComplicationType, count: Int, goal: Int): ComplicationData? {
        val description = text("$count of $goal steps")
        val tap = open(Intent(this, MainActivity::class.java))
        // Five digits don't fit everywhere
        val short = text(if (count < 10_000) count.toString() else "%.1fk".format(count / 1000f))
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                count.coerceAtMost(goal).toFloat(), 0f, goal.toFloat(), description
            ).setText(short).setMonochromaticImage(image(R.drawable.ic_steps)).setTapAction(tap).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(short, description)
                .setMonochromaticImage(image(R.drawable.ic_steps)).setTapAction(tap).build()
            else -> null
        }
    }
}

class HeartRateComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        val latest = HealthStore.get(this).latestHeartRate() ?: return null
        // An old one says nothing about now
        if (System.currentTimeMillis() / 1000 - latest.start > 2 * 3600) return null
        return heart(type, latest.value.toInt())
    }

    override fun getPreviewData(type: ComplicationType) = heart(type, 68)

    private fun heart(type: ComplicationType, bpm: Int): ComplicationData? =
        if (type != ComplicationType.SHORT_TEXT) null
        else ShortTextComplicationData.Builder(text("$bpm"), text("Heart rate $bpm"))
            .setMonochromaticImage(image(R.drawable.ic_health))
            .setTapAction(open(Intent(this, MainActivity::class.java))).build()
}

class WeatherComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        val time = System.currentTimeMillis() / 1000
        val weather = PhoneLink.weather.value?.takeUnless { it.isOld(time) } ?: return null
        val (temperature, condition) = weather.now(time)
        return weather(type, temperature, condition, weather.high, weather.low)
    }

    override fun getPreviewData(type: ComplicationType) = weather(type, 24, Condition.SUNNY, 28, 19)

    private fun weather(
        type: ComplicationType, temperature: Int, condition: Condition, high: Int, low: Int
    ): ComplicationData? {
        val description = text("$temperature degrees, ${condition.title}")
        val tap = open(GlanceActivity.intent(this, calendar = false))
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text("$temperature°"), description)
                .setMonochromaticImage(image(condition.icon)).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text("$temperature° ${condition.title}"), description
            ).setTitle(text("H:$high° L:$low°")).setMonochromaticImage(image(condition.icon)).setTapAction(tap).build()
            else -> null
        }
    }
}

class NextEventComplication : PhoneComplication() {
    override fun data(type: ComplicationType): ComplicationData? {
        val agenda = PhoneLink.agenda.value ?: return null
        return event(type, agenda.next(System.currentTimeMillis() / 1000))
    }

    override fun getPreviewData(type: ComplicationType) =
        event(type, Agenda.Event("Lunch with Sam", "", System.currentTimeMillis() / 1000 + 3600, 0, false, 0))

    private fun event(type: ComplicationType, next: Agenda.Event?): ComplicationData? {
        val tap = open(GlanceActivity.intent(this, calendar = true))
        val time = next?.let { timeOfDay(this, it.start) } ?: ""
        val description = text(next?.let { "${it.title}, $time" } ?: "No upcoming events")
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text(time.ifEmpty { "Free" }), description)
                .setMonochromaticImage(image(R.drawable.ic_calendar)).setTapAction(tap).build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text(next?.title ?: "No upcoming events"), description
            ).apply { if (next != null) setTitle(text(time)) }
                .setMonochromaticImage(image(R.drawable.ic_calendar)).setTapAction(tap).build()
            else -> null
        }
    }
}
