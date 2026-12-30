package me.synology.davidevinavil.launcher

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.BatteryManager
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Batteria dell'orologio: livello letto ogni 15 minuti (lavoro di sistema,
 * niente rete) e tenuto per 48 ore, piu' il momento dell'ultima ricarica:
 * quando l'orologio e' stato tolto dal caricatore (visto alla prima lettura
 * dopo, entro 15 min) o acceso, se ha caricato da spento.
 */
object Batt {
    data class S(val t: Long, val lvl: Int, val plug: Boolean)

    private const val KEEP = 48 * 3600_000L
    private const val RISE = 5 // punti in piu' che sono una ricarica e non un assestamento della misura
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("batt", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<S> = (p(ctx).getString("l", "") ?: "").split(';').mapNotNull {
        val f = it.split(',')
        if (f.size == 3) S(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toIntOrNull() ?: return@mapNotNull null, f[2] == "1") else null
    }

    /** Fine dell'ultima ricarica (0 = non ancora vista). */
    fun off(ctx: Context) = p(ctx).getLong("off", 0)

    /** Livello e caricatore adesso, annotati. */
    @Synchronized fun sample(ctx: Context): S? {
        val i = ctx.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (lvl < 0 || sc <= 0) return null
        val now = System.currentTimeMillis()
        val s = S(now, lvl * 100 / sc, i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        val l = all(ctx).filter { now - it.t < KEEP }.toMutableList()
        val e = p(ctx).edit()
        val last = l.lastOrNull()
        // se una lettura e' appena stata fatta (scheda aperta) si sostituisce
        if (last != null && now - last.t < 5 * 60_000L && last.plug == s.plug) l[l.size - 1] = s else l += s
        val before = off(ctx)
        val after = charged(l, before, now - SystemClock.elapsedRealtime())
        if (after != before) e.putLong("off", after)
        e.putString("l", l.joinToString(";") { "${it.t},${it.lvl},${if (it.plug) 1 else 0}" }).apply()
        return s
    }

    /**
     * Fine dell'ultima ricarica, guardando le letture. Da spento l'orologio non legge niente:
     * vale come ricaricato se si accende al 100% o se il livello e' salito senza vedere il caricatore.
     */
    fun charged(l: List<S>, off: Long, boot: Long): Long {
        var r = off
        val first = l.firstOrNull() ?: return r
        if (l.size == 1 && r == 0L && !first.plug && first.lvl == 100) r = boot
        for (i in 1 until l.size) {
            val a = l[i - 1]; val b = l[i]
            if (a.t < r || b.plug) continue
            val on = boot > a.t && boot <= b.t // acceso tra queste due letture
            if (a.plug) r = b.t
            else if (b.lvl - a.lvl >= RISE || b.lvl == 100 && (on || a.lvl < 100)) r = if (on) boot else b.t
        }
        return r
    }

    fun schedule(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("batt", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BattWork>(15, TimeUnit.MINUTES).build())
    }

    /** "9 h 40 min" */
    fun dur(ms: Long): String {
        val m = ms / 60_000
        return if (m < 60) "$m min" else if (m < 48 * 60) "${m / 60} h ${m % 60} min" else "${m / 1440} g ${m / 60 % 24} h"
    }

    /** Grafico delle ultime 24 ore: livello in verde, ricariche in verde scuro, righe al 100% e 50%. */
    fun chart(list: List<S>, w: Int, h: Int, now: Long = System.currentTimeMillis()): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val span = 24 * 3600_000L
        val t0 = now - span
        fun x(t: Long) = ((t - t0).toFloat() / span * w).coerceIn(0f, w.toFloat())
        val top = h * 0.05f; val bot = h - 2f
        fun y(l: Int) = bot - (bot - top) * l / 100f
        val pts = list.filter { it.t >= t0 - 15 * 60_000L }
        val fill = Paint().apply { color = 0xFF1F3D2A.toInt() }
        for (i in pts.indices) if (pts[i].plug) {
            val end = if (i + 1 < pts.size) pts[i + 1].t else now
            c.drawRect(x(pts[i].t), 0f, x(end), h.toFloat(), fill)
        }
        val grid = Paint().apply { color = 0xFF2A2A2A.toInt(); strokeWidth = 1.5f }
        c.drawLine(0f, y(100), w.toFloat(), y(100), grid); c.drawLine(0f, y(50), w.toFloat(), y(50), grid)
        c.drawLine(0f, bot, w.toFloat(), bot, Paint().apply { color = 0xFF555555.toInt(); strokeWidth = 2f })
        if (pts.isNotEmpty()) {
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4CC38A.toInt(); style = Paint.Style.STROKE; strokeWidth = h / 22f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
            val path = Path()
            pts.forEachIndexed { i, s -> if (i == 0) path.moveTo(x(s.t), y(s.lvl)) else path.lineTo(x(s.t), y(s.lvl)) }
            if (pts.size == 1) path.lineTo(x(pts[0].t) + 1f, y(pts[0].lvl))
            c.drawPath(path, line)
        }
        return b
    }
}

class BattWork(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        Batt.sample(applicationContext)
        try { androidx.wear.tiles.TileService.getUpdater(applicationContext).requestUpdate(BattTile::class.java) } catch (e: Exception) { }
        return Result.success()
    }
}
