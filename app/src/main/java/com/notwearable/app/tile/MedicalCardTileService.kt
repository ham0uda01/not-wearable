package com.notwearable.app.tile

import android.content.Context
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.notwearable.app.R
import com.notwearable.app.medical.MedicalCardStore
import com.notwearable.app.ui.MedicalCardActivity

/** The launcher caches tile layouts, so the tile opens the card without putting its fields in a timeline. */
class MedicalCardTileService : GlanceTile() {
    companion object {
        fun requestUpdate(context: Context) = updateTile<MedicalCardTileService>(context)
    }

    override val icons = listOf(R.drawable.ic_health)

    override fun content(device: DeviceParameters, tapped: String): LayoutElement = column(
        icon(R.drawable.ic_health, 34f, PINK), space(8f),
        text("Medical Info", 18f, bold = true),
        text(if (MedicalCardStore.fields.value == null) "Set up on iPhone" else "Open card", 14f, GRAY),
        click = open(MedicalCardActivity::class.java, "medical")
    )
}
