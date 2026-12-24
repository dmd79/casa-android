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
    const val YELLOWC = 0xFFFFC93C.toInt()
    const val ORANGEC = 0xFFFF8C00.toInt()
    const val REDC = 0xFFFF281E.toInt()
    const val BLUEC = 0xFF2F96FF.toInt()
    const val GREENC = 0xFF4CD07D.toInt()

    fun txt(t: String, size: Float, color: Int, bold: Boolean = false) = L.Text.Builder().setText(t).setMaxLines(1)
        .setFontStyle(L.FontStyle.Builder().setSize(sp(size)).setColor(argb(color))
            .apply { if (bold) setWeight(L.FONT_WEIGHT_MEDIUM) }.build()).build()

    fun hs(w: Float) = L.Spacer.Builder().setWidth(dp(w)).setHeight(dp(1f)).build()
    fun vs(h: Float) = L.Spacer.Builder().setHeight(dp(h)).setWidth(dp(1f)).build()

    /**
     * Tocco che ridisegna il riquadro. L'id porta un contrassegno unico
     * ("pw:x@k3j9"): l'orologio ripete l'ultimo id toccato anche nelle
     * richieste successive (aggiornamenti, ritorno sul riquadro), e senza
     * contrassegno un comando ripartirebbe da solo. Vedi [clicked].
     */
    fun load(id: String) = M.Clickable.Builder().setId(id + "@" + stamp()).setOnClick(ActionBuilders.LoadAction.Builder().build()).build()

    private var seq = 0
    @Synchronized private fun stamp() = System.currentTimeMillis().toString(36) + (seq++ % 1000).toString(36)

    /**
     * Tocco da eseguire in questa richiesta: l'id toccato senza contrassegno,
     * solo la prima volta che arriva; "" se non c'e' tocco o e' gia' stato fatto.
     */
    @Synchronized fun clicked(ctx: Context, req: androidx.wear.tiles.RequestBuilders.TileRequest): String {
        val raw = req.currentState.lastClickableId
        val at = raw.lastIndexOf('@')
        if (raw.isEmpty() || at < 0) return ""      // senza contrassegno: mai eseguito
        val p = Api.prefs(ctx)
        val done = p.getString("clk_done", "")!!.split(',').filter { it.isNotEmpty() }
        if (raw in done) return ""
        p.edit().putString("clk_done", (done.takeLast(60) + raw).joinToString(",")).commit()
        return raw.substring(0, at)
    }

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

    fun tile(content: L.LayoutElement, fresh: Long = 60 * 1000L, ver: String = "5"): TileBuilders.Tile = TileBuilders.Tile.Builder()
        .setResourcesVersion(ver).setFreshnessIntervalMillis(fresh)
        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(
            L.Box.Builder().setWidth(expand()).setHeight(expand()).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                .setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER).addContent(content).build()))
        .build()

    fun res(ver: String = "5", extra: Map<String, ByteArray> = emptyMap(), w: Int = 0, h: Int = 0): ResourceBuilders.Resources = ResourceBuilders.Resources.Builder().setVersion(ver).apply {
        extra.forEach { (n, png) ->
            addIdToImageMapping(n, ResourceBuilders.ImageResource.Builder().setInlineResource(
                ResourceBuilders.InlineImageResource.Builder().setData(png).setWidthPx(w).setHeightPx(h)
                    .setFormat(ResourceBuilders.IMAGE_FORMAT_UNDEFINED).build()).build())
        }
        listOf("flame" to R.drawable.t_flame, "pump" to R.drawable.t_pump, "tap" to R.drawable.t_tap, "power" to R.drawable.t_power,
            "m_cool" to R.drawable.m_cool, "m_heat" to R.drawable.m_heat, "m_dry" to R.drawable.m_dry, "m_fan" to R.drawable.m_fan, "m_auto" to R.drawable.m_auto,
            "garage" to R.drawable.g_garage, "cancello" to R.drawable.g_cancello, "cancellino" to R.drawable.g_cancellino,
            "garage_o" to R.drawable.g_garage_o, "cancello_o" to R.drawable.g_cancello_o, "cancellino_o" to R.drawable.g_cancellino_o).forEach { (n, r) ->
            addIdToImageMapping(n, ResourceBuilders.ImageResource.Builder().setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(r).build()).build())
        }
    }.build()

    fun <T> fut(v: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { it.set(v); "t" }

    /** Risposta che arriva dopo un lavoro (per esempio una lettura): finche' non e' pronta l'app non viene congelata. */
    fun <T> later(block: suspend () -> T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c ->
        GateTile.bg.launch { try { c.set(block()) } catch (e: Exception) { c.setException(e) } }; "t"
    }

    /**
     * Accessi aggiornati prima di disegnare: se l'ultima lettura ha piu' di 5 s si rilegge adesso
     * (al massimo 3 s di attesa). Cosi' aprendo il riquadro si vede lo stato vero, non quello di ieri.
     */
    suspend fun freshGates(ctx: Context) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("gates_t", 0) < 5000) return
        kotlinx.coroutines.withTimeoutOrNull(3000) { S.load(ctx, withGates = true) }
    }

    /** Tutti i valori riletti prima di disegnare, se l'ultima lettura ha piu' di 5 s (al massimo 3 s di attesa). */
    suspend fun freshNow(ctx: Context) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("list_t", 0) < 5000) return
        kotlinx.coroutines.withTimeoutOrNull(3000) { S.load(ctx, withGates = false); p.edit().putLong("list_t", System.currentTimeMillis()).apply() }
    }

    /** C'e' un tocco nuovo da eseguire: allora non si aspetta la rilettura (il comando parte subito). */
    fun pendingClick(ctx: Context, req: RequestBuilders.TileRequest): Boolean {
        val raw = req.currentState.lastClickableId
        return raw.contains('@') && raw !in Api.prefs(ctx).getString("clk_done", "")!!.split(',')
    }

    /** Lettura degli accessi troppo vecchia (oltre 60 s): lo stato mostrato potrebbe non essere vero. */
    fun gatesOld(ctx: Context) = System.currentTimeMillis() - Api.prefs(ctx).getLong("gates_t", 0) > 60_000

    fun f2(v: Double?) = if (v == null) "—" else "%.2f".format(Locale.ITALY, v)
    fun f1(v: Double?) = if (v == null) "—" else "%.1f".format(Locale.ITALY, v)
    fun f0(v: Double?) = if (v == null) "—" else "%.0f".format(Locale.ITALY, v)

    /** Lista da rileggere: in sottofondo, poi si ridisegnano tutti i riquadri. */
    /**
     * Riquadro appena mostrato (scorrendo fino a lui): rilettura subito e
     * ridisegno, senza aspettare l'intervallo. Prima mostrava i dati in
     * memoria e si aggiornava solo piu' tardi.
     */
    fun enter(ctx: Context, cls: Class<out TileService>) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("enter_t", 0) < 3000) return
        p.edit().putLong("enter_t", System.currentTimeMillis()).apply()
        // lavoro urgente: non viene congelato a meta' (un lavoro in sottofondo restava fermo)
        androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("refresh", androidx.work.ExistingWorkPolicy.KEEP,
            androidx.work.OneTimeWorkRequestBuilder<RefreshWork>().setInputData(androidx.work.workDataOf("c" to cls.name))
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
    }

    fun freshen(ctx: Context) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("list_t", 0) < 30000) return
        p.edit().putLong("list_t", System.currentTimeMillis()).apply()   // una sola rilettura alla volta
        Urgent.run(ctx, "freshen") {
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
        return   // riquadri tolti dall'app (restano solo le complicazioni)
        @Suppress("UNREACHABLE_CODE")
        for (c in listOf(ThermoTile::class.java, AcTile::class.java, SensTile::class.java, CasaTile::class.java, CasaTile2::class.java, CasaTile3::class.java, CamTile::class.java))
            try { TileService.getUpdater(ctx).requestUpdate(c) } catch (e: Exception) { }
    }

    /** Dopo un comando: si rilegge dopo poco (il relay aggiorna la lista subito dopo un comando). */
    fun after(ctx: Context) {
        Urgent.run(ctx, "after") {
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
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    // valori riletti prima di disegnare (lo stato vero, subito), tranne quando c'e' un tocco da eseguire
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        return TK.later { if (!TK.pendingClick(ctx, req)) TK.freshNow(ctx); build(req).get() }
    }

    private fun build(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val all = Api.cachedList(ctx)?.filter { it.type == "thermostat" && it.ok }.orEmpty()
        var idx = p.getInt("tt_idx", 0).let { if (all.isEmpty()) 0 else it.mod(all.size) }
        val click = TK.clicked(ctx, req)
        if (click == "n" && all.size > 1) { idx = (idx + 1).mod(all.size); p.edit().putInt("tt_idx", idx).apply() }
        val d = all.getOrNull(idx)
        if (d != null && (click == "m" || click == "p")) {
            // obiettivo scelto qui (vale 20 s, poi conta quello del relay); comando dopo l'ultimo tocco
            val base = p.getString("tt_v_" + d.id, null)?.toDoubleOrNull()?.takeIf { System.currentTimeMillis() - p.getLong("tt_t_" + d.id, 0) < 20000 } ?: d.tgt ?: 20.0
            val v = (Math.round((base + if (click == "p") 0.1 else -0.1) * 10) / 10.0).coerceIn(5.0, 30.0)
            p.edit().putString("tt_v_" + d.id, v.toString()).putLong("tt_t_" + d.id, System.currentTimeMillis()).apply()
            job?.cancel()
            // stesso nome: un altro tocco entro 0,9 s sostituisce questo (si manda solo il valore finale)
            Urgent.run(ctx, "th_" + d.id) { delay(900); Api.thermoTarget(ctx, d.id, v); TK.after(ctx) }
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
            .addContent(TK.img("pump", 22f, if (d.pump == true) null else TK.DIM)).addContent(TK.hs(10f))
            .addContent(TK.img("flame", 22f, if (d.flame == true) null else TK.DIM)).addContent(TK.hs(10f))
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
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    // valori riletti prima di disegnare (lo stato vero, subito), tranne quando c'e' un tocco da eseguire
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        return TK.later { if (!TK.pendingClick(ctx, req)) TK.freshNow(ctx); build(req).get() }
    }

    private fun build(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        // ordine e visibilita' come nell'app (⚙ → Elementi dell'elenco)
        val all = Api.cachedList(ctx)?.filter { it.type == "ac" && it.ok }.orEmpty().let { x ->
            HomeList.sort(ctx, x.map { "a:" + it.id }).filter { it !in HomeList.hidden(ctx) }.mapNotNull { kk -> x.firstOrNull { "a:" + it.id == kk } } }
        val pages = (all.size + 2) / 3
        var page = p.getInt("at_pg", 0).let { if (pages == 0) 0 else it.mod(pages) }
        val click = TK.clicked(ctx, req)
        if (click == "n" && pages > 1) { page = (page + 1).mod(pages); p.edit().putInt("at_pg", page).apply() }
        if (click.startsWith("pw:")) {
            val d = all.firstOrNull { it.id == click.removePrefix("pw:") }
            if (d != null) {
                // ⏻: spento -> acceso nel modo scelto; acceso -> spento
                val m = mode(p, d)
                if (m == "off") Urgent.run(ctx, "ac_" + d.id) {
                    // accensione nell'ultimo modo chiesto al condizionatore adesso; sconosciuto: niente comando
                    val nm = Api.acOn(ctx, d.id)
                    if (nm != null) p.edit().putString("at_m_" + d.id, nm).putLong("at_t_" + d.id, System.currentTimeMillis()).apply()
                    TK.after(ctx)
                } else {
                    p.edit().putString("at_m_" + d.id, "off").putLong("at_t_" + d.id, System.currentTimeMillis()).apply()
                    Urgent.run(ctx, "ac_" + d.id) { Api.acSet(ctx, d.id, "mode=" + AC_SET.getValue("off")); TK.after(ctx) }
                }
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
        l.forEachIndexed { i, d ->
            c.addContent(TK.vs(6f))
            val m = mode(p, d)
            val off = m == "off"
            val col = acColor(m).toArgb()
            val room = p.getString("room_" + d.id, "")!!.split("|").getOrNull(0)?.toDoubleOrNull()
            val sub = (if (room != null) TK.f1(room) else TK.f1(d.cur)) + "° · " + if (off) "spento" else acModeLabel(m).substringAfter(" ").lowercase() + " " + TK.f0(d.tgt) + "°"
            val info = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_START)
                .addContent(TK.txt(d.name, 13f, TK.WHITE)).addContent(TK.txt(sub, 11f, if (off) TK.GREYC else col)).build()
            val w = 168f   // tutte le righe larghe uguali: i tasti ⏻ in colonna
            c.addContent(L.Box.Builder().setWidth(dp(w)).setHeight(dp(44f)).setModifiers(TK.bg(TK.BG, 22f))
                .addContent(L.Row.Builder().setWidth(expand()).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                    .addContent(TK.hs(16f))
                    .addContent(L.Box.Builder().setWidth(dp(w - 16f - 40f - 8f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_START)
                        .setModifiers(M.Modifiers.Builder().setClickable(TK.open(ctx, "ac/" + d.id, "o:" + d.id)).build()).addContent(info).build())
                    .addContent(TK.round(32f, if (off) TK.BG else col,
                        if (off && Api.prefs(ctx).getString("acl_" + d.id, null) == null) TK.open(ctx, "acmode/" + d.id, "m:" + d.id) else TK.load("pw:" + d.id), TK.img("power", 16f, if (off) TK.WHITE else TK.DARK),
                        border = if (off) TK.DIM else null))
                    .build()).build())
        }
        // spazio delle righe mancanti: il titolo resta in alto come nella prima pagina
        if (pages > 1) repeat(3 - l.size) { c.addContent(TK.vs(50f)) }
        return c.build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest) = TK.fut(TK.res())
}

// ── Sensori ───────────────────────────────────────────────

class SensTile : TileService() {
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    // grafico piccolo: 64x28 dp, disegnato come immagine (i riquadri non hanno un canvas)
    private val GW = 64f; private val GH = 28f

    // valori riletti prima di disegnare (lo stato vero, subito), tranne quando c'e' un tocco da eseguire
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        return TK.later { if (!TK.pendingClick(ctx, req)) TK.freshNow(ctx); build(req).get() }
    }

    private fun build(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        // anche i termostati: hanno temperatura, umidita' e storico
        val all = Api.cachedList(ctx)?.filter { (it.type == "thermostat" || it.type == "sensor") && it.ok }.orEmpty().sortedBy { if (it.type == "thermostat") 0 else 1 }
        val pages = (all.size + 2) / 3
        var page = p.getInt("st_pg", 0).let { if (pages == 0) 0 else it.mod(pages) }
        if (TK.clicked(ctx, req) == "n" && pages > 1) { page = (page + 1).mod(pages); p.edit().putInt("st_pg", page).apply() }
        val l = all.drop(page * 3).take(3)
        TK.freshen(ctx)
        histSoon(ctx, all)
        return TK.fut(TK.tile(layout(ctx, l, pages, page), ver = ver(ctx, l)))
    }

    /** Storico delle ultime 24 ore, riletto ogni 10 minuti; salvato per disegnare il grafico. */
    private fun histSoon(ctx: Context, l: List<Dev>) {
        val p = Api.prefs(ctx)
        if (System.currentTimeMillis() - p.getLong("sh_t", 0) < 600_000) return
        p.edit().putLong("sh_t", System.currentTimeMillis()).apply()
        Urgent.run(ctx, "hist") {
            var any = false
            for (d in l) {
                val h = try { Api.hist(ctx, d.id, 2, 48) } catch (e: Exception) { null } ?: continue
                fun enc(v: List<Double?>?) = v?.joinToString(",") { it?.let { x -> "%.2f".format(Locale.ROOT, x) } ?: "" } ?: ""
                p.edit().putString("sh_" + d.id, enc(h.first) + "|" + enc(h.second)).apply()
                any = true
            }
            if (any) try { TileService.getUpdater(ctx).requestUpdate(SensTile::class.java) } catch (e: Exception) { }
        }
    }

    private fun data(ctx: Context, id: String): Pair<List<Double?>, List<Double?>>? {
        val s = Api.prefs(ctx).getString("sh_$id", null) ?: return null
        val parts = s.split("|")
        fun dec(x: String) = if (x.isEmpty()) emptyList() else x.split(",").map { it.toDoubleOrNull() }
        return Pair(dec(parts[0]), dec(parts.getOrElse(1) { "" }))
    }

    /** Versione delle immagini: cambia quando cambiano i dati, cosi' l'orologio ridisegna i grafici. */
    private fun ver(ctx: Context, l: List<Dev>) = "s" + l.joinToString("") { (Api.prefs(ctx).getString("sh_" + it.id, "") ?: "").hashCode().toString(36) + it.id.hashCode().toString(36) }.hashCode().toString(36)

    private fun chart(ctx: Context, t: List<Double?>, h: List<Double?>): ByteArray {
        val dens = ctx.resources.displayMetrics.density
        val w = (GW * dens).toInt(); val hh = (GH * dens).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(w, hh, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        fun line(vals: List<Double?>, color: Int, sw: Float) {
            val ok = vals.filterNotNull(); if (ok.size < 2) return
            val lo = ok.min(); val hi = ok.max(); val sp = (hi - lo).takeIf { it > 0.0001 } ?: 1.0
            val path = android.graphics.Path(); var pen = false
            vals.forEachIndexed { i, x ->
                if (x == null) { pen = false; return@forEachIndexed }
                val px = i / (vals.size - 1f) * (w - sw) + sw / 2
                val py = (1f - ((x - lo) / sp).toFloat()) * (hh - sw * 2) + sw
                if (pen) path.lineTo(px, py) else path.moveTo(px, py); pen = true
            }
            cv.drawPath(path, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE; strokeWidth = sw; this.color = color
                strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND })
        }
        line(h, TK.CYANC, 1.3f * dens)
        line(t, 0xFFFF6600.toInt(), 1.6f * dens)
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun layout(ctx: Context, l: List<Dev>, pages: Int, page: Int): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        if (l.isEmpty()) return TK.txt("nessun sensore", 12f, TK.WHITE)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        c.addContent(L.Box.Builder().setModifiers(M.Modifiers.Builder().apply { if (pages > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt("Sensori" + if (pages > 1) "  ${page + 1}/$pages" else "", 13f, TK.GREYC)).build())
        val w = 172f
        l.forEach { d ->
            c.addContent(TK.vs(6f))
            val sub = (if (d.online) TK.f2(d.cur) + "°" else "—") + (d.hum?.let { " · " + TK.f2(it) + "%" } ?: "")
            val info = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_START)
                .addContent(TK.txt(d.name, 14f, TK.WHITE)).addContent(TK.txt(sub, 11f, TK.CYANC)).build()
            val row = L.Row.Builder().setWidth(expand()).setVerticalAlignment(L.VERTICAL_ALIGN_CENTER)
                .addContent(TK.hs(16f))
                .addContent(L.Box.Builder().setWidth(dp(w - 16f - GW - 14f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_START).addContent(info).build())
            if (data(ctx, d.id) != null) row.addContent(L.Image.Builder().setResourceId("ch_" + d.id).setWidth(dp(GW)).setHeight(dp(GH)).build())
            c.addContent(L.Box.Builder().setWidth(dp(w)).setHeight(dp(44f))
                .setModifiers(TK.bg(TK.BG, 22f, TK.open(ctx, "sens/" + d.id, "o:" + d.id)))
                .addContent(row.build()).build())
        }
        // spazio delle righe mancanti: il titolo resta in alto come nella prima pagina
        if (pages > 1) repeat(3 - l.size) { c.addContent(TK.vs(50f)) }
        return c.build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> {
        val ctx = applicationContext
        val imgs = HashMap<String, ByteArray>()
        Api.cachedList(ctx)?.filter { (it.type == "thermostat" || it.type == "sensor") && it.ok }?.forEach { d ->
            data(ctx, d.id)?.let { (t, h) -> try { imgs["ch_" + d.id] = chart(ctx, t, h) } catch (e: Exception) { } }
        }
        val dens = ctx.resources.displayMetrics.density
        return TK.fut(TK.res(req.version, imgs, (GW * dens).toInt(), (GH * dens).toInt()))
    }
}

// ── Casa: fino a 6 icone (accessi, termostati, clima, sensori) ──

/** Riquadri Casa 2 e 3: stessi del primo, ognuno con i suoi elementi. */
class CasaTile2 : CasaTile() { override val slot = 2 }
class CasaTile3 : CasaTile() { override val slot = 3 }

open class CasaTile : TileService() {
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    open val slot = 1

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        // tocco su un accesso: il comando parte subito da qui
        val click = TK.pendingClick(ctx, req)
        TK.clicked(ctx, req).takeIf { it.startsWith("go:") }?.let { GateTile.fire(ctx, it.substring(3)) }
        TK.freshen(ctx)
        // con accessi nel riquadro: stato riletto prima di disegnare
        val hasGates = chosen(ctx, homeItems(S.parseGates(Api.prefs(ctx).getString("gates", null)), Api.cachedList(ctx)), slot).any { it.key.startsWith("g:") }
        return TK.later {
            val r0 = System.currentTimeMillis()
            if (!click) { TK.freshNow(ctx); if (hasGates) TK.freshGates(ctx) }
            if (hasGates) Diag.log(ctx, "disegno Casa $slot (attesa " + (System.currentTimeMillis() - r0) + " ms): " + Diag.gates(S.parseGates(Api.prefs(ctx).getString("gates", null))) + (GateTile.cmdAll(ctx).let { if (it.isBlank()) "" else " [$it]" }))
            TK.tile(layout(ctx))
        }
    }

    private fun layout(ctx: Context): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        val p = Api.prefs(ctx)
        val gates = S.parseGates(p.getString("gates", null))
        val devs = Api.cachedList(ctx)
        val l = chosen(ctx, homeItems(gates, devs), slot)
        if (l.isEmpty()) return TK.txt("⚙ → Riquadro Casa $slot", 12f, TK.WHITE)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        c.addContent(TK.txt("Casa $slot", 13f, TK.GREYC))
        l.chunked(3).forEach { row ->
            c.addContent(TK.vs(6f))
            val r = L.Row.Builder().setVerticalAlignment(L.VERTICAL_ALIGN_TOP)
            row.forEachIndexed { i, h ->
                if (i > 0) r.addContent(TK.hs(4f))
                // cerchio e, sotto, il nome (cosi' si distinguono termostato e i vari clima)
                r.addContent(L.Column.Builder().setWidth(dp(56f)).setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
                    .addContent(icon(ctx, h, gates, devs))
                    .addContent(TK.vs(2f))
                    .addContent(L.Text.Builder().setText((if (h.key.startsWith("g:")) GateTile.cmd(ctx, h.key.substring(2)) ?: (if (TK.gatesOld(ctx)) "stato ?" else null) else null) ?: h.label).setMaxLines(1).setOverflow(L.TEXT_OVERFLOW_ELLIPSIZE_END)
                        .setFontStyle(L.FontStyle.Builder().setSize(sp(9f)).setColor(argb(TK.GREYC)).build()).build())
                    .build())
            }
            c.addContent(r.build())
        }
        return c.build()
    }

    /** Icona piccola del tipo sopra la temperatura. */
    private fun withIcon(img: L.LayoutElement, t: String, col: Int) = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        .addContent(img).addContent(TK.txt(t, 12f, col, true)).build()

    private fun icon(ctx: Context, h: HomeItem, gates: List<Gate>, devs: List<Dev>?): L.LayoutElement {
        val id = h.key.substring(2)
        val click = TK.open(ctx, h.route, "o:" + h.key)
        val p = Api.prefs(ctx)
        return when (h.key[0]) {
            'g' -> {
                val g = gates.firstOrNull { it.key == id }
                // aperto: disegno aperto e giallo; chiuso: chiuso e azzurro (il cancellino si vede aperto subito dopo un comando)
                val open = gateOpen(ctx, g)
                // tocco = comando subito, nel riquadro (sotto il cerchio "invio…" e poi l'esito)
                TK.round(52f, TK.BG, TK.load("go:$id"), TK.img(gateImg(g?.azione ?: "", open), 28f, if (open) TK.YELLOWC else TK.CYANC),
                    border = if (open) TK.YELLOWC else null)
            }
            't' -> {
                // fiamma colorata se la caldaia e' accesa, grigia se spenta
                val d = devs?.firstOrNull { it.id == id }
                val col = when { d == null -> TK.DIM; d.flame == true -> TK.REDC; d.ch == false -> TK.BLUEC; else -> TK.ORANGEC }
                TK.round(52f, TK.BG, click, withIcon(TK.img("flame", 14f, if (d?.flame == true) null else TK.DIM), TK.f1(d?.cur) + "°", TK.WHITE), border = col)
            }
            'a' -> {
                // icona del modo (sole = caldo, fiocco = freddo...), nel colore del modo; grigia da spento
                val d = devs?.firstOrNull { it.id == id }
                val m = d?.mode?.lowercase().orEmpty().let { if (it == "heat_cool") "auto" else if (it == "fan_only") "fan" else it }
                val off = m.isBlank() || m == "off"
                val last = p.getString("acl_$id", null) ?: "cool"
                val im = "m_" + (if (off) last else m).let { if (it in listOf("cool", "heat", "dry", "fan")) it else "auto" }
                val room = p.getString("room_$id", "")!!.split("|").getOrNull(0)?.toDoubleOrNull()
                TK.round(52f, TK.BG, click, withIcon(TK.img(im, 14f, if (off) TK.DIM else acColor(m).toArgb()),
                    TK.f1(room ?: d?.cur) + "°", if (off) TK.GREYC else TK.WHITE),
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
        fun gateImg(az: String, open: Boolean = false) = when (az.lowercase()) { "garage" -> "garage"; "cancellino" -> "cancellino"; else -> "cancello" } + if (open) "_o" else ""

        /** Aperto per i disegni: stato "aperto", o comando appena riuscito su un accesso senza stato (cancellino). */
        fun gateOpen(ctx: Context, g: Gate?): Boolean = g != null && (g.stato == "aperto"   /* sempre lo stato detto dall'accesso, mai uno supposto */ || (g.stato == null && GateTile.cmd(ctx, g.key) == "✓"))

        /** Elementi scelti nelle impostazioni (al massimo 6); senza scelta: i primi 6. */
        /** Preferenza di ogni riquadro: il primo "home_tile", gli altri "home_tile2", "home_tile3". */
        fun key(slot: Int) = if (slot == 1) "home_tile" else "home_tile$slot"

        /** Elementi del riquadro [slot]; il primo senza scelta mostra i primi 6, gli altri nulla. */
        fun chosen(ctx: Context, all: List<HomeItem>, slot: Int = 1): List<HomeItem> {
            val raw = Api.prefs(ctx).getString(key(slot), null) ?: return if (slot == 1) all.take(6) else emptyList()
            val keys = try { org.json.JSONArray(raw).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (e: Exception) { return all.take(6) }
            return keys.mapNotNull { k -> all.firstOrNull { it.key == k } }.take(6)
        }

        fun save(ctx: Context, keys: List<String>, slot: Int = 1) {
            Api.prefs(ctx).edit().putString(key(slot), org.json.JSONArray(keys.take(6)).toString()).apply()
            try { getUpdater(ctx).requestUpdate(when (slot) { 2 -> CasaTile2::class.java; 3 -> CasaTile3::class.java; else -> CasaTile::class.java }) } catch (e: Exception) { }
        }
    }
}

// ── Telecamera: ultima immagine di una telecamera (tocco sul nome = la prossima, sull'immagine = dal vivo) ──
class CamTile : TileService() {
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    private val IW = 180f; private val IH = 112f

    private fun file(ctx: Context) = java.io.File(ctx.cacheDir, "camtile.jpg")

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val l = Api.cachedCams(ctx)
        var i = p.getInt("ct_i", 0).let { if (l.isEmpty()) 0 else it.mod(l.size) }
        if (TK.clicked(ctx, req) == "n" && l.size > 1) {
            i = (i + 1).mod(l.size); p.edit().putInt("ct_i", i).putLong("ct_t", 0).apply(); file(ctx).delete()
        }
        val cam = l.getOrNull(i)
        // immagine nuova al massimo ogni minuto (letta in sottofondo, poi il riquadro si ridisegna)
        if (cam != null && System.currentTimeMillis() - p.getLong("ct_t", 0) > 60_000) {
            p.edit().putLong("ct_t", System.currentTimeMillis()).apply()
            Urgent.run(ctx, "camtile") {
                val b = Api.snap(ctx, cam.first, 240)
                if (b != null) {
                    file(ctx).writeBytes(b)
                    p.edit().putString("ct_at", java.text.SimpleDateFormat("HH:mm", Locale.ITALY).format(java.util.Date())).apply()
                    try { getUpdater(ctx).requestUpdate(CamTile::class.java) } catch (e: Exception) { }
                }
            }
        } else if (cam == null) Urgent.run(ctx, "camlist") { if (Api.cams(ctx)?.isNotEmpty() == true) try { getUpdater(ctx).requestUpdate(CamTile::class.java) } catch (e: Exception) { } }
        val f = file(ctx)
        val ver = "c" + (if (f.exists()) f.lastModified() else 0).toString(36)
        return TK.fut(TK.tile(layout(ctx, cam, f.exists(), l.size), fresh = 5 * 60 * 1000L, ver = ver))
    }

    private fun layout(ctx: Context, cam: Pair<String, String>?, has: Boolean, n: Int): L.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.noLogin()
        if (cam == null) return TK.txt("nessuna telecamera", 12f, TK.WHITE)
        val c = L.Column.Builder().setHorizontalAlignment(L.HORIZONTAL_ALIGN_CENTER)
        c.addContent(L.Box.Builder().setModifiers(M.Modifiers.Builder().apply { if (n > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt(cam.second, 13f, TK.GREYC)).build())
        c.addContent(TK.vs(6f))
        val box = L.Box.Builder().setWidth(dp(IW)).setHeight(dp(IH)).setModifiers(TK.bg(TK.BG, 18f, TK.open(ctx, "cam/" + cam.first, "o:cam")))
        if (has) box.addContent(L.Image.Builder().setResourceId("cam_img").setWidth(dp(IW)).setHeight(dp(IH))
            .setContentScaleMode(L.CONTENT_SCALE_MODE_CROP).build())
        else box.addContent(TK.txt("…", 14f, TK.GREYC))
        c.addContent(box.build())
        c.addContent(TK.vs(6f))
        c.addContent(TK.txt((Api.prefs(ctx).getString("ct_at", null)?.let { "$it · " } ?: "") + "tocca per il vivo", 11f, TK.GREYC))
        return c.build()
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> {
        val ctx = applicationContext
        val f = file(ctx)
        val bmp = if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null
        val m = if (bmp != null) {
            val out = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            mapOf("cam_img" to out.toByteArray())
        } else emptyMap()
        return TK.fut(TK.res(req.version, m, bmp?.width ?: 0, bmp?.height ?: 0))
    }
}

/** Rilettura per un riquadro appena mostrato (lavoro urgente: non si congela a meta'). */
class RefreshWork(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        kotlinx.coroutines.withTimeoutOrNull(10_000) { S.load(ctx, withGates = true) }
        Api.prefs(ctx).edit().putLong("list_t", System.currentTimeMillis()).apply()
        TK.refreshAll(ctx); GateTile.refresh(ctx); Comp.refresh(ctx)
        return Result.success()
    }
    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo = GateWork.fgInfo(applicationContext)
}
