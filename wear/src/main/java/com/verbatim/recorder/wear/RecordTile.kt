package com.verbatim.recorder.wear

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/** Watch tile: one tap to start recording; shows when the phone is recording. */
class RecordTile : TileService() {

    private fun text(value: String, size: Float, color: Int) = LayoutElementBuilders.Text.Builder()
        .setText(value)
        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).build())
        .build()

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val phone = PhoneLink.status.value
        val watchRecording = WearHub.state.value.status == WearStatus.RECORDING
        val launch = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(WearActivity::class.java.name)
                    .addKeyToExtraMapping(WearActivity.EXTRA_START, ActionBuilders.AndroidStringExtra.Builder().setValue("1").build())
                    .build()
            ).build()
        val button = LayoutElementBuilders.Box.Builder()
            .setWidth(dp(68f)).setHeight(dp(68f))
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(0xFFFF5A5F.toInt()))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(34f)).build())
                            .build()
                    )
                    .setClickable(ModifiersBuilders.Clickable.Builder().setId("record").setOnClick(launch).build())
                    .setSemantics(ModifiersBuilders.Semantics.Builder().setContentDescription("Start recording").build())
                    .build()
            )
            .addContent(text(if (watchRecording) "OPEN" else "REC", 14f, 0xFFFFFFFF.toInt()))
            .build()
        val status = when {
            watchRecording -> "Recording on watch"
            phone.status == "RECORDING" -> "Phone is recording"
            phone.status == "PAUSED" -> "Phone recording paused"
            else -> "Tap to record"
        }
        val column = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text("Verbatim", 15f, 0xFFECEDEF.toInt()))
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build())
            .addContent(button)
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build())
            .addContent(text(status, 12f, 0xFF9097A3.toInt()))
            .build()
        val root = LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand()).addContent(column).build()
        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion("1")
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build()
        )
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion("1").build())

    companion object {
        fun refresh(context: Context) {
            runCatching { TileService.getUpdater(context).requestUpdate(RecordTile::class.java) }
        }
    }
}
