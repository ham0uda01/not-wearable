package com.notwearable.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.notwearable.app.ui.screens.CalendarScreen
import com.notwearable.app.ui.screens.WeatherScreen
import com.notwearable.app.ui.theme.NotWearableTheme

/** Opened by the tile and the watch face: the weather, or what's next in the calendar. */
class GlanceActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CALENDAR = "calendar"
        fun intent(context: Context, calendar: Boolean): Intent =
            Intent(context, GlanceActivity::class.java).putExtra(EXTRA_CALENDAR, calendar)
                // Distinct actions, or the two would share one pending intent
                .setAction(if (calendar) "calendar" else "weather").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val calendar = intent.getBooleanExtra(EXTRA_CALENDAR, false)
        setContent {
            NotWearableTheme {
                if (calendar) CalendarScreen() else WeatherScreen()
            }
        }
    }
}
