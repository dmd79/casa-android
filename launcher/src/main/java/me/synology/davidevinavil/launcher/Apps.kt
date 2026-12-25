package me.synology.davidevinavil.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.wear.tiles.TileService

const val SLOTS = 6

data class App(val comp: ComponentName, val label: String)

/** I sei posti (l'app scelta per ognuno) e le app installate. */
object Apps {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)

    /** App dei posti; null = vuoto, o app che non c'e' piu'. */
    fun slots(ctx: Context): List<App?> = (0 until SLOTS).map { i ->
        val c = prefs(ctx).getString("slot$i", null)?.let(ComponentName::unflattenFromString) ?: return@map null
        try { App(c, ctx.packageManager.getActivityInfo(c, 0).loadLabel(ctx.packageManager).toString()) } catch (e: Exception) { null }
    }

    /** Mette l'app nel posto; se era gia' in un altro, i due si scambiano. */
    fun set(ctx: Context, slot: Int, comp: ComponentName?) {
        val now = slots(ctx).map { it?.comp }.toMutableList()
        val old = now[slot]
        val other = if (comp == null) -1 else now.indexOf(comp)
        if (other >= 0) now[other] = old
        now[slot] = comp
        prefs(ctx).edit().apply { now.forEachIndexed { i, c -> if (c == null) remove("slot$i") else putString("slot$i", c.flattenToString()) } }.commit()
        TileService.getUpdater(ctx).requestUpdate(AppsTile::class.java)
    }

    fun installed(ctx: Context): List<App> = ctx.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.exported && it.activityInfo.packageName != ctx.packageName }
        .map { App(ComponentName(it.activityInfo.packageName, it.activityInfo.name), it.loadLabel(ctx.packageManager).toString()) }
        .distinctBy { it.comp }.sortedBy { it.label.lowercase() }

    /** Contrassegno di quello che si vede: cambia se cambia un posto o si aggiorna una sua app. */
    fun version(ctx: Context): String = slots(ctx).joinToString("|") { a ->
        a?.let { it.comp.flattenToShortString() + "@" + try { ctx.packageManager.getPackageInfo(it.comp.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L } } ?: "-"
    }.hashCode().toUInt().toString(36)

    /** Icona vera dell'app, ritagliata a cerchio. */
    fun icon(ctx: Context, comp: ComponentName, px: Int): Bitmap? = try {
        val d = ctx.packageManager.getActivityIcon(comp)
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.clipPath(Path().apply { addCircle(px / 2f, px / 2f, px / 2f, Path.Direction.CW) })
        fun Drawable.at(m: Int) { setBounds(-m, -m, px + m, px + m); draw(c) }
        if (d is AdaptiveIconDrawable) {
            // i livelli sono piu' grandi della parte visibile (108 contro 72)
            val m = px / 4
            d.background?.at(m); d.foreground?.at(m)
        } else d.at(0)
        b
    } catch (e: Exception) { null }
}
