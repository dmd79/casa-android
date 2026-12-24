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
    override fun onTileEnterEvent(e: androidx.wear.tiles.EventBuilders.TileEnterEvent) = TK.enter(applicationContext, javaClass)

    override fun onTileRequest(req: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val ctx = applicationContext
        val p = Api.prefs(ctx)
        val id = TK.clicked(ctx, req)   // solo un tocco nuovo (l'ultimo id toccato si ripete negli aggiornamenti)
        // tocco su un pulsante: il comando parte da qui, senza aprire altre pagine
        if (id.startsWith("go:")) fire(ctx, id.substring(3))
        // stesso ordine dell'elenco dell'app (⚙ → Elementi dell'elenco)
        val all = S.parseGates(p.getString("gates", null)).let { gs ->
            HomeList.sort(ctx, gs.map { "g:" + it.key }).filter { it !in HomeList.hidden(ctx) }.mapNotNull { k -> gs.firstOrNull { "g:" + it.key == k } } }
        val pages = (all.size + 8) / 9
        var page = p.getInt("gt_pg", 0).let { if (pages == 0) 0 else it.mod(pages) }
        if (id == "n" && pages > 1) { page = (page + 1).mod(pages); p.edit().putInt("gt_pg", page).apply() }
        // stato riletto prima di disegnare (se l'ultima lettura ha piu' di 5 s): si vede quello vero
        return TK.later {
            val r0 = System.currentTimeMillis()
            TK.freshGates(ctx)
            val all2 = S.parseGates(p.getString("gates", null)).let { gs ->
                HomeList.sort(ctx, gs.map { "g:" + it.key }).filter { it !in HomeList.hidden(ctx) }.mapNotNull { k -> gs.firstOrNull { "g:" + it.key == k } } }
            Diag.log(ctx, "disegno Accessi (attesa " + (System.currentTimeMillis() - r0) + " ms): " + Diag.gates(all2) + (GateTile.cmdAll(ctx).let { if (it.isBlank()) "" else " [$it]" }))
            TK.tile(layout(ctx, all2.drop(page * 9).take(9), pages, page), fresh = 60 * 1000L)
        }
    }

    override fun onTileResourcesRequest(req: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> = TK.fut(TK.res())

    /** Pallini come nel riquadro Casa (fino a 6 per pagina): disegno aperto giallo / chiuso azzurro, sotto il nome o l'esito. */
    private fun layout(ctx: Context, l: List<Gate>, pages: Int, page: Int): LayoutElementBuilders.LayoutElement {
        if (!Api.hasLogin(ctx)) return TK.txt("Apri Casa sul telefono", 12f, TK.WHITE)
        if (l.isEmpty()) return TK.txt("nessun accesso", 12f, TK.WHITE)
        val c = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        c.addContent(LayoutElementBuilders.Box.Builder().setModifiers(ModifiersBuilders.Modifiers.Builder().apply { if (pages > 1) setClickable(TK.load("n")) }.build())
            .addContent(TK.txt("Accessi" + if (pages > 1) "  ${page + 1}/$pages" else "", 13f, TK.GREYC)).build())
        // fino a 6: pallini grandi; da 7 a 9 un po' piu' piccoli, per stare nello schermo rotondo
        val big = l.size <= 6
        val sz = if (big) 52f else 40f
        l.chunked(3).forEach { rowL ->
            c.addContent(TK.vs(6f))
            val r = LayoutElementBuilders.Row.Builder().setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_TOP)
            rowL.forEachIndexed { i, g ->
                if (i > 0) r.addContent(TK.hs(4f))
                val open = CasaTile.gateOpen(ctx, g)
                val m = cmd(ctx, g.key)
                // lettura vecchia (relay non raggiunto): si avvisa, lo stato mostrato potrebbe non essere vero
                val lab = m ?: if (TK.gatesOld(ctx)) "stato ?" else g.label
                val labCol = when { m == "✓" -> TK.GREENC; m != null && m != "invio…" -> TK.ORANGEC; open -> TK.YELLOWC; !g.online -> TK.DIM; else -> TK.GREYC }
                r.addContent(LayoutElementBuilders.Column.Builder().setWidth(dp(sz + 4f)).setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(TK.round(sz, TK.BG, TK.load("go:" + g.key), TK.img(CasaTile.gateImg(g.azione, open), if (big) 28f else 22f, if (open) TK.YELLOWC else TK.CYANC),
                        border = if (open) TK.YELLOWC else null))
                    .addContent(TK.vs(2f))
                    .addContent(LayoutElementBuilders.Text.Builder().setText(lab).setMaxLines(1).setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
                        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(psp(9f)).setColor(argb(labCol)).build()).build())
                    .build())
            }
            c.addContent(r.build())
        }
        return c.build()
    }

    companion object {
        val bg = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refresh(ctx: Context) { Diag.log(ctx, "chiesto ridisegno Accessi"); try { getUpdater(ctx).requestUpdate(GateTile::class.java) } catch (e: Exception) { } }

        /** Esiti in corso di tutti gli accessi, per il registro. */
        fun cmdAll(ctx: Context) = S.parseGates(Api.prefs(ctx).getString("gates", null)).mapNotNull { g -> cmd(ctx, g.key)?.let { g.label.take(10) + " " + it } }.joinToString(", ")

        /** Ultima lettura degli Accessi: si ridisegna il riquadro se e' cambiata. */
        fun store(ctx: Context, l: List<Gate>) {
            val p = Api.prefs(ctx)
            val j = S.gatesJson(l)
            val changed = p.getString("gates", null) != j
            p.edit().putString("gates", j).putLong("gates_t", System.currentTimeMillis()).apply()
            if (changed) { Diag.log(ctx, "stato cambiato: " + Diag.gates(l)); refresh(ctx); Comp.refresh(ctx); TK.refreshAll(ctx) }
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
            Diag.log(ctx, "tocco " + g.label + ": lavoro in coda")
            // Comando e rilettura dello stato in un lavoro "urgente" del sistema: un riquadro da solo
            // non tiene sveglia l'app, e Wear OS la congela pochi secondi dopo (lo stato non arrivava
            // piu' finche' non si apriva l'app). Il lavoro urgente resta attivo finche' non ha finito.
            val w = androidx.work.OneTimeWorkRequestBuilder<GateWork>()
                .setInputData(androidx.work.workDataOf("k" to key))
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("gate_$key", androidx.work.ExistingWorkPolicy.REPLACE, w)
        }

        /** Il lavoro vero: comando, esito nel riquadro, stato riletto ogni secondo per 15 s e poi piu' di rado. */
        internal suspend fun run(ctx: Context, key: String) {
            val p = Api.prefs(ctx)
            val g = S.parseGates(p.getString("gates", null)).firstOrNull { it.key == key } ?: return
            Diag.log(ctx, "lavoro partito, comando " + g.label + " al relay")
            val c0 = System.currentTimeMillis()
            val e = Api.open(ctx, g)
            Diag.log(ctx, "risposta relay " + g.label + ": " + (e ?: "ok") + " (" + (System.currentTimeMillis() - c0) + " ms)")
            Haptic.result(ctx, e)
            p.edit().putString("cm_$key", if (e == null) "✓" else "non riuscito").putLong("cm_t_$key", System.currentTimeMillis()).apply()
            redraw(ctx)
            val t0 = System.currentTimeMillis()
            var cleared = false
            for (t in List(15) { 1000L } + listOf(2000L, 3000L, 5000L, 10000L, 20000L)) {
                delay(t)
                try { S.load(ctx) } catch (x: Exception) { }
                if (!cleared && System.currentTimeMillis() - t0 > (if (e == null) 2500 else 4000)) {
                    p.edit().remove("cm_$key").apply(); cleared = true; redraw(ctx)
                }
            }
        }

        private var follow: Job? = null
        /** Dopo un comando: stato riletto mentre il cancello si muove. */
        /** Dopo un comando: si rilegge ogni secondo per 12 s, poi piu' di rado. */
        fun follow(ctx: Context) {
            follow?.cancel()
            Urgent.run(ctx, "follow") { for (t in List(12) { 1000L } + listOf(2000L, 3000L, 5000L, 10000L, 30000L)) { delay(t); S.load(ctx) } }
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
        // riaperta dall'elenco delle app recenti: nessun comando
        if (intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) { finish(); return }
        val ctx = applicationContext
        Urgent.run(ctx, "tap_" + g.key) {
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

/** Comando da un riquadro, eseguito come lavoro urgente (vedi GateTile.fire). */
class GateWork(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        GateTile.run(applicationContext, inputData.getString("k") ?: return Result.success())
        return Result.success()
    }
    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo = fgInfo(applicationContext)

    companion object {
        // sotto Android 12 un lavoro urgente deve mostrare una notifica; da 12 in poi non serve
        fun fgInfo(ctx: Context): androidx.work.ForegroundInfo {
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel("cmd", "Comandi", android.app.NotificationManager.IMPORTANCE_LOW))
            val n = android.app.Notification.Builder(ctx, "cmd").setContentTitle("Casa").setContentText("aggiornamento in corso")
                .setSmallIcon(R.drawable.ic_gate).build()
            return androidx.work.ForegroundInfo(7, n)
        }
    }
}

/**
 * Lavori da fare anche con l'app non in primo piano (riquadri, complicazioni,
 * notifiche): come "lavoro urgente" di sistema Wear OS non li congela a meta'.
 * Stesso nome = il lavoro nuovo sostituisce quello in attesa.
 */
object Urgent {
    private val tasks = java.util.concurrent.ConcurrentHashMap<String, suspend () -> Unit>()
    fun run(ctx: Context, name: String, block: suspend () -> Unit) {
        tasks[name] = block
        androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork(name, androidx.work.ExistingWorkPolicy.REPLACE,
            androidx.work.OneTimeWorkRequestBuilder<UrgentWork>().setInputData(androidx.work.workDataOf("n" to name))
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
    }
    internal fun take(name: String) = tasks.remove(name)
}

class UrgentWork(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        try { Urgent.take(inputData.getString("n") ?: "")?.invoke() } catch (e: Exception) { }
        return Result.success()
    }
    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo = GateWork.fgInfo(applicationContext)
}
