package com.notwearable.app.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.notwearable.app.medical.MedicalCardStore
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.theme.SystemColors
import com.notwearable.app.ui.theme.NotWearableTheme

class MedicalCardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val card by MedicalCardStore.fields.collectAsState()
            NotWearableTheme {
                WatchList("Medical Info", SystemColors.Pink) {
                    val fields = card
                    if (fields.isNullOrEmpty()) {
                        item { Footnote("Set up your medical card in Not Wearable on your iPhone.") }
                    } else {
                        for ((field, value) in fields) item {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colors.surface).padding(vertical = 8.dp, horizontal = 12.dp)
                            ) {
                                Text(field.title, style = MaterialTheme.typography.caption1, color = SystemColors.Pink)
                                Text(value, style = MaterialTheme.typography.body2)
                            }
                        }
                    }
                }
            }
        }
    }
}
