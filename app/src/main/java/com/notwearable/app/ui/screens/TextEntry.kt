package com.notwearable.app.ui.screens

import android.app.Activity
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

private const val INPUT_ACTION = "android.support.wearable.input.action.REMOTE_INPUT"
private const val INPUT_EXTRA = "android.support.wearable.input.extra.REMOTE_INPUTS"
private const val INPUT_KEY = "entry"

/**
 * The watch's own input, with voice and keyboard, as for replies; plain dictation if it has
 * none. Returns what opens it; [onText] gets what was said or typed, never an empty string.
 */
@Composable
internal fun rememberTextEntry(label: String, onText: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latest by rememberUpdatedState(onText)
    fun deliver(text: CharSequence?) {
        val words = text?.toString()?.trim().orEmpty()
        if (words.isNotEmpty()) latest(words)
    }
    val keyboard = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            deliver(result.data?.let { RemoteInput.getResultsFromIntent(it)?.getCharSequence(INPUT_KEY) })
        }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            deliver(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
        }
    }
    return {
        try {
            val input = RemoteInput.Builder(INPUT_KEY).setLabel(label).build()
            keyboard.launch(Intent(INPUT_ACTION).putExtra(INPUT_EXTRA, arrayOf(input)))
        } catch (_: ActivityNotFoundException) {
            runCatching {
                speech.launch(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, label)
                )
            }.onFailure { Toast.makeText(context, "This watch has no keyboard or dictation.", Toast.LENGTH_LONG).show() }
        }
    }
}
