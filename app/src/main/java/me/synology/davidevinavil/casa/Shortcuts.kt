package me.synology.davidevinavil.casa

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

private val main = Handler(Looper.getMainLooper())

/**
 * Apre un pulsante degli Accessi (fuori dal thread principale).
 * "bt:<indirizzo>": via Bluetooth. Gli altri via relay; se il relay non
 * si raggiunge (comando di sicuro non partito) e lo stesso cancello (stesso
 * nome) e' abbinato via Bluetooth, si prova quello. null se riuscito,
 * altrimenti il motivo.
 */
fun openGateBtn(app: CasaApp, b: GateBtn, cookie: String?, who: String): String? {
    if (b.dev.startsWith("bt:")) return runBlocking { app.gates.open(b.dev.removePrefix("bt:"), b.azione, who, 8000) }
    val err = Relay.open(cookie, b, who) ?: return null
    if (err !in Relay.NOT_SENT) return err      // il comando potrebbe essere partito: niente secondo impulso
    val g = app.store.gates.value.firstOrNull { it.name.trim().equals(b.devName.trim(), ignoreCase = true) && b.azione in it.azioni }
        ?: return err
    return runBlocking { app.gates.open(g.address, b.azione, who, 8000) }?.let { err }
}

/**
 * Stato dei cancelli nei widget (Accessi 4x1 e Accesso singolo), una sola
 * lettura del relay per tutti. Dopo un comando si rilegge a 4, 10, 15, 30 s e
 * poi ogni minuto per qualche minuto (il cancello impiega un po' ad aprirsi e
 * chiudersi); finche' qualcosa risulta aperto si continua ogni minuto, fino a
 * 15 minuti. Altrimenti: all'apertura dell'app e ogni 30 minuti (Android).
 */
object GatePoll {
    private val DELAYS = longArrayOf(4000, 10000, 15000, 30000)
    @Volatile private var until = 0L
    @Volatile private var running = false

    private fun any(ctx: Context): Boolean {
        val m = AppWidgetManager.getInstance(ctx)
        return m.getAppWidgetIds(ComponentName(ctx, GateWidget::class.java)).isNotEmpty() ||
            m.getAppWidgetIds(ComponentName(ctx, GateOneWidget::class.java)).isNotEmpty()
    }

    /** minutes = 0: una lettura (e si continua solo se qualcosa e' aperto). */
    fun kick(ctx0: Context, minutes: Int = 3) {
        val ctx = ctx0.applicationContext
        if (!any(ctx)) return
        until = maxOf(until, System.currentTimeMillis() + minutes * 60_000L)
        if (running) return
        running = true
        step(ctx, 0)
    }

    private fun step(ctx: Context, n: Int) {
        thread {
            val l = try { Relay.gateList(Relay.cookie()) } catch (e: Exception) { null }
            if (l != null) { GateWidget.apply(ctx, l); GateOneWidget.apply(ctx, l) }
            val open = l?.any { g -> g.stati.values.any { it == "aperto" } } == true
            main.post {
                val now = System.currentTimeMillis()
                val go = now < until || (open && now < until + 15 * 60_000L)
                if (go) main.postDelayed({ step(ctx, n + 1) }, if (n < DELAYS.size) DELAYS[n] else 60_000L)
                else running = false
            }
        }
    }
}

/** Pulsanti dei cancelli Bluetooth abbinati, per le scorciatoie. */
fun btGateBtns(store: Store): List<GateBtn> =
    store.gates.value.flatMap { g -> g.azioni.map { GateBtn("bt:" + g.address, g.name, it) } }

/** Dopo aver cambiato le scorciatoie: aggiorna riquadri e widget. */
fun refreshShortcuts(ctx: Context) {
    GateWidget.refreshAll(ctx)
    listOf(GateTile1::class.java, GateTile2::class.java, GateTile3::class.java).forEach {
        try { TileService.requestListeningState(ctx, ComponentName(ctx, it)) } catch (_: Exception) {}
    }
}

// ── impostazioni rapide ───────────────────────────────────

/**
 * Riquadro n: apre il pulsante degli Accessi assegnato. A telefono bloccato
 * chiede prima di sbloccarlo (unlockAndRun): un cancello non si apre dal blocco schermo.
 */
abstract class GateTile(private val n: Int) : TileService() {
    private val store get() = (application as CasaApp).store

    override fun onStartListening() = show(null)

    private fun show(sub: String?, active: Boolean = false) {
        val t = qsTile ?: return
        val s = store.slot(n)
        t.label = s?.label ?: "Accesso $n"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = sub ?: if (s == null) "da scegliere" else s.devName
        t.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
    }

    override fun onClick() {
        val s = store.slot(n)
        if (s == null) { openApp(); return }
        if (isLocked) unlockAndRun { go(s) } else go(s)
    }

    private fun go(s: GateBtn) {
        show("invio…", active = true)
        val cookie = Relay.cookie()
        val who = store.who
        thread {
            val err = openGateBtn(application as CasaApp, s, cookie, who)
            main.post {
                show(if (err == null) "inviato ✓" else err, active = err == null)
                main.postDelayed({ show(null) }, 3000)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("tab", "SCORC")
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, n, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else startActivityAndCollapse(i)
    }
}

class GateTile1 : GateTile(1)
class GateTile2 : GateTile(2)
class GateTile3 : GateTile(3)

// ── widget della schermata Home ───────────────────────────

/**
 * Widget Accessi 4x1: fino a 4 pulsanti scelti aggiungendolo (WidgetSetup);
 * un widget messo prima di questa scelta mostra le scorciatoie 1-3. Pulsante
 * giallo con "aperto" se il relay lo da' aperto.
 */
class GateWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it, emptyMap())) }
        readStates(ctx)
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    override fun onReceive(ctx: Context, i: Intent) {
        super.onReceive(ctx, i)
        if (i.action != ACTION) return
        val w = i.getIntExtra("w", 0)
        val n = i.getIntExtra("n", 0)
        val s = btns(ctx, w).getOrNull(n - 1) ?: return
        val store = (ctx.applicationContext as CasaApp).store
        val cookie = Relay.cookie()
        val who = store.who
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.updateAppWidget(w, views(ctx, w, mapOf(n to "…")))
        val pr = goAsync()
        thread {
            val err = openGateBtn(ctx.applicationContext as CasaApp, s, cookie, who)
            main.post {
                mgr.updateAppWidget(w, views(ctx, w, mapOf(n to if (err == null) "✓" else "✕")))
                Toast.makeText(ctx, if (err == null) "${s.label}: inviato" else "${s.label}: $err", Toast.LENGTH_SHORT).show()
                main.postDelayed({ refreshAll(ctx) }, 2500)
                GatePoll.kick(ctx)   // il cancello si muove: stato riletto piu' volte
                pr.finish()
            }
        }
    }

    companion object {
        const val ACTION = "me.synology.davidevinavil.casa.GATE"
        private val IDS = intArrayOf(R.id.g1, R.id.g2, R.id.g3, R.id.g4)
        /** Stato dei pulsanti dal relay ("<dispositivo>|<azione>" -> aperto/chiuso): aperto = giallo. */
        @Volatile private var states: Map<String, String> = emptyMap()

        /** Pulsanti di un widget: quelli scelti ("btns": dispositivo|nome|azione per riga) o le scorciatoie 1-3. */
        fun btns(ctx: Context, w: Int): List<GateBtn> {
            val saved = W1.get(ctx, w, "btns")
            if (saved != null) return saved.split("\n").mapNotNull { l ->
                val p = l.split("|"); if (p.size == 3) GateBtn(p[0], p[1], p[2]) else null
            }.take(4)
            val store = (ctx.applicationContext as CasaApp).store
            return (1..3).mapNotNull { store.slot(it) }
        }

        fun save(ctx: Context, w: Int, l: List<GateBtn>) =
            W1.put(ctx, w, "btns" to l.take(4).joinToString("\n") { it.dev + "|" + it.devName.replace("|", " ") + "|" + it.azione })

        /** Rilegge lo stato dal relay (all'apertura dell'app, ogni 30 minuti, dopo un comando). */
        fun readStates(ctx: Context) = GatePoll.kick(ctx, 0)

        /** Stato appena letto (GatePoll): aggiorna i widget Accessi. */
        fun apply(ctx: Context, l: List<RelayGate>) {
            states = l.flatMap { g -> g.stati.map { (k, v) -> "${g.id}|$k" to v } }.toMap()
            main.post { refreshAll(ctx) }
        }

        fun refreshAll(ctx: Context, marks: Map<Int, String> = emptyMap()) {
            val mgr = AppWidgetManager.getInstance(ctx)
            mgr.getAppWidgetIds(ComponentName(ctx, GateWidget::class.java)).forEach { mgr.updateAppWidget(it, views(ctx, it, marks)) }
        }

        fun views(ctx: Context, w: Int, marks: Map<Int, String>): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_gates)
            val l = btns(ctx, w)
            for (n in 1..4) {
                val id = IDS[n - 1]
                val s = l.getOrNull(n - 1)
                if (s == null) { v.setViewVisibility(id, View.GONE); continue }
                v.setViewVisibility(id, View.VISIBLE)
                val open = states["${s.dev}|${s.azione}"] == "aperto"
                v.setTextViewText(id, marks[n]?.let { "$it ${s.label}" } ?: if (open) "● ${s.label}\naperto" else s.label)
                v.setTextColor(id, if (open && marks[n] == null) 0xFFE7C12C.toInt() else 0xFF2FC0FF.toInt())
                // disegno dell'accesso sopra il nome: aperto (giallo) o chiuso (azzurro)
                v.setTextViewCompoundDrawables(id, 0, gateRes(s.azione, open), 0, 0)
                val pi = PendingIntent.getBroadcast(ctx, w * 10 + n,
                    Intent(ctx, GateWidget::class.java).setAction(ACTION).putExtra("w", w).putExtra("n", n),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                v.setOnClickPendingIntent(id, pi)
            }
            v.setViewVisibility(R.id.empty, if (l.isNotEmpty()) View.GONE else View.VISIBLE)
            if (l.isEmpty()) v.setOnClickPendingIntent(R.id.empty, PendingIntent.getActivity(ctx, 0,
                Intent(ctx, MainActivity::class.java).putExtra("tab", "SCORC"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}
