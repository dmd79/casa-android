package me.synology.davidevinavil.casa

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Widget 2x2 della schermata Home:
 *  - Termostato: temperatura, obiettivo, stato (riscalda / in attesa / spento), − e +.
 *  - Climatizzatore: temperatura della stanza, obiettivo, modo, accensione, − e +.
 *  - Sensori: fino a 4 sensori a scelta.
 *  - Telecamera: ultima foto da Frigate; il tocco apre il live nell'app.
 * I comandi passano dal relay con l'account (stessi permessi dell'app: con
 * "Vede" il relay li rifiuta e il widget lo dice). Valori riletti ogni 30
 * minuti, all'apertura dell'app e 2 secondi dopo un comando.
 */
private val main2 = Handler(Looper.getMainLooper())

private object Dev {
    /** Comando a un dispositivo attraverso il relay (come la sua pagina): null se riuscito. */
    fun post(id: String, path: String): String? = try {
        // tolto il dispositivo aperto per ultimo nell'app (bt_a): il relay userebbe quello
        val ck = ((Relay.cookie() ?: "").split(";").map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("bt_a=") } + "bt_a=$id").joinToString("; ")
        val c = (URL(Relay.api() + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 4000; readTimeout = 8000
            setRequestProperty("Cookie", ck); setRequestProperty("Connection", "close")
            doOutput = true; setFixedLengthStreamingMode(0)
        }
        c.outputStream.close()
        val code = c.responseCode
        c.disconnect()
        when (code) { in 200..299 -> null; 401 -> "apri Casa ed entra"; 403 -> "non hai il permesso"; else -> "non riuscito ($code)" }
    } catch (e: Exception) { "relay non raggiungibile" }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun t1(v: Double) = "%.1f".format(Locale.ITALY, v)

    /** Rilegge /_list e aggiorna i widget di un tipo (fuori dal thread principale). */
    fun readList(ctx: Context): List<RelayDev>? = Relay.listRaw(Relay.cookie())?.let { Relay.parseList(it) }
}

// ── termostato e climatizzatore ───────────────────────────

abstract class DevWidget(private val ac: Boolean) : AppWidgetProvider() {
    abstract val cls: Class<out DevWidget>
    abstract val action: String

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it)) }
        thread { read(ctx) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, cls))

    fun read(ctx: Context) {
        val ids = ids(ctx)
        if (ids.isEmpty()) return
        val l = Dev.readList(ctx) ?: return
        ids.forEach { id ->
            val d = l.firstOrNull { it.id == W1.get(ctx, id, "dev") } ?: return@forEach
            W1.put(ctx, id, "name" to d.name, "cur" to (d.cur?.let { Dev.t1(it) } ?: ""), "tgt" to (d.tgt?.toString() ?: ""),
                "hum" to (d.hum?.let { W1.num(it) } ?: ""), "mode" to d.mode.lowercase(), "on" to d.online.toString(),
                "heat" to d.heat.toString(), "ch" to (d.ch?.toString() ?: ""), "flame" to (d.flame?.toString() ?: ""), "at" to W1.now())
            if (ac && d.mode.isNotBlank() && !d.mode.equals("off", true)) W1.put(ctx, id, "last" to d.mode.uppercase())
        }
        main2.post { val m = AppWidgetManager.getInstance(ctx); ids.forEach { m.updateAppWidget(it, views(ctx, it)) } }
    }

    override fun onReceive(ctx: Context, i: Intent) {
        super.onReceive(ctx, i)
        if (i.action != action) return
        val id = i.getIntExtra("w", 0)
        val dev = W1.get(ctx, id, "dev") ?: return
        val k = i.getStringExtra("k") ?: return
        val tgt = W1.get(ctx, id, "tgt")?.toDoubleOrNull()
        val path: String
        if (ac) {
            val climate = "/climate/" + Dev.enc("Haier hOn Climate") + "/set"
            path = when (k) {
                "p" -> {
                    val off = (W1.get(ctx, id, "mode") ?: "off") == "off"
                    val m = if (off) (W1.get(ctx, id, "last") ?: "COOL") else "OFF"
                    W1.put(ctx, id, "mode" to m.lowercase())
                    "$climate?mode=$m"
                }
                else -> {
                    val v = ((tgt ?: 24.0) + if (k == "+") 1.0 else -1.0).coerceIn(16.0, 30.0)
                    W1.put(ctx, id, "tgt" to v.toString())
                    "$climate?target_temperature=" + "%.1f".format(Locale.ROOT, v)
                }
            }
        } else {
            val v = ((tgt ?: 20.0) + if (k == "+") 0.5 else -0.5).coerceIn(5.0, 30.0)
            W1.put(ctx, id, "tgt" to v.toString())
            path = "/number/" + Dev.enc("Target temperature proxy") + "/set?value=" + "%.1f".format(Locale.ROOT, v)
        }
        AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id, "invio…"))
        thread {
            val err = Dev.post(dev, path)
            main2.post {
                AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id, if (err == null) "inviato ✓" else err))
                if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
                main2.postDelayed({ thread { read(ctx) } }, 2000)
            }
        }
    }

    fun views(ctx: Context, id: Int, msg: String? = null): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_dev)
        v.setViewVisibility(R.id.b_power, if (ac) View.VISIBLE else View.GONE)
        if (W1.get(ctx, id, "dev") == null) {
            v.setTextViewText(R.id.w_name, if (ac) "Climatizzatore" else "Termostato")
            v.setTextViewText(R.id.w_big, "--")
            v.setTextViewText(R.id.w_sub, "da scegliere")
            return v
        }
        val cur = W1.get(ctx, id, "cur").orEmpty()
        val tgt = W1.get(ctx, id, "tgt")?.toDoubleOrNull()
        val mode = W1.get(ctx, id, "mode").orEmpty()
        val online = W1.get(ctx, id, "on") != "false"
        v.setTextViewText(R.id.w_name, W1.get(ctx, id, "name").orEmpty())
        v.setTextViewText(R.id.w_big, if (cur.isBlank()) "--" else "$cur°")
        val (st, col) = when {
            !online -> "non collegato" to 0xFF6B7479.toInt()
            ac -> when (mode) {
                "off", "" -> "spento" to 0xFF6B7479.toInt()
                "cool" -> "raffresca" to 0xFF00C6FF.toInt()
                "heat" -> "riscalda" to 0xFFFF6B35.toInt()
                "dry" -> "deumidifica" to 0xFF39D19C.toInt()
                "fan_only" -> "ventola" to 0xFFE7C12C.toInt()
                else -> "auto" to 0xFFA78BFA.toInt()
            }
            W1.get(ctx, id, "flame") == "true" -> "riscalda" to 0xFFFF281E.toInt()
            W1.get(ctx, id, "ch") == "true" || W1.get(ctx, id, "heat") == "true" -> "in attesa" to 0xFFFF8C00.toInt()
            else -> "spento" to 0xFF2F96FF.toInt()
        }
        v.setTextViewText(R.id.w_state, "● $st")
        v.setTextColor(R.id.w_state, col)
        val sub = listOfNotNull(
            tgt?.let { "obiettivo " + (if (ac) W1.num(it) else Dev.t1(it)) + "°" },
            W1.get(ctx, id, "hum")?.takeIf { it.isNotBlank() }?.let { "$it%" },
            W1.get(ctx, id, "at"),
        ).joinToString(" · ")
        v.setTextViewText(R.id.w_sub, msg ?: sub)
        if (ac) v.setInt(R.id.b_power, "setBackgroundResource", if (mode != "off" && mode.isNotEmpty()) R.drawable.widget_key_on else R.drawable.widget_key)
        fun key(view: Int, k: String, req: Int) = v.setOnClickPendingIntent(view, PendingIntent.getBroadcast(ctx, id * 10 + req,
            Intent(ctx, cls).setAction(action).putExtra("w", id).putExtra("k", k), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        key(R.id.b_minus, "-", 1); key(R.id.b_plus, "+", 2); if (ac) key(R.id.b_power, "p", 3)
        v.setOnClickPendingIntent(R.id.w_root, W1.openApp(ctx, 2000 + id, if (ac) "CLIMI" else "TERM"))
        return v
    }
}

class ThermoWidget : DevWidget(false) {
    override val cls get() = ThermoWidget::class.java
    override val action = "me.synology.davidevinavil.casa.THERMO"
}

class AcWidget : DevWidget(true) {
    override val cls get() = AcWidget::class.java
    override val action = "me.synology.davidevinavil.casa.AC"
}

// ── piu' sensori ──────────────────────────────────────────

class SensorsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it)) }
        thread { read(ctx) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    companion object {
        private val R_ROW = intArrayOf(R.id.r1, R.id.r2, R.id.r3, R.id.r4)
        private val R_N = intArrayOf(R.id.n1, R.id.n2, R.id.n3, R.id.n4)
        private val R_V = intArrayOf(R.id.v1, R.id.v2, R.id.v3, R.id.v4)

        private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, SensorsWidget::class.java))
        fun refresh(ctx: Context) { if (ids(ctx).isNotEmpty()) thread { read(ctx) } }

        fun read(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val l = Dev.readList(ctx) ?: return
            ids.forEach { id ->
                val devs = W1.get(ctx, id, "devs")?.split(",")?.filter { it.isNotBlank() } ?: return@forEach
                devs.forEachIndexed { n, dv ->
                    val d = l.firstOrNull { it.id == dv } ?: return@forEachIndexed
                    W1.put(ctx, id, "n$n" to d.name,
                        "v$n" to listOfNotNull(d.cur?.let { W1.num(it) + "°" }, d.hum?.let { W1.num(it) + "%" }).joinToString(" · "))
                }
                W1.put(ctx, id, "at" to W1.now())
            }
            main2.post { val m = AppWidgetManager.getInstance(ctx); ids.forEach { m.updateAppWidget(it, views(ctx, it)) } }
        }

        fun views(ctx: Context, id: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_sens)
            val devs = W1.get(ctx, id, "devs")?.split(",")?.filter { it.isNotBlank() } ?: emptyList()
            for (n in 0 until 4) {
                if (n >= devs.size) { v.setViewVisibility(R_ROW[n], View.GONE); continue }
                v.setViewVisibility(R_ROW[n], View.VISIBLE)
                v.setTextViewText(R_N[n], W1.get(ctx, id, "n$n") ?: devs[n])
                v.setTextViewText(R_V[n], W1.get(ctx, id, "v$n") ?: "--")
            }
            v.setTextViewText(R.id.w_at, if (devs.isEmpty()) "da scegliere" else W1.get(ctx, id, "at").orEmpty())
            v.setOnClickPendingIntent(R.id.w_root, W1.openApp(ctx, 3000 + id, "SENS"))
            return v
        }
    }
}

// ── telecamera ────────────────────────────────────────────

class CamWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { mgr.updateAppWidget(it, views(ctx, it, null)) }
        thread { read(ctx) }
    }

    override fun onDeleted(ctx: Context, ids: IntArray) { ids.forEach { W1.drop(ctx, it) } }

    companion object {
        private fun ids(ctx: Context) = AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, CamWidget::class.java))
        fun refresh(ctx: Context) { if (ids(ctx).isNotEmpty()) thread { read(ctx) } }

        /** Ultima foto (latest.jpg di Frigate, attraverso il relay), piccola: i widget hanno poca memoria. */
        fun read(ctx: Context) {
            val ids = ids(ctx)
            if (ids.isEmpty()) return
            val ck = Relay.cookie()
            ids.forEach { id ->
                val cam = W1.get(ctx, id, "cam") ?: return@forEach
                val bmp = try {
                    val c = (URL(Relay.api() + "/frigate/api/" + Dev.enc(cam) + "/latest.jpg?height=270").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000; readTimeout = 10000
                        if (!ck.isNullOrBlank()) setRequestProperty("Cookie", ck)
                    }
                    val b = if (c.responseCode == 200) c.inputStream.use { BitmapFactory.decodeStream(it) } else null
                    c.disconnect(); b
                } catch (e: Exception) { null }
                if (bmp != null) W1.put(ctx, id, "at" to W1.now())
                main2.post { AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id, bmp)) }
            }
        }

        fun views(ctx: Context, id: Int, bmp: android.graphics.Bitmap?): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_cam)
            val cam = W1.get(ctx, id, "cam")
            v.setTextViewText(R.id.w_name, W1.get(ctx, id, "name") ?: "Telecamera")
            v.setTextViewText(R.id.w_at, W1.get(ctx, id, "at").orEmpty())
            if (bmp != null) { v.setImageViewBitmap(R.id.w_img, bmp); v.setTextViewText(R.id.w_msg, "") }
            else v.setTextViewText(R.id.w_msg, if (cam == null) "da scegliere" else "")
            val i = Intent(ctx, MainActivity::class.java).apply { cam?.let { putExtra("cam", it) } }
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 4000 + id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return v
        }
    }
}

/** Tutti i widget 2x2: rilettura all'apertura dell'app. */
fun refreshWidgets2(ctx: Context) {
    val m = AppWidgetManager.getInstance(ctx)
    if (m.getAppWidgetIds(ComponentName(ctx, ThermoWidget::class.java)).isNotEmpty()) thread { ThermoWidget().read(ctx) }
    if (m.getAppWidgetIds(ComponentName(ctx, AcWidget::class.java)).isNotEmpty()) thread { AcWidget().read(ctx) }
    SensorsWidget.refresh(ctx)
    CamWidget.refresh(ctx)
}
