package com.notwearable.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.notwearable.app.R
import com.notwearable.app.settings.DisplaySetting
import com.notwearable.app.settings.WatchDisplay
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.SectionHeader
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors

/** Settings → Display and Buttons: the way to each of the watch's own settings. */
@Composable
internal fun DisplaySettings(title: String) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf<DisplaySetting?>(null) }
    WatchList(title) {
        DisplaySetting.entries.filter { it.legacy }.forEach { setting ->
            item {
                NavigationRow(setting.title, R.drawable.ic_settings, SystemColors.Blue, WatchDisplay.UNKNOWN_STATE) {
                    failed = if (WatchDisplay.open(context, setting)) null else setting
                }
            }
            item {
                Footnote(if (failed == setting) "Couldn't open it. Go to ${setting.where}." else setting.where)
            }
        }
        item { SectionHeader("Button Shortcuts") }
        item {
            Footnote(
                "Where the watch lets you pick an app for a button, you can choose Find iPhone, " +
                    "Camera Remote, Music Control, Rest Timer or Workout."
            )
        }
    }
}
