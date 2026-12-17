package com.notwearable.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.notwearable.app.ui.screens.BudsScreen
import com.notwearable.app.ui.theme.NotWearableTheme

/** The earbuds' controls: from their tile, the watch face, the list of apps, or a watch button set to it. */
class BudsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NotWearableTheme { BudsScreen() } }
    }
}
