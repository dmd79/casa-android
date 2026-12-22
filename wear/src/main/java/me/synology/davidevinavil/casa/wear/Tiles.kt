package me.synology.davidevinavil.casa.wear

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders as L
import androidx.wear.protolayout.ModifiersBuilders as M
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.compose.ui.graphics.toArgb

/**
 * Riquadri Termostato, Clima e Sensori (come Accessi). Valori dall'ultima
 * lista salvata; se ha piu' di 30 s si rilegge e si ridisegnano. I comandi
 * (− e +, ⏻) partono dal riquadro stesso: tocco con LoadAction, il
 * riquadro viene richiesto di nuovo con l'id toccato (lastClickableId).
 */
object TK {
    const val WHITE = 0xFFF2F0EB.toInt()
    const val GREYC = 0xFF8A9599.toInt()
    const val BG = 0xFF1C2226.toInt()
    const val DIM = 0xFF3A4247.toInt()
    const val DARK = 0xFF111111.toInt()
    const val CYANC = 0xFF2FC0FF.toInt()
    const val ORANGEC = 0xFFFF8C00.toInt()
    const val REDC = 0xFFFF281E.toInt()
    const val BLUEC = 0xFF2F96FF.toInt()
    const val GREENC = 0xFF4CD07D.toInt()

    fun txt(t: String, size: Float, color: Int, bold: Boolean = false) = L.Text.Builder().setText(t).setMaxLines(1)
        .setFontStyle(L.FontStyle.Builder().setSize(sp(size)).setColor(argb(color))
            .apply { if (bold) setWeight(L.FONT_WEIGHT_MEDIUM) }.build()).build()

    fun hs(w: Float) = L.Spacer.Builder().setWidth(dp(w)).setHeight(dp(1f)).build()
    fun vs(h: Float) = L.Spacer.Builder().setHeight(dp(h)).setWidth(dp(1f)).build()

    fun load(id: String) = M.Clickable.Builder().setId(id).setOnClick(ActionBuilders.LoadAction.Builder().build()).build()

    /** Apre l'app sulla pagina [route] ("thermo/<id>", "ac/<id>", "" = elenco). */
    fun open(ctx: Context, route: String, id: String) = M.Clickable.Builder().setId(id).setOnClick(
        ActionBuilders.LaunchAction.Builder().setAndroidActivity(
            ActionBuilders.AndroidActivity.Builder().setPackageName(ctx.packageName).setClassName(MainActivity::class.java.name)
                .apply { if (route.isNotBlank()) addKeyToExtraMapping("open", ActionBuilders.AndroidStringExtra.Builder().setValue(route).build()) }
                .build()).build()).build()

    fun bg(color: Int, radius: Float, click: M.Clickable? = null, border: Int? = null) = M.Modifiers.Builder()
        .setBackground(M.Background.Builder().setColor(argb(color)).setCorner(M.Corner.Builder().setRadius(dp(radius)).build()).build())
        .apply { if (click != null) setClickable(click) }
        .apply { if (border != null) setBorder(M.Border.Builder().setColor(argb(border)).setWidth(dp(2f)).build()) }
        .build()

    /** Tasto tondo con un testo (−, +) o un'icona. */
    fun round(size: Float, color: Int, click: M.Clickable, content: L.LayoutElement, border: Int? = null) =
        L.Box.Builder().setWidth(dp(size)).setHeight(dp(size)).setModifiers(bg(color, size / 2, click, border)).addContent(content).build()

    fun img(res: String, size: Float, tint: Int? = null) = L.Image.Builder().setResourceId(res).setWidth(dp(size)).setHeight(dp(size))
        .apply { if (tint != null) setColorFilter(L.ColorFilter.Builder().setTint(argb(tint)).build()) }.build()

    fun tile(content: L.LayoutElement, fresh: Long = 5 * 60 * 1000L): TileBuilders.Tile = TileBuilders.Tile.Builder()
        .setResourcesVersion("3").setFreshnessIntervalMillis(fresh)
        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(
            L.Box.Builder().setWidth(expand()).setHeight(expand()).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                .setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER).addContent(content).build()))
        .build()

    fun res(): ResourceBuilders.Resources = ResourceBuilders.Resources.Builder().setVersion("3").apply {
        listOf("flame" to R.drawable.t_flame, "pump" to R.drawable.t_pump, "tap" to R.drawable.t_tap, "power" to R.drawable.t_power,
            "garage" to R.drawable.g_garage, "cancello" to R.drawable.g_cancello, "cancellino" to R.drawable.g_cancellino).forEach { (n, r) ->
            addIdToImageMapping(n, ResourceBuilders.ImageResource.Builder().setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(r).build()).build())
        }
    }.build()

    fun <T> fut(v: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { it.set(v); "t" }

    fun f2(v: Double?) = if (v == null) "—" else "%.2f".format(Locale.ITALY, v)
    fun f1(v: Double?) = if (v == null) "—" else "%.1f".format(Locale.ITALY, v)
    fun f0(v: Double?) = if (v == null) "—" else "%.0f".format(Locale.ITALY, v)

    /** Lista da rileggere: in sottofondo, poi si ridisegnano tutti i riquadri. */
    fun freshen(ctx: Context) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("list_t", 0) < 30000) return
        p.edit().putLong("list_t", System.currentTimeMillis()).apply()   // una sola rilettura alla volta
        GateTile.bg.launch {
            S.load(ctx, withGates = false)
            // temperatura dei condizionatori dal sensore scelto sul telefono
            Api.cachedList(ctx)?.filter { it.type == "ac" && it.ok }?.forEach { d ->
                val r = try { Api.acRoom(ctx, d.id, Api.cachedList(ctx)) } catch (e: Exception) { null }
                p.edit().putString("room_" + d.id, r?.let { "${it.first ?: ""}|${it.second ?: ""}" } ?: "").apply()
            }
            refreshAll(ctx)
        }
    }

    fun refreshAll(ctx: Context) {
        for (c in listOf(ThermoTile::class.java, AcTile::class.java, SensTile::class.java, CasaTile::class.java))
            try { TileService.getUpdater(ctx).requestUpdate(c) } catch (e: Exception) { }
    }

    /** Dopo un comando: si rilegge dopo poco (il relay aggiorna la lista subito dopo un comando). */
    fun after(ctx: Context) {
        GateTile.bg.launch {
            for (t in listOf(2500L, 8000L)) {
                delay(t)
                Api.prefs(ctx).edit().putLong("list_t", 0).apply()
                freshen(ctx)
            }
        }
    }

    fun noLogin() = txt("Apri Casa sul telefono", 12f, WHITE)
}

// ── Termostato ────────────────────────────────────────────

class ThermoTile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val all = Api.cachedList(ctx)?.filter { it.type == "thermostat" && it.ok }.orEmpty()
        var idx = p.getInt("tt_idx", 0).let { if (all.isEmpty()) 0 else it.mod(all.size) }
        val click = req.currentState.lastClickableId
        if (click == "n" && all.size > 1) { idx = (idx + 1).mod(all.size); p.edit().putInt("tt_idx", idx).apply() }
        val d = all.getOrNull(idx)
        if (d != null && (click == "m" || click == "p")) {
            // obiettivo scelto qui (vale 20 s, poi conta quello del relay); comando dopo l'ultimo tocco
            val base = p.getString("tt_v_" + d.id, null)?.toDoubleOrNull()?.takeIf { System.currentTimeMillis() - p.getLong("tt_t_" + d.id, 0) < 20000 } ?: d.tgt ?: 20.0
            val v = (Math.round((base + if (click == "p") 0.1 else -0.1) * 10) / 10.0).coerceIn(5.0, 30.0)
            p.edit().putString("tt_v_" + d.id, v.toString()).putLong("tt_t_" + d.id, System.currentTimeMillis()).apply()
            job?.cancel()
            job = GateTile.bg.launch { delay(900); Api.thermoTarget(ctx, d.id, v); TK.after(ctx) }
        }
        TK.freshen(ctx)
        return TK.fut(TK.tile(layout(ctx, all, d)))
    }

    /** Arco come sul display del termostato (aperto in basso, 240 gradi, scala 5-40). */
    private fun arc(cur: Double?, tgt: Double?): L.LayoutElement {
        // ogni tratto sta sul bordo esterno del suo arco: lo rientro di meta' della differenza di spessore
        // cosi' tutti hanno la stessa linea centrale (raggio della barra = margine + 7 dp dal bordo)
        fun line(from: Float, len: Float, color: Int, th: Float): L.LayoutElement = L.Box.Builder().setWidth(expand()).setHeight(expand())
            .setModifiers(M.Modifiers.Builder().setPadding(M.Padding.Builder().setAll(dp((14f - th) / 2f)).build()).build())
            .addContent(L.Arc.Builder()
                .setAnchorAngle(androidx.wear.protolayout.DimensionBuilders.degrees(240f + from * 240f))
                .setAnchorType(L.ARC_ANCHOR_START)
                .addContent(L.ArcLine.Builder().setLength(androidx.wear.protolayout.DimensionBuilders.degrees(len)).setThickness(dp(th))
                    .setColor(argb(color)).setStrokeCap(L.StrokeCapProp.Builder().setValue(L.STROKE_CAP_ROUND).build()).build())
                .build()).build()
        val b = L.Box.Builder().setWidth(expand()).setHeight(expand())
            .setModifiers(M.Modifiers.Builder().setPadding(M.Padding.Builder().setAll(dp(3f)).build()).build())
        b.addContent(line(0f, 240f, 0xFF2F2F2F.toInt(), 5f))
        val pc = arcPct(cur ?: tgt); val pt = arcPct(tgt)
        if (tgt != null) {
            val m = minOf(pc, pt)
            if (m > 0f) b.addContent(line(0f, m * 240f, 0xFFA84300.toInt(), 5f))
            if (pt > pc) b.addContent(line(pc, (pt - pc) * 240f, 0xFFFF6600.toInt(), 5f))
        }
        // pallini: tratti cortissimi con le punte tonde
        if (cur != null) b.addContent(line(arcPct(cur), 0.5f, 0xFFB3AFA8.toInt(), 4f))
        if (tgt != null) { b.addContent(line(pt, 0.5f, 0xFFFF6600.toInt(), 13f)); b.addContent(line(pt, 0.5f, 0xFFFFFFFF.toInt(), 8f)) }
        return b.build()
    }

    private fun layout(ctx: Context, all: List<Dev>, d: Dev?): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        if (d == null) return TK.txt("nessun termostato", 12f, TK.WHITE)
        val p = Api.prefs(ctx)
        val tgt = p.getString("tt_v_" + d.id, null)?.toDoubleOrNull()?.takeIf { System.currentTimeMillis() - p.getLong("tt_t_" + d.id, 0) < 20000 } ?: d.tgt
        val col = when { d.flame == true -> TK.REDC; d.ch == false -> TK.BLUEC; else -> TK.ORANGEC }
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        // nome (con piu' termostati: pallini, tocco = il successivo)
        val name = d.name + if (all.size > 1) "  " + all.indices.joinToString(" ") { if (all[it].id == d.id) "●" else "○" } else ""
        c.addContent(L.Box.Builder().setModifiers(M.Modifiers.Builder().apply { if (all.size > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt(name, 13f, TK.GREYC)).build())
        c.addContent(TK.vs(4f))
        // misura: tocco = pagina del termostato
        c.addContent(L.Row.Builder().setVerticalAlignment(L.VERTICAL_ALIGN_BOTTOM)
            .setModifiers(M.Modifiers.Builder().setClickable(TK.open(ctx, "thermo/" + d.id, "o")).build())
            .addContent(TK.txt(TK.f2(d.cur) + "°", 34f, TK.WHITE, true))
            .apply { d.hum?.let { addContent(TK.hs(6f)); addContent(TK.txt(TK.f1(it) + "%", 14f, TK.CYANC)) } }.build())
        c.addContent(TK.vs(8f))
        c.addContent(L.Row.Builder().setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
            .addContent(TK.round(44f, TK.BG, TK.load("m"), TK.txt("−", 22f, TK.WHITE)))
            .addContent(L.Box.Builder().setWidth(dp(76f)).addContent(TK.txt(TK.f1(tgt) + "°", 22f, 0xFFFF6600.toInt(), true)).build())
            .addContent(TK.round(44f, TK.BG, TK.load("p"), TK.txt("+", 22f, TK.WHITE))).build())
        c.addContent(TK.vs(10f))
        c.addContent(L.Row.Builder()
            .addContent(TK.img("flame", 22f, if (d.flame == true) null else TK.DIM)).addContent(TK.hs(10f))
            .addContent(TK.img("pump", 22f, if (d.pump == true) null else TK.DIM)).addContent(TK.hs(10f))
            .addContent(TK.img("tap", 22f, if (d.dhw) null else TK.DIM)).build())
        return L.Box.Builder().setWidth(expand()).setHeight(expand())
            .setVerticalAlignment(L.VERTICAL_ALIGN_CENTER).setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
            .addContent(arc(d.cur, tgt)).addContent(c.build()).build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest) = TK.fut(TK.res())

    companion object { private var job: Job? = null }
}

// ── Clima ─────────────────────────────────────────────────

class AcTile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val all = Api.cachedList(ctx)?.filter { it.type == "ac" && it.ok }.orEmpty()
        val pages = (all.size + 2) / 3
        var page = p.getInt("at_pg", 0).let { if (pages == 0) 0 else it.mod(pages) }
        val click = req.currentState.lastClickableId
        if (click == "n" && pages > 1) { page = (page + 1).mod(pages); p.edit().putInt("at_pg", page).apply() }
        if (click.startsWith("pw:")) {
            val d = all.firstOrNull { it.id == click.removePrefix("pw:") }
            if (d != null) {
                // ⏻: spento -> acceso nel modo scelto; acceso -> spento
                val m = mode(p, d)
                val nm = if (m == "off") p.getString("acl_" + d.id, null) ?: "cool" else "off"
                p.edit().putString("at_m_" + d.id, nm).putLong("at_t_" + d.id, System.currentTimeMillis()).apply()
                GateTile.bg.launch { Api.acSet(ctx, d.id, "mode=" + AC_SET.getValue(nm)); TK.after(ctx) }
            }
        }
        TK.freshen(ctx)
        return TK.fut(TK.tile(layout(ctx, all.drop(page * 3).take(3), pages, page)))
    }

    /** Modo mostrato: quello appena scelto qui (20 s) o quello del relay. */
    private fun mode(p: android.content.SharedPreferences, d: Dev): String =
        p.getString("at_m_" + d.id, null)?.takeIf { System.currentTimeMillis() - p.getLong("at_t_" + d.id, 0) < 20000 }
            ?: d.mode.lowercase().let { if (it.isBlank()) "off" else it }.let { if (it == "heat_cool") "auto" else if (it == "fan_only") "fan" else it }

    private fun layout(ctx: Context, l: List<Dev>, pages: Int, page: Int): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        if (l.isEmpty()) return TK.txt("nessun condizionatore", 12f, TK.WHITE)
        val p = Api.prefs(ctx)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        c.addContent(L.Box.Builder().setModifiers(M.Modifiers.Builder().apply { if (pages > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt("Clima" + if (pages > 1) "  ${page + 1}/$pages" else "", 13f, TK.GREYC)).build())
        val widths = listOf(168f, 176f, 168f)
        l.forEachIndexed { i, d ->
            c.addContent(TK.vs(6f))
            val m = mode(p, d)
            val off = m == "off"
            val col = acColor(m).toArgb()
            val room = p.getString("room_" + d.id, "")!!.split("|").getOrNull(0)?.toDoubleOrNull()
            val sub = (if (room != null) TK.f1(room) else TK.f1(d.cur)) + "° · " + if (off) "spento" else acModeLabel(m).substringAfter(" ").lowercase() + " " + TK.f0(d.tgt) + "°"
            val info = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_START)
                .addContent(TK.txt(d.name, 13f, TK.WHITE)).addContent(TK.txt(sub, 11f, if (off) TK.GREYC else col)).build()
            val w = widths.getOrElse(i) { 168f }
            c.addContent(L.Box.Builder().setWidth(dp(w)).setHeight(dp(44f)).setModifiers(TK.bg(TK.BG, 22f))
                .addContent(L.Row.Builder().setWidth(expand()).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                    .addContent(TK.hs(16f))
                    .addContent(L.Box.Builder().setWidth(dp(w - 16f - 40f - 8f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_START)
                        .setModifiers(M.Modifiers.Builder().setClickable(TK.open(ctx, "ac/" + d.id, "o:" + d.id)).build()).addContent(info).build())
                    .addContent(TK.round(32f, if (off) TK.BG else col, TK.load("pw:" + d.id), TK.img("power", 16f, if (off) TK.WHITE else TK.DARK),
                        border = if (off) TK.DIM else null))
                    .build()).build())
        }
        return c.build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest) = TK.fut(TK.res())
}

// ── Sensori ───────────────────────────────────────────────

class SensTile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        TK.freshen(ctx)
        return TK.fut(TK.tile(layout(ctx)))
    }

    private fun layout(ctx: Context): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        val l = Api.cachedList(ctx)?.filter { it.type == "sensor" && it.ok }.orEmpty().take(4)
        if (l.isEmpty()) return TK.txt("nessun sensore", 12f, TK.WHITE)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(M.Modifiers.Builder().setClickable(TK.open(ctx, "", "o")).build())
        c.addContent(TK.txt("Sensori", 13f, TK.GREYC))
        val widths = listOf(144f, 168f, 168f, 136f)
        l.forEachIndexed { i, d ->
            c.addContent(TK.vs(5f))
            val w = widths[i]
            val vals = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_END)
                .addContent(TK.txt(if (d.online) TK.f2(d.cur) + "°" else "—", 14f, TK.WHITE))
                .apply { d.hum?.let { addContent(TK.txt(TK.f1(it) + "%", 11f, TK.CYANC)) } }.build()
            c.addContent(L.Row.Builder().setWidth(dp(w)).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                .addContent(L.Box.Builder().setWidth(dp(w - 64f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_START).addContent(TK.txt(d.name, 14f, TK.WHITE)).build())
                .addContent(L.Box.Builder().setWidth(dp(64f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_END).addContent(vals).build()).build())
        }
        return c.build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest) = TK.fut(TK.res())
}

// ── Casa: fino a 6 icone (accessi, termostati, clima, sensori) ──

class CasaTile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        TK.freshen(ctx)
        return TK.fut(TK.tile(layout(ctx)))
    }

    private fun layout(ctx: Context): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        val p = Api.prefs(ctx)
        val gates = S.parseGates(p.getString("gates", null))
        val devs = Api.cachedList(ctx)
        val l = chosen(ctx, homeItems(gates, devs))
        if (l.isEmpty()) return TK.txt("niente da mostrare", 12f, TK.WHITE)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        c.addContent(TK.txt("Casa", 13f, TK.GREYC))
        l.chunked(3).forEach { row ->
            c.addContent(TK.vs(8f))
            val r = L.Row.Builder()
            row.forEachIndexed { i, h ->
                if (i > 0) r.addContent(TK.hs(8f))
                r.addContent(icon(ctx, h, gates, devs))
            }
            c.addContent(r.build())
        }
        return c.build()
    }

    private fun icon(ctx: Context, h: HomeItem, gates: List<Gate>, devs: List<Dev>?): L.LayoutElement {
        val id = h.key.substring(2)
        val click = TK.open(ctx, h.route, "o:" + h.key)
        val p = Api.prefs(ctx)
        return when (h.key[0]) {
            'g' -> {
                val g = gates.firstOrNull { it.key == id }
                val open = g?.stato == "aperto"
                TK.round(52f, if (open) 0xFFFFC93C.toInt() else TK.BG, click, TK.img(gateImg(g?.azione ?: ""), 28f, if (open) TK.DARK else TK.WHITE))
            }
            't' -> {
                val d = devs?.firstOrNull { it.id == id }
                val col = when { d == null -> TK.DIM; d.flame == true -> TK.REDC; d.ch == false -> TK.BLUEC; else -> TK.ORANGEC }
                TK.round(52f, TK.BG, click, TK.txt(TK.f1(d?.cur) + "°", 13f, TK.WHITE, true), border = col)
            }
            'a' -> {
                val d = devs?.firstOrNull { it.id == id }
                val m = d?.mode?.lowercase().orEmpty().let { if (it == "heat_cool") "auto" else if (it == "fan_only") "fan" else it }
                val off = m.isBlank() || m == "off"
                val room = p.getString("room_$id", "")!!.split("|").getOrNull(0)?.toDoubleOrNull()
                TK.round(52f, TK.BG, click, TK.txt(TK.f1(room ?: d?.cur) + "°", 13f, if (off) TK.GREYC else TK.WHITE, true),
                    border = if (off) TK.DIM else acColor(m).toArgb())
            }
            else -> {
                val d = devs?.firstOrNull { it.id == id }
                TK.round(52f, TK.BG, click, TK.txt(TK.f1(d?.cur) + "°", 12f, TK.WHITE))
            }
        }
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest) = TK.fut(TK.res())

    companion object {
        fun gateImg(az: String) = when (az.lowercase()) { "garage" -> "garage"; "cancellino" -> "cancellino"; else -> "cancello" }

        /** Elementi scelti nelle impostazioni (al massimo 6); senza scelta: i primi 6. */
        fun chosen(ctx: Context, all: List<HomeItem>): List<HomeItem> {
            val raw = Api.prefs(ctx).getString("home_tile", null) ?: return all.take(6)
            val keys = try { org.json.JSONArray(raw).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (e: Exception) { return all.take(6) }
            return keys.mapNotNull { k -> all.firstOrNull { it.key == k } }.take(6)
        }

        fun save(ctx: Context, keys: List<String>) {
            Api.prefs(ctx).edit().putString("home_tile", org.json.JSONArray(keys.take(6)).toString()).apply()
            try { getUpdater(ctx).requestUpdate(CasaTile::class.java) } catch (e: Exception) { }
        }
    }
}
