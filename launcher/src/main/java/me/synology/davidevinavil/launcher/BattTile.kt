package me.synology.davidevinavil.launcher

import android.graphics.Bitmap
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders as L
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream

/** Scheda batteria: ore dall'ultima ricarica, livello e grafico delle ultime 24 ore. */
class BattTile : TileService() {
    private fun <T> now(block: () -> T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c -> try { c.set(block()) } catch (e: Exception) { c.setException(e) }; "batt" }

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = now {
        Batt.schedule(this)
        val s = Batt.sample(this)
        val list = Batt.all(this)
        val k = req.deviceConfiguration.screenWidthDp.let { if (it > 0) it else 227 } / 227f
        val off = Batt.off(this)
        val (cap, big) = when {
            s?.plug == true -> "" to "in carica"
            off > 0 -> "dall'ultima ricarica" to Batt.dur(System.currentTimeMillis() - off)
            else -> "dall'ultima ricarica" to "—"
        }
        fun txt(t: String, size: Float, color: Int, bold: Boolean = false) = L.Text.Builder().setText(t).setFontStyle(
            L.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).setWeight(if (bold) L.FONT_WEIGHT_MEDIUM else L.FONT_WEIGHT_NORMAL).build()).build()
        fun gap(h: Float) = L.Spacer.Builder().setHeight(dp(h * k)).setWidth(dp(1f)).build()
        val col = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        if (cap.isNotEmpty()) col.addContent(txt(cap, 12f, 0xFFAAAAAA.toInt()))
        col.addContent(txt(big, 24f, 0xFFFFFFFF.toInt(), true))
            .addContent(txt(s?.let { "${it.lvl}%" } ?: "", 14f, 0xFF4CC38A.toInt()))
            .addContent(gap(8f))
            .addContent(L.Image.Builder().setResourceId("g").setWidth(dp(W * k)).setHeight(dp(H * k)).build())
            .addContent(gap(2f))
            .addContent(L.Row.Builder().setWidth(dp(W * k))
                .addContent(txt("-24 h", 11f, 0xFF777777.toInt()))
                .addContent(L.Spacer.Builder().setWidth(expand()).setHeight(dp(1f)).build())
                .addContent(txt("ora", 11f, 0xFF777777.toInt())).build())
        val root = L.Box.Builder().setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
            .addContent(col.build()).build()
        TileBuilders.Tile.Builder().setResourcesVersion((list.lastOrNull()?.t ?: 0L).toString())
            .setFreshnessIntervalMillis(15 * 60_000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root)).build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> = now {
        val px = resources.displayMetrics.density
        val k = (req.deviceConfiguration.screenWidthDp.let { if (it > 0) it else 227 }) / 227f
        val w = (W * k * px).toInt(); val h = (H * k * px).toInt()
        val bmp = Batt.chart(Batt.all(this), w, h)
        val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        ResourceBuilders.Resources.Builder().setVersion(req.version)
            .addIdToImageMapping("g", ResourceBuilders.ImageResource.Builder().setInlineResource(
                ResourceBuilders.InlineImageResource.Builder().setData(png).setWidthPx(w).setHeightPx(h).setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED).build()).build())
            .build()
    }

    @Deprecated("Deprecated in Java")
    override fun onTileAddEvent(e: EventBuilders.TileAddEvent) { Batt.schedule(this) }

    private companion object { const val W = 150f; const val H = 62f }
}
