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
        // tocco su un pulsante: il comando parte da qui, senza aprire altre pagine
        req.currentState.lastClickableId.takeIf { it.startsWith("go:") }?.let { fire(ctx, it.substring(3)) }
        if (System.currentTimeMillis() - p.getLong("gates_t", 0) > 20000 && Api.hasLogin(ctx)) bg.launch { S.load(ctx) }
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion("1")
            .setFreshnessIntervalMillis(10 * 60 * 1000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(ctx)))
            .build()
        return CallbackToFutureAdapter.getFuture { it.set(tile); "tile" }
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { it.set(ResourceBuilders.Resources.Builder().setVersion("1").build()); "res" }

    private fun txt(t: String, size: Float, color: Int) = LayoutElementBuilders.Text.Builder()
        .setText(t).setMaxLines(1)
        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(psp(size)).setColor(argb(color)).build())
        .build()

    private fun layout(ctx: Context): LayoutElementBuilders.LayoutElement {
        val gates = S.parseGates(Api.prefs(ctx).getString("gates", null)).take(4)
        val col = LayoutElementBuilders.Column.Builder().setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        col.addContent(txt("Accessi", 13f, 0xFF8A9599.toInt()))
        col.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build())
        if (!Api.hasLogin(ctx)) col.addContent(txt("Apri Casa sul telefono", 12f, 0xFFFFFFFF.toInt()))
        else if (gates.isEmpty()) col.addContent(txt("nessun accesso", 12f, 0xFFFFFFFF.toInt()))
        gates.chunked(2).forEachIndexed { i, row ->
            if (i > 0) col.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(6f)).build())
            val r = LayoutElementBuilders.Row.Builder()
            row.forEachIndexed { j, g ->
                if (j > 0) r.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(6f)).build())
                r.addContent(key(ctx, g))
            }
            col.addContent(r.build())
        }
        return LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(col.build()).build()
    }

    private fun key(ctx: Context, g: Gate): LayoutElementBuilders.LayoutElement {
        val open = g.stato == "aperto"
        // il tocco ridisegna il riquadro con id "go:<accesso>": il comando parte in onTileRequest
        val launch = ActionBuilders.LoadAction.Builder().build()
        val mods = ModifiersBuilders.Modifiers.Builder()
            .setBackground(ModifiersBuilders.Background.Builder()
                .setColor(argb(if (open) 0xFFFFC93C.toInt() else 0xFF1C2226.toInt()))
                .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(24f)).build()).build())
            .setClickable(ModifiersBuilders.Clickable.Builder().setId("go:" + g.key).setOnClick(launch).build())
            .build()
        val fg = if (open) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
        val sub = if (open) 0xFF111111.toInt() else if (!g.online) 0xFF6B7479.toInt() else 0xFF8A9599.toInt()
        return LayoutElementBuilders.Box.Builder().setWidth(dp(84f)).setHeight(dp(50f)).setModifiers(mods)
            .addContent(LayoutElementBuilders.Column.Builder()
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .addContent(txt(g.label, 14f, fg))
                .addContent(txt(cmd(ctx, g.key) ?: if (!g.online) "non in linea" else g.stato ?: "", 10f, sub))
                .build())
            .build()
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
