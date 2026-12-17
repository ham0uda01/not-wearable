package com.notwearable.app.phone

import android.content.Context
import com.notwearable.app.health.HealthAlertConfig
import com.notwearable.app.health.HealthAlertSettings
import com.notwearable.app.health.HealthMeasurementSettings
import com.notwearable.app.health.HealthRecorder
import com.notwearable.app.health.HeartRateService
import com.notwearable.app.notification.NotificationSounds
import com.notwearable.app.notification.NotificationSpeech
import com.notwearable.app.notification.VibrationPattern
import com.notwearable.app.settings.SettingsManager
import org.json.JSONArray
import org.json.JSONObject

/** Sparse edits preserve fields the phone didn't touch. Values are read back from the watch. */
object WatchOptions {
    const val ASK = "watchOptions?"
    const val SET = "watchOption"
    const val STATE = "watchOptions"

    fun fill(context: Context, json: JSONObject) {
        val settings = SettingsManager(context)
        val speech = NotificationSpeech.settings(context)
        val measurement = HealthMeasurementSettings.state.value
        json.put("health", health(HealthAlertSettings.current(context)))
            .put("measurement", JSONObject()
                .put("mode", measurement.mode.code)
                .put("stepsDistance", measurement.stepsDistance)
                .put("floors", measurement.floors)
                .put("heartRate", measurement.heartRate)
                .put("sleep", measurement.sleep)
                .put("status", when {
                    !HealthRecorder.isEnabled(context) -> "Turn on Record Health to use these settings."
                    !measurement.heartRate -> null
                    measurement.usesSensor -> HeartRateService.status.value
                    else -> null
                }))
            .put("leftBehind", settings.leftBehindMode.code)
            .put("vibration", settings.isVibrationEnabled)
            .put("pattern", settings.currentVibrationPattern.code)
            .put("callPattern", settings.currentCallPattern.code)
            .put("tone", settings.notificationTone)
            .put("tones", JSONArray().apply {
                for (tone in NotificationSounds.choices(context)) put(JSONArray().put(tone.id).put(tone.title))
            })
            .put("speech", JSONObject().put("on", speech.on).put("headphones", speech.headphonesOnly)
                .put("language", speech.language).put("speed", speech.speed).put("apps", JSONArray(speech.apps)))
    }

    internal fun health(config: HealthAlertConfig): JSONObject = JSONObject()
        .put("heartRate", config.heartRate).put("high", config.high).put("low", config.low ?: 0)
        .put("move", config.move).put("from", config.moveFrom).put("to", config.moveTo)
        .put("days", config.moveDays).put("workout", config.workout)

    internal fun editHealth(config: HealthAlertConfig, field: String, value: Any?): HealthAlertConfig? = when (field) {
        "heartRate" -> (value as? Boolean)?.let { config.copy(heartRate = it) }
        "high" -> (value as? Int)?.takeIf { it in HealthAlertSettings.HIGH_CHOICES }?.let { config.copy(high = it) }
        "low" -> (value as? Int)?.takeIf { it == 0 || it in HealthAlertSettings.LOW_CHOICES }
            ?.let { config.copy(low = it.takeUnless { n -> n == 0 }) }
        "move" -> (value as? Boolean)?.let { config.copy(move = it) }
        "from" -> (value as? Int)?.takeIf { it in 0..23 }?.let { config.copy(moveFrom = it) }
        "to" -> (value as? Int)?.takeIf { it in 0..23 }?.let { config.copy(moveTo = it) }
        "days" -> (value as? Int)?.takeIf { it in 0..127 }?.let { config.copy(moveDays = it) }
        "workout" -> (value as? Boolean)?.let { config.copy(workout = it) }
        else -> null
    }

    fun apply(context: Context, json: JSONObject) {
        val field = json.opt("field") as? String ?: return
        val value = json.opt("value")
        val settings = SettingsManager(context)
        when (json.opt("group")) {
            "health" -> HealthAlertSettings.update(context) { editHealth(it, field, value) ?: it }
            "measurement" -> HealthMeasurementSettings.edit(context, field, value)
            "speech" -> NotificationSpeech.edit(context, field, value, json.opt("app") as? String)
            "advanced" -> if (field == "leftBehind") {
                SettingsManager.LeftBehindMode.of(value as? String)?.let(settings::setLeftBehindMode)
            }
            "sound" -> when (field) {
                "vibration" -> (value as? Boolean)?.let(settings::setVibrationEnabled)
                "pattern", "callPattern" -> VibrationPattern.ofOrNull(value as? String)?.let {
                    if (field == "pattern") settings.setVibrationPattern(it) else settings.setCallPattern(it)
                    com.notwearable.app.notification.VibrationPreview.play(context, it)
                }
                "tone" -> (value as? String)?.let(settings::setNotificationTone)
            }
        }
    }
}
