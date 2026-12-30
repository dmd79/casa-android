package me.synology.davidevinavil.mpd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Copertine salvate sull'orologio: per ogni album una miniatura da
 * 72 px per gli elenchi e una da 450 px per il brano in riproduzione. Si
 * salvano sempre quelle viste; con "tutto in cache" un lavoro in sottofondo,
 * solo sul Wi-Fi dell'orologio, le scarica tutte e poi solo quelle nuove.
 */
object Covers {
    const val SMALL = 72
    const val BIG = 450
    private var dirF: File? = null
    /** stato per Impostazioni: "742 di 913 album · 4,1 MB" */
    var info by mutableStateOf(""); private set

    fun init(ctx: Context) { if (dirF == null) dirF = File(ctx.filesDir, "covers").apply { mkdirs() } }
    private fun srv() = Conf.server?.id ?: "x"
    private fun name(key: String) = MessageDigest.getInstance("SHA-1").digest((srv() + "|" + key.trim('/')).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun f(key: String, big: Boolean): File = File(dirF ?: File("/dev/null"), name(key) + if (big) "_b.jpg" else "_s.jpg")
    private fun noneF(key: String): File = File(dirF ?: File("/dev/null"), name(key) + "_n")

    /** Una per album: in una cartella ce ne possono essere tanti (una playlist salvata sul NAS). */
    fun key(s: Song) = key(s.file.substringBeforeLast('/', s.file), s.album)
    fun key(dir: String, album: String) = if (album.isBlank() || Deezer.mine(dir)) dir else dir.trim('/') + "\u0000" + album

    fun has(key: String) = f(key, false).exists()
    fun isNone(key: String) = noneF(key).exists()
    fun small(key: String): Bitmap? = f(key, false).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    fun big(key: String): Bitmap? = f(key, true).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /**
     * Immagine originale da MPD: si salva la miniatura e, se [big], anche quella
     * grande. Il caricamento di tutto l'archivio salva solo le miniature (con
     * decine di migliaia di brani le grandi sarebbero centinaia di MB): le grandi
     * restano per gli album ascoltati. Torna la miniatura.
     */
    fun save(key: String, data: ByteArray, big: Boolean = true): Bitmap? {
        val s = scaled(data, SMALL) ?: return null
        try {
            f(key, false).outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (big) scaled(data, BIG)?.let { b -> f(key, true).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
            noneF(key).delete()
        } catch (e: Exception) { }
        return s
    }

    /** Stessa immagine anche per un'altra chiave (cartella dell'artista = primo album dentro). */
    fun copy(from: String, to: String) {
        if (has(to)) return
        try { f(from, false).copyTo(f(to, false), true); f(from, true).takeIf { it.exists() }?.copyTo(f(to, true), true) } catch (e: Exception) { }
    }

    fun none(key: String) { try { noneF(key).createNewFile() } catch (e: Exception) { } }

    fun clear(ctx: Context) {
        init(ctx)
        dirF?.listFiles()?.forEach { it.delete() }
        ctx.getSharedPreferences("mpd", Context.MODE_PRIVATE).edit().remove("cv_db").remove("cv_tot").remove("cv_done").apply()
        Thumbs.clear()
        refresh(ctx)
    }

    fun refresh(ctx: Context) {
        init(ctx)
        val l = dirF?.listFiles().orEmpty()
        val mb = l.sumOf { it.length() } / 1048576.0
        val p = ctx.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        val tot = p.getInt("cv_tot", 0); val done = p.getInt("cv_done", 0)
        val size = "%.1f MB".format(java.util.Locale.ITALY, mb)
        info = if (tot > 0) "$done di $tot album · $size" else "${l.count { it.name.endsWith("_s.jpg") }} copertine · $size"
    }

    fun scaled(d: ByteArray, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(d, 0, d.size, o)
        if (o.outWidth <= 0) return null
        var k = 1
        while (minOf(o.outWidth, o.outHeight) / (k * 2) >= px) k *= 2
        val b = BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = k }) ?: return null
        val s = px.toFloat() / minOf(b.width, b.height)
        return if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
    }

    /** "tutto in cache": lavoro ogni 12 ore e subito, solo sul Wi-Fi e con batteria non scarica. */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!Conf.cover || !Conf.coverAll) { wm.cancelUniqueWork("covers"); wm.cancelUniqueWork("covers_now"); return }
        // solo sul Wi-Fi e con l'orologio in carica: con decine di migliaia di brani il primo giro e' lungo
        val c = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).setRequiresCharging(true).build()
        wm.enqueueUniquePeriodicWork("covers", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<CoverWork>(12, TimeUnit.HOURS).setConstraints(c).build())
        wm.enqueueUniqueWork("covers_now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CoverWork>().setConstraints(c).build())
    }
}

/** Scarica le copertine che mancano (tutto il database solo la prima volta o dopo un aggiornamento di MPD). */
class CoverWork(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        Conf.init(ctx); Covers.init(ctx)
        if (!Conf.cover || !Conf.coverAll) return@withContext Result.success()
        val s = Conf.server ?: return@withContext Result.success()
        val pr = ctx.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        // prima una domanda piccola passando dal telefono: se e' fuori casa il Wi-Fi non si accende;
        // libreria uguale e copertine tutte salvate = non serve nemmeno
        var w0: Way? = null
        val db0 = try { val x = Net.phone(ctx); w0 = x; Net.mpd(x, s, 8000, 8000).let { m -> try { m.cmd("stats").toMap()["db_update"] } finally { m.close() } } } catch (e: Exception) { null }
        val away = w0?.why; w0?.release()
        if (db0 == null && away != null) { Diag.log(ctx, "copertine: $away, Wi-Fi non acceso"); return@withContext Result.retry() }
        if (db0 != null && db0 == pr.getString("cv_db", null) && pr.getInt("cv_tot", 0) > 0 && pr.getInt("cv_done", 0) >= pr.getInt("cv_tot", 0)) { Diag.log(ctx, "copertine: niente di nuovo, Wi-Fi non acceso"); return@withContext Result.success() }
        // da scaricare: solo il Wi-Fi dell'orologio (dal telefono via Bluetooth sarebbe lentissimo)
        val w = try { Net.wifi(ctx, "copertine in carica") } catch (e: Exception) { return@withContext Result.retry() }
        try {
            val m = Net.mpd(w, s, 5000, 30000)
            val ready = Ready { w.page(s.host, it) }
            try {
                try { m.cmd("binarylimit", "1048576") } catch (e: Exception) { }   // pezzi grandi: molti meno giri
                val db = m.cmd("stats").toMap()["db_update"] ?: ""
                // solo il nome dell'album: il resto non serve e con tanti brani peserebbe
                try { m.cmd("tagtypes", "clear"); m.cmd("tagtypes", "enable", "Album") } catch (e: MpdError) { }
                val all = m.cmd("listallinfo")
                // cartelle e, dentro, album: il primo brano di ciascuno
                val first = LinkedHashMap<String, String>()
                val albums = HashMap<String, MutableSet<String>>()
                var file: String? = null; var album = ""
                fun end() {
                    val f = file ?: return
                    val d = f.substringBeforeLast('/', "")
                    if (d.isNotEmpty()) { first.putIfAbsent(d, f); first.putIfAbsent(Covers.key(d, album), f); albums.getOrPut(d) { HashSet() } += album }
                    file = null; album = ""
                }
                for ((k, v) in all) when (k) {
                    "file" -> { end(); if (!v.contains("://")) file = v }
                    "directory", "playlist" -> end()
                    "Album" -> if (album.isEmpty()) album = v
                }
                end()
                val keys = first.keys.toList()
                pr.edit().putInt("cv_tot", keys.size).apply()
                var done = keys.count { Covers.has(it) || Covers.isNone(it) }
                pr.edit().putInt("cv_done", done).apply(); Covers.refresh(ctx)
                if (pr.getString("cv_db", null) == db && done >= keys.size) return@withContext Result.success()
                for (k in keys) {
                    if (isStopped) return@withContext Result.retry()
                    if (Covers.has(k) || Covers.isNone(k)) continue
                    val f = first.getValue(k)
                    val dir = k.substringBefore('\u0000')
                    val own = '\u0000' in k
                    // un album solo nella cartella: e' la stessa della cartella, che viene prima nell'elenco
                    if (own && albums[dir]?.size == 1 && (Covers.has(dir) || Covers.isNone(dir))) { if (Covers.has(dir)) Covers.copy(dir, k) else Covers.none(k); done++; continue }
                    val data = try { ready.get(f, true) ?: if (own) m.picture("readpicture", f) ?: m.picture("albumart", f) else m.picture("albumart", f) ?: m.picture("readpicture", f) } catch (e: MpdError) { null }
                    if (data == null || Covers.save(k, data, big = false) == null) Covers.none(k)
                    else {
                        // anche le cartelle sopra (artista...): la copertina del primo album dentro
                        var up = if (own) "" else k.substringBeforeLast('/', "")
                        while (up.isNotEmpty()) { Covers.copy(k, up); up = up.substringBeforeLast('/', "") }
                    }
                    done++
                    if (done % 10 == 0) { pr.edit().putInt("cv_done", done).apply(); Covers.refresh(ctx) }
                }
                pr.edit().putInt("cv_done", done).putString("cv_db", db).apply(); Covers.refresh(ctx)
            } finally { m.close() }
            Result.success()
        } catch (e: Exception) { Result.retry() } finally { w.release() }
    }
}
