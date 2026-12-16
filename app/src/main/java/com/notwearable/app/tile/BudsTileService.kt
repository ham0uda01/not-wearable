package com.notwearable.app.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.notwearable.app.phone.BudsMessage
import com.notwearable.app.phone.BudsRemote
import com.notwearable.app.ui.GlanceActivity
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Battery and noise controls for the iPhone's selected earbuds. */
class BudsTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<BudsTileService>(context)

        // Tile refreshes can report the last click again. Each rendered set of buttons is single-use.
        private val buttons = AtomicReference<Buttons?>()
    }

    private data class Buttons(val phoneSession: Long, val session: String, val ids: Map<String, BudsMessage.Mode>)

    override val icons = emptyList<Int>()

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val previous = buttons.getAndSet(null)
        previous?.ids?.get(tapped)?.let { mode ->
            BudsRemote.request(previous.phoneSession, previous.session, BudsMessage.Change.Mode(mode.code))
        }

        val remote = BudsRemote.view.value
        val buds = remote.snapshot
        if (buds == null) return column(
            text("Galaxy Buds", 18f, bold = true), space(4f), text(remote.status, 13f, GRAY)
        )

        val page = open(GlanceActivity::class.java, "open_buds", GlanceActivity.EXTRA_BUDS to ActionBuilders.booleanExtra(true))
        val taps = if (remote.canSend) buds.modes.associateBy { UUID.randomUUID().toString() } else emptyMap()
        if (taps.isNotEmpty()) buttons.set(Buttons(remote.phoneSession, buds.session, taps))

        fun reading(value: Int?) = value?.let { "$it%" } ?: "–"
        val rows = buds.modes.chunked(2).map { modes ->
            val elements = modes.map { mode ->
                val click = taps.entries.firstOrNull { it.value == mode }?.key?.let { reload(it) } ?: page
                capsule(mode.tileTitle, if (mode == buds.mode) dark(BLUE) else PLATTER, click)
            }
            if (elements.size == 1) row(elements[0]) else row(elements[0], space(4f), elements[1])
        }
        val note = when {
            !remote.phoneConnected || !remote.fresh || !buds.connected -> remote.status
            remote.feedback != null -> remote.feedback
            buds.mode != null -> "Last sent · ${buds.mode.tileTitle}"
            else -> remote.status
        }
        return column(
            column(
                text(buds.name, 16f, bold = true),
                text("L ${reading(buds.left)}   R ${reading(buds.right)}   Case ${reading(buds.caseLevel)}", 13f),
                text(note, 12f, GRAY), click = page
            ),
            *rows.flatMap { listOf(space(4f), it) }.toTypedArray()
        )
    }
}
