package me.synology.davidevinavil.launcher

import android.graphics.Bitmap
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders as L
import androidx.wear.protolayout.ModifiersBuilders as M
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.EventBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream

/**
 * La scheda: sei icone in cerchio, un tocco apre l'app. Non ha dati da
 * aggiornare: si ridisegna solo quando cambia un posto o una sua app.
 */
class AppsTile : TileService() {
    private fun <T> now(block: () -> T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c -> try { c.set(block()) } catch (e: Exception) { c.setException(e) }; "scheda" }

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = now {
        val slots = Apps.slots(this)
        val ver = Apps.version(this)
        getSharedPreferences("tile", MODE_PRIVATE).edit().putString("ver", ver).apply()
        // misure pensate su 227 dp (45 mm)
        val k = req.deviceConfiguration.screenWidthDp.let { if (it > 0) it else 227 } / 227f
        val d = 60f * k
        fun one(i: Int) = button(i, slots[i], d)
        fun row(a: Int, b: Int, gap: Float) = L.Row.Builder().addContent(one(a)).addContent(L.Spacer.Builder().setWidth(dp(gap * k)).setHeight(dp(1f)).build()).addContent(one(b)).build()
        fun gap() = L.Spacer.Builder().setHeight(dp(8f * k)).setWidth(dp(1f)).build()
        val root = L.Box.Builder().setWidth(expand()).setHeight(expand())
            .setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
            .addContent(L.Column.Builder().addContent(row(0, 1, 12f)).addContent(gap()).addContent(row(2, 3, 86f)).addContent(gap()).addContent(row(4, 5, 12f)).build()).build()
        TileBuilders.Tile.Builder().setResourcesVersion(ver).setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root)).build()
    }

    private fun button(i: Int, app: App?, d: Float): L.LayoutElement {
        val act = ActionBuilders.AndroidActivity.Builder()
        if (app != null) act.setPackageName(app.comp.packageName).setClassName(app.comp.className)
        else act.setPackageName(packageName).setClassName(MainActivity::class.java.name).addKeyToExtraMapping("slot", ActionBuilders.intExtra(i))
        val m = M.Modifiers.Builder()
            .setClickable(M.Clickable.Builder().setId("s$i").setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(act.build()).build()).build())
            .setSemantics(M.Semantics.Builder().setContentDescription(app?.label ?: "Scegli app").build())
            .setBackground(M.Background.Builder().setColor(argb(0xFF262626.toInt())).setCorner(M.Corner.Builder().setRadius(dp(d / 2)).build()).build()).build()
        val size = if (app != null) d else d * 0.45f
        return L.Box.Builder().setWidth(dp(d)).setHeight(dp(d)).setModifiers(m)
            .setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
            .addContent(L.Image.Builder().setResourceId(if (app != null) "a$i" else "add").setWidth(dp(size)).setHeight(dp(size)).build()).build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> = now {
        val b = ResourceBuilders.Resources.Builder().setVersion(req.version)
            .addIdToImageMapping("add", ResourceBuilders.ImageResource.Builder().setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(R.drawable.ic_add).build()).build())
        Apps.slots(this).forEachIndexed { i, a ->
            val bmp = a?.let { Apps.icon(this, it.comp, PX) } ?: return@forEachIndexed
            val png = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            b.addIdToImageMapping("a$i", ResourceBuilders.ImageResource.Builder().setInlineResource(
                ResourceBuilders.InlineImageResource.Builder().setData(png).setWidthPx(PX).setHeightPx(PX).setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED).build()).build())
        }
        b.build()
    }

    /** Entrando nella scheda: se un'app e' stata tolta o aggiornata, si ridisegna. */
    @Deprecated("Deprecated in Java")
    override fun onTileEnterEvent(e: EventBuilders.TileEnterEvent) {
        if (getSharedPreferences("tile", MODE_PRIVATE).getString("ver", null) != Apps.version(this)) getUpdater(this).requestUpdate(AppsTile::class.java)
    }

    private companion object { const val PX = 128 }
}
