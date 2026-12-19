package me.synology.davidevinavil.casa

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Widget singoli 1x1 della schermata Home:
 *  - Accesso singolo: un pulsante di un cancello (relay o Bluetooth); il tocco
 *    lo comanda col nome dell'account; bordo giallo se il relay lo da' aperto.
 *  - Sensore: temperatura e umidita' di un dispositivo; il tocco apre Sensori.
 * Cosa mostrano si sceglie aggiungendoli (WidgetSetup). Valori e stato si
 * rileggono dal relay ogni 30 minuti (minimo di Android), all'apertura
 * dell'app e dopo un comando; sotto c'e' l'ora dell'ultima lettura.
 */
private val main1 = Handler(Looper.getMainLooper())

object W1 {
    private fun p(ctx: Context) = ctx.getSharedPreferences("w1", Context.MODE_PRIVATE)
    fun put(ctx: Context, id: Int, vararg kv: Pair<String, String>) {
        val e = p(ctx).edit(); kv.forEach { (k, v) -> e.putString("$id.$k", v) }; e.apply()
    }
    fun get(ctx: Context, id: Int, k: String): String? = p(ctx).getString("$id.$k", null)
    fun drop(ctx: Context, id: Int) {
        val e = p(ctx).edit(); p(ctx).all.keys.filter { it.startsWith("$id.") }.forEach { e.remove(it) }; e.apply()
    }
    fun now(): String = SimpleDateFormat("HH:mm", Locale.ITALY).format(Date())
    fun num(v: Double) = if (v == Math.floor(v) && Math.abs(v) < 1000) "%.0f".format(Locale.ITALY, v) else "%.1f".format(Locale.ITALY, v)

    /** Tutti i widget singoli: rilettura dal relay (all'apertura dell'app). */
    fun refreshAll(ctx: Context) {
        GateOneWidget.refresh(ctx)
        SensorWidget.refresh(ctx)
    }

    fun openApp(ctx: Context, req: Int, tab: String?): PendingIntent =
        PendingIntent.getActivity(ctx, req, Intent(ctx, MainActivity::class.java).apply { tab?.let { putExtra("tab", it) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

// ── accesso singolo ───────────────────────────────────────

class GateOneWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it, null)) }
        thread { read(ctx) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    override fun onReceive(ctx: Context, i: Intent) {
        super.onReceive(ctx, i)
        if (i.action != ACTION) return
        val id = i.getIntExtra("w", 0)
        val dev = W1.get(ctx, id, "dev") ?: return
        val b = GateBtn(dev, W1.get(ctx, id, "devName") ?: "", W1.get(ctx, id, "az") ?: return)
        val app = ctx.applicationContext as CasaApp
        val cookie = Relay.cookie()
        val who = app.store.who
        show(ctx, id, "invio…")
        val pr = goAsync()
        thread {
            val err = try { openGateBtn(app, b, cookie, who) } catch (e: Exception) { "non riuscito" }
            main1.post {
                show(ctx, id, if (err == null) "inviato ✓" else "non riuscito")
                if (err != null) Toast.makeText(ctx, "${b.label}: $err", Toast.LENGTH_SHORT).show()
                pr.finish()
                // lo stato cambia dopo qualche secondo (il cancello si muove)
                main1.postDelayed({ refresh(ctx) }, 5000)
            }
        }
    }

    companion object {
        const val ACTION = "me.synology.davidevinavil.casa.GATE1"

        private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, GateOneWidget::class.java))

        fun refresh(ctx: Context) { if (ids(ctx).isNotEmpty()) thread { read(ctx) } }

        /** Stato dal relay (fuori dal thread principale). */
        fun read(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val l = Relay.gateList(Relay.cookie())
            ids.forEach { id ->
                val dev = W1.get(ctx, id, "dev") ?: return@forEach
                if (l != null && !dev.startsWith("bt:")) {
                    val g = l.firstOrNull { it.id == dev }
                    W1.put(ctx, id, "st" to (g?.stati?.get(W1.get(ctx, id, "az")) ?: ""), "at" to W1.now())
                }
            }
            main1.post { val mgr = AppWidgetManager.getInstance(ctx); ids.forEach { mgr.updateAppWidget(it, views(ctx, it, null)) } }
        }

        fun show(ctx: Context, id: Int, msg: String?) =
            AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id, msg))

        fun views(ctx: Context, id: Int, msg: String?): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_one)
            val az = W1.get(ctx, id, "az")
            v.setViewVisibility(R.id.w_ic, View.VISIBLE)
            v.setViewVisibility(R.id.w_big, View.GONE)
            if (az == null) {
                v.setTextViewText(R.id.w_sub, "da scegliere")
                v.setTextViewText(R.id.w_name, "")
                return v
            }
            val st = W1.get(ctx, id, "st") ?: ""
            val open = st == "aperto"
            v.setInt(R.id.w_root, "setBackgroundResource", if (open) R.drawable.widget_bg_open else R.drawable.widget_bg)
            v.setTextViewText(R.id.w_sub, msg ?: st)
            v.setTextColor(R.id.w_sub, if (open && msg == null) 0xFFE7C12C.toInt() else 0xFF8A9599.toInt())
            v.setTextViewText(R.id.w_name, az.replaceFirstChar { it.uppercase() })
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getBroadcast(ctx, id,
                Intent(ctx, GateOneWidget::class.java).setAction(ACTION).putExtra("w", id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return v
        }
    }
}

// ── sensore singolo ───────────────────────────────────────

class SensorWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it)) }
        thread { read(ctx) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    companion object {
        private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, SensorWidget::class.java))

        fun refresh(ctx: Context) { if (ids(ctx).isNotEmpty()) thread { read(ctx) } }

        /** Temperatura e umidita' da /_list (fuori dal thread principale). */
        fun read(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val raw = Relay.listRaw(Relay.cookie()) ?: return
            val l = Relay.parseList(raw)
            ids.forEach { id ->
                val d = l.firstOrNull { it.id == W1.get(ctx, id, "dev") } ?: return@forEach
                W1.put(ctx, id, "t" to (d.cur?.let { W1.num(it) } ?: ""), "h" to (d.hum?.let { W1.num(it) } ?: ""),
                    "name" to d.name, "at" to W1.now())
            }
            main1.post { val mgr = AppWidgetManager.getInstance(ctx); ids.forEach { mgr.updateAppWidget(it, views(ctx, it)) } }
        }

        fun views(ctx: Context, id: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_one)
            v.setViewVisibility(R.id.w_ic, View.GONE)
            v.setViewVisibility(R.id.w_big, View.VISIBLE)
            val t = W1.get(ctx, id, "t")
            if (W1.get(ctx, id, "dev") == null) {
                v.setTextViewText(R.id.w_big, "--")
                v.setTextViewText(R.id.w_sub, "da scegliere")
                v.setTextViewText(R.id.w_name, "")
            } else {
                v.setTextViewText(R.id.w_big, if (t.isNullOrBlank()) "--" else "$t°")
                val h = W1.get(ctx, id, "h")
                v.setTextViewText(R.id.w_sub, listOfNotNull(h?.takeIf { it.isNotBlank() }?.let { "$it%" }, W1.get(ctx, id, "at")).joinToString(" · "))
                v.setTextViewText(R.id.w_name, W1.get(ctx, id, "name") ?: "")
            }
            v.setOnClickPendingIntent(R.id.w_root, W1.openApp(ctx, 1000 + id, "SENS"))
            return v
        }
    }
}

// ── scelta del contenuto, aggiungendo il widget ───────────

class WidgetSetup : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val mgr = AppWidgetManager.getInstance(this)
        val gate = mgr.getAppWidgetInfo(id)?.provider?.className?.endsWith("GateOneWidget") == true
        val app = application as CasaApp
        val cookie = Relay.cookie()

        fun done() {
            if (gate) GateOneWidget.show(this, id, null) else mgr.updateAppWidget(id, SensorWidget.views(this, id))
            thread { if (gate) GateOneWidget.read(this) else SensorWidget.read(this) }
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }

        setContent {
            ClimaTheme {
                // (titolo, sotto, azione)
                var items by remember { mutableStateOf<List<Triple<String, String, () -> Unit>>?>(null) }
                LaunchedEffect(Unit) {
                    items = withContext(Dispatchers.IO) {
                        if (gate) {
                            val rel = try { Relay.gates(cookie) } catch (e: Exception) { emptyList() }
                            // Bluetooth solo per i cancelli che il relay non ha
                            val bt = btGateBtns(app.store).filter { b -> rel.none { it.devName.trim().equals(b.devName.trim(), true) && it.azione == b.azione } }
                            (rel + bt).map { b ->
                                Triple(b.label, b.devName + if (b.dev.startsWith("bt:")) " · Bluetooth" else "") {
                                    W1.drop(this@WidgetSetup, id)
                                    W1.put(this@WidgetSetup, id, "dev" to b.dev, "devName" to b.devName, "az" to b.azione)
                                    done()
                                }
                            }
                        } else {
                            Relay.parseList(Relay.listRaw(cookie)).filter { it.cur != null }.map { d ->
                                Triple(d.name, (d.cur?.let { W1.num(it) + "°" } ?: "") + (d.hum?.let { " · " + W1.num(it) + "%" } ?: "") + " · " + d.id) {
                                    W1.drop(this@WidgetSetup, id)
                                    W1.put(this@WidgetSetup, id, "dev" to d.id, "name" to d.name)
                                    done()
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxSize().background(pal.bg).statusBarsPadding().padding(18.dp).verticalScroll(rememberScrollState())) {
                    Text(if (gate) "Quale accesso?" else "Quale sensore?", color = pal.text, fontSize = 20.sp, modifier = Modifier.padding(bottom = 14.dp))
                    val l = items
                    when {
                        l == null -> Text("carico…", color = pal.muted, fontSize = 14.sp)
                        l.isEmpty() -> Text(if (gate) "Nessun accesso: entra in Casa con il tuo account (o abbina un cancello Bluetooth)."
                            else "Nessun sensore: entra in Casa con il tuo account.", color = pal.muted, fontSize = 14.sp)
                        else -> l.forEach { (t, s, go) ->
                            WidgetPickRow(t, s, if (gate) Icons.gate else Icons.gauge, go)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetPickRow(title: String, sub: String, icon: List<IconPart>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(R_CARD)).background(pal.card)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SvgIcon(icon, pal.value, 22.dp)
        Column(Modifier.weight(1f)) {
            Text(title, color = pal.text, fontSize = 17.sp, maxLines = 1)
            Text(sub, color = pal.muted, fontSize = 13.sp, maxLines = 1)
        }
    }
}
