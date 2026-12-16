package com.notwearable.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.notwearable.app.health.HealthAlertRunner
import com.notwearable.app.ui.screens.LiveWorkoutScreen
import com.notwearable.app.ui.screens.ReadyScreen
import com.notwearable.app.ui.screens.RunPlanScreen
import com.notwearable.app.ui.screens.WorkoutListScreen
import com.notwearable.app.ui.screens.WorkoutSummaryScreen
import com.notwearable.app.ui.theme.NotWearableTheme
import com.notwearable.app.workout.Sport
import com.notwearable.app.workout.WorkoutRecorder
import com.notwearable.app.workout.WorkoutRecorder.Phase
import com.notwearable.app.workout.WorkoutService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The "Workout" launcher icon: choose, record, and look back. */
class WorkoutActivity : ComponentActivity() {

    private companion object {
        /** Warming up has to be switched off even when this screen is already gone. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    /** The sport a "Start recording?" alert asked for, until the screen has gone to it. */
    private val requested = mutableStateOf<Sport?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeRequest(intent)
        setContent { NotWearableTheme { Workouts(::keepScreenOn, requested) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeRequest(intent)
    }

    private fun takeRequest(intent: Intent) {
        if (!intent.hasExtra(HealthAlertRunner.EXTRA_SPORT)) return
        requested.value = Sport.of(intent.getIntExtra(HealthAlertRunner.EXTRA_SPORT, Sport.OTHER.code))
        intent.removeExtra(HealthAlertRunner.EXTRA_SPORT)
    }

    override fun onStop() {
        super.onStop()
        val app = applicationContext
        scope.launch { WorkoutRecorder.cancel(app) }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
private fun Workouts(keepScreenOn: (Boolean) -> Unit, requested: MutableState<Sport?>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by WorkoutRecorder.live.collectAsState()
    val finished by WorkoutRecorder.finished.collectAsState()
    var chosen by remember { mutableStateOf<Sport?>(null) }
    var shown by remember { mutableStateOf<Long?>(null) }
    var showsPlan by remember { mutableStateOf(false) }
    // Whether the sport was chosen for the running plan's next session
    var planned by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(finished) {
        finished?.let {
            shown = it
            chosen = null
        }
    }
    // Waiting for GPS takes a while; a running workout is on the watch face instead
    LaunchedEffect(live.phase) { keepScreenOn(live.phase == Phase.PREPARING) }
    LaunchedEffect(live.problem) { if (live.problem != null) chosen = null }
    // Sent here by "Start recording?": the ready screen of that sport, never an automatic start
    val wanted = requested.value
    LaunchedEffect(wanted) {
        if (wanted == null) return@LaunchedEffect
        requested.value = null
        if (!live.isRunning && live.phase != Phase.ENDING) {
            val missing = WorkoutRecorder.missingPermissions(context)
            if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
            chosen = wanted
        }
    }

    val sport = chosen
    val workout = shown
    when {
        live.isRunning || live.phase == Phase.ENDING -> LiveWorkoutScreen(
            live,
            onPause = { scope.launch { WorkoutRecorder.pause() } },
            onResume = { scope.launch { WorkoutRecorder.resume() } },
            onEnd = { WorkoutService.finish(context) }
        )
        sport != null -> {
            fun leave() {
                chosen = null
                scope.launch { WorkoutRecorder.cancel(context) }
            }
            // Also runs when coming back from the permission questions
            LifecycleResumeEffect(sport) {
                scope.launch { WorkoutRecorder.prepare(context, sport) }
                onPauseOrDispose { }
            }
            BackHandler { leave() }
            ReadyScreen(
                live, sport,
                needsPermission = WorkoutRecorder.missingPermissions(context).isNotEmpty(),
                onStart = { WorkoutService.start(context, sport, planned) },
                onBack = ::leave
            )
        }
        workout != null -> {
            BackHandler { shown = null }
            WorkoutSummaryScreen(workout) { shown = null }
        }
        else -> {
            fun choose(picked: Sport, forPlan: Boolean) {
                val missing = WorkoutRecorder.missingPermissions(context)
                if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
                planned = forPlan
                showsPlan = false
                chosen = picked
            }
            if (showsPlan) {
                BackHandler { showsPlan = false }
                RunPlanScreen(onStart = { choose(it, true) }, onClose = { showsPlan = false })
            } else WorkoutListScreen(
                problem = live.problem,
                onStart = { choose(it, false) },
                onOpen = { shown = it },
                onPlan = { showsPlan = true }
            )
        }
    }
}
