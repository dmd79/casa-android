package me.synology.davidevinavil.casa.wear

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp as psp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Riquadro (Tile) Accessi: fino a 4 pulsanti con lo stato (giallo = aperto).
 * Il tocco apre TapActivity, che manda il comando e mostra com'e' andata.
 * Valori dall'ultima lettura salvata; se vecchia si rilegge e si ridisegna.
 */
class GateTile : TileService() {
    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val id = req.currentState.lastClickableId
        // tocco su un pulsante: il comando parte da qui, senza aprire altre pagine
        if (id.startsWith("go:")) fire(ctx, id.substring(3))
        // stesso ordine dell'elenco dell'app (⚙ → Elementi dell'elenco)
        val all = S.parseGates(p.getString("gates", null)).let { gs ->
            HomeList.sort(ctx, gs.map { "g:" + it.key }).mapNotNull { k -> gs.firstOrNull { "g:" + it.key == k } } }
        val pages = (all.size + 2) / 3
        var page = p.getInt("gt_pg", 0).let { if (pages == 0) 0 else it.mod(pages) }
        if (id == "n" && pages > 1) { page = (page + 1).mod(pages); p.edit().putInt("gt_pg", page).apply() }
        if (System.currentTimeMillis() - p.getLong("gates_t", 0) > 20000 && Api.hasLogin(ctx)) bg.launch { S.load(ctx) }
        return TK.fut(TK.tile(layout(ctx, all.drop(page * 3).take(3), pages, page), fresh = 10 * 60 * 1000L))
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> = TK.fut(TK.res())

    /** Righe come Clima e Sensori: disegno dell'accesso (aperto giallo, chiuso azzurro), nome, stato o esito del comando. */
    private fun layout(ctx: Context, l: List<Gate>, pages: Int, page: Int): LayoutElementBuilders.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.txt("Apri Casa sul telefono", 12f, TK.WHITE)
        if (l.isEmpty()) return TK.txt("nessun accesso", 12f, TK.WHITE)
        val c = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        c.addContent(LayoutElementBuilders.Box.Builder().setModifiers(ModifiersBuilders.Modifiers.Builder().apply { if (pages > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt("Accessi" + if (pages > 1) "  ${page + 1}/$pages" else "", 13f, TK.GREYC)).build())
        l.forEach { g ->
            c.addContent(TK.vs(6f))
            val open = CasaTile.gateOpen(ctx, g)
            val col = if (open) TK.YELLOWC else TK.CYANC
            val m = cmd(ctx, g.key)
            val sub = m ?: if (!g.online) "non in linea" else g.stato ?: "impulso"
            val subCol = when { m == "✓" -> TK.GREENC; m != null && m != "invio…" -> TK.ORANGEC; open -> TK.YELLOWC; else -> TK.GREYC }
            val info = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
                .addContent(TK.txt(g.label, 14f, TK.WHITE)).addContent(TK.txt(sub, 11f, subCol)).build()
            val row = LayoutElementBuilders.Row.Builder().setWidth(expand()).setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .addContent(TK.hs(16f)).addContent(TK.img(CasaTile.gateImg(g.azione, open), 24f, col)).addContent(TK.hs(10f)).addContent(info)
            c.addContent(LayoutElementBuilders.Box.Builder().setWidth(dp(172f)).setHeight(dp(44f))
                .setModifiers(TK.bg(TK.BG, 22f, TK.load("go:" + g.key)))
                .addContent(row.build()).build())
        }
        // spazio delle righe mancanti: il titolo resta in alto come nella prima pagina
        if (pages > 1) repeat(3 - l.size) { c.addContent(TK.vs(50f)) }
        return c.build()
    }

    companion object {
        val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refresh(ctx: Context) = try { getUpdater(ctx).requestUpdate(GateTile::class.java) } catch (e: Exception) { }

        /** Ultima lettura degli Accessi: si ridisegna il riquadro se e' cambiata. */
        fun store(ctx: Context, l: List<Gate>) {
            val p = Api.prefs(ctx)
            val j = S.gatesJson(l)
            val changed = p.getString("gates", null) != j
            p.edit().putString("gates", j).putLong("gates_t", System.currentTimeMillis()).apply()
            if (changed) { refresh(ctx); Comp.refresh(ctx); TK.refreshAll(ctx) }
        }

        /** Esito dell'ultimo comando dato da un riquadro ("invio…", "✓", "non riuscito"), per pochi secondi. */
        fun cmd(ctx: Context, key: String): String? {
            val p = Api.prefs(ctx)
            return p.getString("cm_$key", null)?.takeIf { System.currentTimeMillis() - p.getLong("cm_t_$key", 0) < 30_000 }
        }

        private fun redraw(ctx: Context) { refresh(ctx); TK.refreshAll(ctx) }

        /** Comando da un riquadro (Accessi o Casa): parte subito, l'esito si vede nel riquadro stesso. */
        fun fire(ctx: Context, key: String) {
            val p = Api.prefs(ctx)
            val now = System.currentTimeMillis()
            if (now - p.getLong("cm_t_$key", 0) < 1500) return   // stesso tocco arrivato due volte
            val g = S.parseGates(p.getString("gates", null)).firstOrNull { it.key == key } ?: return
            p.edit().putString("cm_$key", "invio…").putLong("cm_t_$key", now).apply()
            bg.launch {
                val e = Api.open(ctx, g)
                Haptic.result(ctx, e)
                p.edit().putString("cm_$key", if (e == null) "✓" else "non riuscito").putLong("cm_t_$key", System.currentTimeMillis()).apply()
                redraw(ctx)
                follow(ctx)
                delay(if (e == null) 2500 else 4000)
                p.edit().remove("cm_$key").apply()
                redraw(ctx)
            }
        }

        private var follow: Job? = null
        /** Dopo un comando: stato riletto mentre il cancello si muove. */
        fun follow(ctx: Context) {
            follow?.cancel()
            follow = bg.launch { for (t in listOf(3000L, 5000L, 7000L, 15000L, 30000L)) { delay(t); S.load(ctx) } }
        }
    }
}

/** Tocco su un pulsante del riquadro: manda il comando e si chiude. */
class TapActivity : ComponentActivity() {
    private val msg = mutableStateOf("invio…")
    private var title = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val k = intent.getStringExtra("k") ?: run { finish(); return }
        val g = S.parseGates(Api.prefs(this).getString("gates", null)).firstOrNull { it.key == k } ?: run { finish(); return }
        title = g.label
        setContent {
            MaterialTheme {
                val m by msg
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(title, fontSize = 20.sp)
                    Text(m, fontSize = 14.sp, color = if (m.endsWith("✓")) GREEN else if (m == "invio…") GREY else ORANGE, textAlign = TextAlign.Center)
                }
            }
        }
        if (b != null) return   // ricreata (rotazione...): il comando e' gia' partito
        val ctx = applicationContext
        GateTile.bg.launch {
            val e = Api.open(ctx, g)
            Haptic.result(ctx, e)
            withContext(Dispatchers.Main) {
                msg.value = e ?: "inviato ✓"
                GateTile.follow(ctx)
                delay(if (e == null) 1500 else 3000)
                finish()
            }
        }
    }
}
