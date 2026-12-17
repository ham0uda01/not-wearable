package com.notwearable.app.ui.screens

import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.navigation.composable
import com.notwearable.app.R
import com.notwearable.app.health.Breathing
import com.notwearable.app.health.Meal
import com.notwearable.app.health.WellKind
import com.notwearable.app.health.WellnessStore
import com.notwearable.app.settings.SettingsManager
import com.notwearable.app.ui.components.CapsuleButton
import com.notwearable.app.ui.components.CircleButton
import com.notwearable.app.ui.components.Footnote
import com.notwearable.app.ui.components.NavigationRow
import com.notwearable.app.ui.components.Platter
import com.notwearable.app.ui.components.Ring
import com.notwearable.app.ui.components.WatchList
import com.notwearable.app.ui.components.WatchScreen
import com.notwearable.app.ui.theme.NumberStyle
import com.notwearable.app.ui.theme.SystemColors
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos

/** Opened from the Health screen. */
const val WELLNESS_ROUTE = "wellness"
private const val WATER_ROUTE = "wellness/water"
private const val FOOD_ROUTE = "wellness/food"
internal const val BREATHE_ROUTE = "wellness/breathe"
private const val MOOD_ROUTE = "wellness/mood"

/** Water, food, breathing and mood: one list, and a screen for each. */
fun NavGraphBuilder.wellnessScreens(navController: NavController) {
    composable(WELLNESS_ROUTE) { WellnessHome { navController.navigate(it) } }
    composable(WATER_ROUTE) { WaterScreen() }
    composable(FOOD_ROUTE) { FoodScreen() }
    composable(BREATHE_ROUTE) { BreathingScreen() }
    composable(MOOD_ROUTE) { MoodScreen() }
}

/** Changes when something is logged and when a new day starts, so totals are read again. */
@Composable
private fun rememberChanges(store: WellnessStore): Int {
    val revision by store.revision.collectAsState()
    var days by remember { mutableIntStateOf(0) }
    LaunchedEffect(days) {
        val now = System.currentTimeMillis() / 1000
        delay((store.today(now).end - now) * 1000 + 1000)
        days++
    }
    return revision + days * 1_000_000
}

private fun kcalText(kcal: Int) = String.format(Locale.US, "%,d", kcal)

private fun minutes(seconds: Int) = if (seconds < 60) "$seconds s" else "${(seconds + 30) / 60} min"

@Composable
private fun WellnessHome(open: (String) -> Unit) {
    val store = WellnessStore.get(LocalContext.current)
    val changes = rememberChanges(store)
    val units = store.units
    val water = remember(changes) { store.total(WellKind.WATER) }
    val food = remember(changes) { store.total(WellKind.FOOD) }
    val breath = remember(changes) { store.total(WellKind.BREATH) }
    WatchList("Wellness", SystemColors.Teal) {
        item {
            NavigationRow(
                "Water", R.drawable.ic_water, SystemColors.Teal,
                "${units.format(water)} of ${units.format(store.waterGoal())}"
            ) { open(WATER_ROUTE) }
        }
        item {
            NavigationRow(
                "Food", R.drawable.ic_food, SystemColors.Orange, "${kcalText(food)} of ${kcalText(store.kcalGoal())} kcal"
            ) { open(FOOD_ROUTE) }
        }
        item {
            NavigationRow(
                "Breathing", R.drawable.ic_yoga, SystemColors.Indigo,
                if (breath > 0) "${minutes(breath)} today" else "A minute to slow down"
            ) { open(BREATHE_ROUTE) }
        }
        item {
            NavigationRow("Mood", R.drawable.ic_health, SystemColors.Indigo, "Check in") { open(MOOD_ROUTE) }
        }
    }
}

/** A value with a button on each side to change it. */
@Composable
internal fun Stepper(title: String, value: String, color: Color, onLess: () -> Unit, onMore: () -> Unit) = Platter {
    Text(title, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        CircleButton(R.drawable.ic_remove, "Less", color, size = 38.dp, onClick = onLess)
        Text(
            value, style = NumberStyle.copy(fontSize = 15.sp), textAlign = TextAlign.Center, maxLines = 1,
            modifier = Modifier.weight(1f).padding(horizontal = 2.dp)
        )
        CircleButton(R.drawable.ic_add, "More", color, size = 38.dp, onClick = onMore)
    }
}

/** What has been had today and the target, as a ring. */
@Composable
private fun TotalRing(
    progress: Float, color: Color, icon: Int, number: String, caption: String
) = Ring(progress, color, Modifier.padding(top = 4.dp, bottom = 6.dp).size(124.dp), 15.dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = color)
        Text(number, style = NumberStyle.copy(fontSize = 23.sp), maxLines = 1)
        Text(
            caption, style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant,
            maxLines = 1
        )
    }
}

// --- Water -----------------------------------------------------------------------------------

@Composable
private fun WaterScreen() {
    val store = WellnessStore.get(LocalContext.current)
    val changes = rememberChanges(store)
    val units = store.units
    val total = remember(changes) { store.total(WellKind.WATER) }
    val last = remember(changes) { store.entries(WellKind.WATER).maxByOrNull { it.id } }
    val goal = store.waterGoal()
    val cup = store.cup()
    WatchList(null, SystemColors.Teal) {
        item {
            TotalRing(
                total.toFloat() / goal, SystemColors.Teal, R.drawable.ic_water, units.number(total),
                if (total >= goal) "Goal reached" else "of ${units.format(goal)}"
            )
        }
        item {
            CapsuleButton("Add ${units.format(cup)}", SystemColors.Teal, R.drawable.ic_add) { store.addWater() }
        }
        if (last != null) item {
            CapsuleButton("Undo ${units.format(last.value)}", null) { store.undo(WellKind.WATER) }
        }
        item {
            Stepper(
                "Glass", units.format(cup), SystemColors.Teal,
                { store.setCup(units.nextCup(cup, -1)) }, { store.setCup(units.nextCup(cup, 1)) }
            )
        }
        item {
            Stepper(
                "Daily target", units.format(goal), SystemColors.Teal,
                { store.setWaterGoal(goal - units.goalStep) }, { store.setWaterGoal(goal + units.goalStep) }
            )
        }
        item { Footnote("Saved to Health on your iPhone when it is near.") }
    }
}

// --- Food ------------------------------------------------------------------------------------

@Composable
private fun FoodScreen() {
    val store = WellnessStore.get(LocalContext.current)
    val changes = rememberChanges(store)
    val entries = remember(changes) { store.entries(WellKind.FOOD) }
    val total = entries.sumOf { it.value }
    val goal = store.kcalGoal()
    var meal by remember { mutableStateOf(Meal.at(java.time.LocalTime.now().hour)) }
    var kcal by remember(meal) { mutableIntStateOf(store.kcal(meal)) }
    val last = entries.maxByOrNull { it.id }
    WatchList(null, SystemColors.Orange) {
        item {
            TotalRing(
                total.toFloat() / goal, SystemColors.Orange, R.drawable.ic_food, kcalText(total),
                if (total >= goal) "Target reached" else "of ${kcalText(goal)} kcal"
            )
        }
        item {
            Stepper(
                "Meal", meal.title, SystemColors.Orange,
                { meal = Meal.entries[(meal.ordinal + Meal.entries.size - 1) % Meal.entries.size] },
                { meal = Meal.entries[(meal.ordinal + 1) % Meal.entries.size] }
            )
        }
        item {
            Stepper(
                "Calories", "${kcalText(kcal)} kcal", SystemColors.Orange,
                { kcal = (kcal - 50).coerceAtLeast(50) }, { kcal = (kcal + 50).coerceAtMost(3000) }
            )
        }
        item { CapsuleButton("Add ${meal.title}", SystemColors.Orange, R.drawable.ic_add) { store.addFood(meal, kcal) } }
        if (last != null) item {
            CapsuleButton("Undo ${last.meal?.title ?: "Food"} ${kcalText(last.value)}", null) {
                store.undo(WellKind.FOOD)
            }
        }
        item {
            Stepper(
                "Daily target", "${kcalText(goal)} kcal", SystemColors.Orange,
                { store.setKcalGoal(goal - 100) }, { store.setKcalGoal(goal + 100) }
            )
        }
        if (entries.isNotEmpty()) item {
            Footnote(
                Meal.entries.mapNotNull { m ->
                    entries.filter { it.meal == m }.sumOf { it.value }.takeIf { it > 0 }?.let { "${m.title} ${kcalText(it)}" }
                }.joinToString(" · ")
            )
        }
    }
}

// --- Breathing -------------------------------------------------------------------------------

@Composable
private fun BreathingScreen() {
    val store = WellnessStore.get(LocalContext.current)
    val changes = rememberChanges(store)
    var cycles by remember { mutableIntStateOf(store.cycles()) }
    var running by remember { mutableStateOf<Long?>(null) }
    var finished by remember { mutableStateOf<Int?>(null) }
    val today = remember(changes) { store.total(WellKind.BREATH) }
    val pattern = Breathing(cycles)
    val startedAt = running
    if (startedAt != null) {
        BreathingSession(pattern) { elapsedMs ->
            val seconds = pattern.seconds(elapsedMs)
            store.addBreathing(seconds, startedAt)
            finished = seconds
            running = null
        }
        return
    }
    WatchList("Breathe", SystemColors.Indigo) {
        item {
            Stepper(
                "Breaths", cycles.toString(), SystemColors.Indigo,
                { cycles = (cycles - 1).coerceAtLeast(Breathing.MIN_CYCLES); store.setCycles(cycles) },
                { cycles = (cycles + 1).coerceAtMost(Breathing.MAX_CYCLES); store.setCycles(cycles) }
            )
        }
        item { Footnote("About ${minutes(pattern.cycleSeconds * cycles)}. In for ${pattern.inhale} s, out for ${pattern.exhale} s.") }
        item {
            CapsuleButton("Start", SystemColors.Indigo, R.drawable.ic_play) {
                finished = null
                running = System.currentTimeMillis() / 1000
            }
        }
        finished?.let { seconds ->
            item { Footnote(if (seconds > 0) "Well done. ${minutes(seconds)} saved." else "Stopped before a full breath.") }
        }
        if (today > 0) item { Footnote("Today: ${minutes(today)}") }
    }
}

/**
 * The exercise itself: a circle that grows as you breathe in and shrinks as you breathe out, with
 * a light tap at the start of each. It ends when it's done, on Stop, and when the screen is left
 * or the app goes out of sight; the screen stays on only until then.
 */
@Composable
private fun BreathingSession(pattern: Breathing, onEnd: (elapsedMs: Long) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current
    val started = remember { SystemClock.elapsedRealtime() }
    val haptics = remember { BreathingHaptics(context) }
    val latestEnd by rememberUpdatedState(onEnd)
    val isEnded = remember { AtomicBoolean(false) }
    var moment by remember { mutableStateOf(pattern.at(0)) }

    fun end() {
        if (isEnded.compareAndSet(false, true)) latestEnd(SystemClock.elapsedRealtime() - started)
    }

    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) end() }
        lifecycle.lifecycle.addObserver(observer)
        onDispose {
            lifecycle.lifecycle.removeObserver(observer)
            haptics.cancel()
            // Leaving the screen ends it too
            end()
        }
    }
    LaunchedEffect(Unit) {
        var last: Breathing.Phase? = null
        while (true) {
            val now = pattern.at(SystemClock.elapsedRealtime() - started)
            if (now.phase != last) {
                last = now.phase
                when (now.phase) {
                    Breathing.Phase.IN -> haptics.inhale()
                    Breathing.Phase.OUT -> haptics.exhale()
                    Breathing.Phase.DONE -> haptics.done()
                }
            }
            moment = now
            if (now.phase == Breathing.Phase.DONE) {
                delay(400)
                end()
                return@LaunchedEffect
            }
            delay(40)
        }
    }

    WatchScreen(SystemColors.Indigo) {
        // 0.4 is where the circle starts and ends: slow at both ends, like a breath
        val scale = when (moment.phase) {
            Breathing.Phase.IN -> 0.4f + 0.6f * ease(moment.progress)
            Breathing.Phase.OUT -> 1f - 0.6f * ease(moment.progress)
            Breathing.Phase.DONE -> 0.4f
        }
        Canvas(Modifier.size(150.dp)) {
            val radius = size.minDimension / 2 * scale
            drawCircle(SystemColors.Indigo.copy(alpha = 0.35f), radius)
            drawCircle(SystemColors.Indigo, radius, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when (moment.phase) {
                    Breathing.Phase.IN -> "Breathe in"
                    Breathing.Phase.OUT -> "Breathe out"
                    Breathing.Phase.DONE -> "Done"
                },
                style = MaterialTheme.typography.title3, textAlign = TextAlign.Center
            )
            if (moment.phase != Breathing.Phase.DONE) Text(
                "${moment.cycle} of ${pattern.cycles}", style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant
            )
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) {
            CircleButton(R.drawable.ic_close, "Stop", size = 36.dp) { end() }
        }
    }
}

/** Slow at both ends. */
private fun ease(progress: Float): Float = (0.5 - 0.5 * cos(PI * progress.coerceIn(0f, 1f))).toFloat()

/** Gentle taps: one when breathing in, two when breathing out, a longer one at the end. */
private class BreathingHaptics(context: android.content.Context) {
    private val vibrator: Vibrator? =
        if (SettingsManager(context).isVibrationEnabled) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else null

    private fun play(timings: LongArray, amplitudes: IntArray) {
        vibrator?.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    fun inhale() = play(longArrayOf(0, 40), intArrayOf(0, 60))
    fun exhale() = play(longArrayOf(0, 30, 120, 30), intArrayOf(0, 40, 0, 40))
    fun done() = play(longArrayOf(0, 80, 150, 80), intArrayOf(0, 110, 0, 110))
    fun cancel() = vibrator?.cancel() ?: Unit
}
