package com.notwearable.app.notification

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator

/** Buzzes the watch once with a pattern, so it can be tried before it's chosen. */
object VibrationPreview {
    fun play(context: Context, pattern: VibrationPattern) {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(VibrationEffect.createWaveform(pattern.timings, -1))
    }
}
