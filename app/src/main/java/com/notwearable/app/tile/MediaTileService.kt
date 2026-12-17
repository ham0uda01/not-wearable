package com.notwearable.app.tile

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.notwearable.app.R
import com.notwearable.app.ams.AmsConstants
import com.notwearable.app.ams.AmsMediaManager
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.service.NotWearableService
import com.notwearable.app.ui.MediaActivity
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * What the iPhone is playing, with previous / play / next and the volume (the bezel only works
 * in the full player; tiles only take taps).
 */
class MediaTileService : GlanceTile() {
    companion object {
        private const val PREVIOUS = "previous"
        private const val PLAY_PAUSE = "play_pause"
        private const val NEXT = "next"
        private const val VOLUME_DOWN = "volume_down"
        private const val VOLUME_UP = "volume_up"

        /** Tile refreshes can report the last tap again, so every noise button works once. */
        private val noiseTap = AtomicReference<String?>()
        /** Smaller screens have no room for a fourth row. */
        private const val ROOM_FOR_BUDS = 200

        /** iOS changes the volume in 16 steps. */
        private const val VOLUME_STEP = 1f / 16

        /** Ask the system to re-render the tile, e.g. when the track or play state changes. */
        fun requestUpdate(context: Context) = updateTile<MediaTileService>(context)
    }

    override val icons = listOf(
        R.drawable.ic_play, R.drawable.ic_pause, R.drawable.ic_skip_previous, R.drawable.ic_skip_next,
        R.drawable.ic_volume_down, R.drawable.ic_volume_up, R.drawable.ic_music_note
    )

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val media = NotWearableService.mediaManager
        var state = media?.state?.value ?: AmsMediaManager.MediaState()

        // Nothing known yet: ask the phone again (iOS only sends changes); the tile is
        // refreshed when the answer arrives
        if (state.available && !state.hasPlayer) media?.refresh()

        // Shows the new state right away; iOS confirms it a moment later
        when (tapped) {
            PREVIOUS -> media?.previousTrack()
            NEXT -> media?.nextTrack()
            PLAY_PAUSE -> {
                media?.togglePlayPause()
                state = state.copy(isPlaying = !state.isPlaying)
            }
            VOLUME_DOWN -> {
                media?.volumeDown()
                state = state.copy(volume = state.volume?.let { (it - VOLUME_STEP).coerceAtLeast(0f) })
            }
            VOLUME_UP -> {
                media?.volumeUp()
                state = state.copy(volume = state.volume?.let { (it + VOLUME_STEP).coerceAtMost(1f) })
            }
        }
        val noise = noise(tapped).takeIf { device.screenHeightDp >= ROOM_FOR_BUDS }
        val player = open(MediaActivity::class.java, "open")
        return if (state.hasPlayer) controls(state, player, noise) else column(
            icon(R.drawable.ic_music_note, 34f, PINK), space(5f),
            text(if (state.available) "Not Playing" else "Not Connected", 19f, bold = true),
            text(if (state.available) "Start something on your iPhone" else "Open Not Wearable to connect", 13f, GRAY, lines = 2),
            click = player
        )
    }

    private fun controls(
        state: AmsMediaManager.MediaState, player: androidx.wear.protolayout.ModifiersBuilders.Clickable,
        noise: LayoutElement?
    ): LayoutElement {
        // Until iOS says which commands the player supports, offer them all
        fun supported(command: Byte) = state.supportedCommands.isEmpty() || state.supports(command)
        fun button(id: String, @DrawableRes icon: Int, label: String, size: Float, command: Byte?) = circle(
            icon(icon, size * 0.5f, if (command == null || supported(command)) WHITE else GRAY),
            size, PLATTER, reload(id), label
        )
        // The Buds' button is a fourth row, so the others give it some room
        val (middle, side, volume) = if (noise == null) listOf(58f, 44f, 34f) else listOf(52f, 42f, 32f)
        val gap = if (noise == null) 7f else 4f
        return column(
            column(
                text(state.title.ifEmpty { state.playerName }, 16f, bold = true),
                text(state.artist.ifEmpty { if (state.title.isEmpty()) " " else state.playerName }, 13f, GRAY),
                click = player
            ),
            space(gap + 1f),
            row(
                button(PREVIOUS, R.drawable.ic_skip_previous, "Previous", side, AmsConstants.COMMAND_PREVIOUS_TRACK),
                space(7f),
                button(
                    PLAY_PAUSE, if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    if (state.isPlaying) "Pause" else "Play", middle, null
                ),
                space(7f),
                button(NEXT, R.drawable.ic_skip_next, "Next", side, AmsConstants.COMMAND_NEXT_TRACK)
            ),
            space(gap),
            row(
                button(VOLUME_DOWN, R.drawable.ic_volume_down, "Volume down", volume, AmsConstants.COMMAND_VOLUME_DOWN),
                space(8f), text(state.volume?.let { "${(it * 100).roundToInt()}%" } ?: "Vol", 13f, GRAY), space(8f),
                button(VOLUME_UP, R.drawable.ic_volume_up, "Volume up", volume, AmsConstants.COMMAND_VOLUME_UP)
            ),
            *listOfNotNull(noise?.let { space(5f) }, noise).toTypedArray()
        )
    }

    /** The Buds' noise control: shows the mode, and a tap goes on to the next one. */
    private fun noise(tapped: String): LayoutElement? {
        if (tapped.isNotEmpty() && noiseTap.compareAndSet(tapped, null)) BudsRemote.nextMode()
        val remote = BudsRemote.view.value
        val buds = remote.snapshot ?: return null
        if (!remote.canSend && remote.pending == null) return null
        val tap = UUID.randomUUID().toString()
        noiseTap.set(tap.takeIf { remote.canSend })
        val label = if (remote.pending != null) "Sending…" else "Buds · ${buds.mode?.tileTitle ?: "Noise"}"
        return card(text(label, 12f, bold = true), reload(tap), color = PLATTER, corner = 50f)
    }
}
