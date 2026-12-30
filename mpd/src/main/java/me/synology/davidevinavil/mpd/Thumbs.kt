package me.synology.davidevinavil.mpd

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Miniature delle copertine negli elenchi (coda e cartelle): una per album
 * (cartella del brano), lette una alla volta su un collegamento a parte e
 * tenute in memoria rimpicciolite. Prima "albumart" (file nella cartella,
 * uguale per tutto il disco), poi "readpicture" (dentro il brano).
 */
object Thumbs {
    private const val PX = 72
    /** miniature pronte (per Compose) */
    val got = mutableStateMapOf<String, Bitmap>()
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    /** album senza copertina (o lettura non riuscita): non si richiedono di nuovo */
    private val none = HashSet<String>()
    private val asked = HashSet<String>()
    private val todo = ConcurrentLinkedDeque<Pair<String, String>>()
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun get(s: Song): Bitmap? = got[Covers.key(s)]

    /** Gia' salvata sull'orologio (o nota senza copertina): letta in sottofondo, niente rete. */
    private fun disk(k: String): Boolean {
        if (Covers.isNone(k)) { none += k; return true }
        if (!Covers.has(k)) return false
        if (!asked.add(k)) return true
        scope.launch { Covers.small(k)?.let { b -> synchronized(this@Thumbs) { cache.put(k, b); got[k] = b } } ?: synchronized(this@Thumbs) { asked.remove(k) } }
        return true
    }

    /** Da chiamare quando la voce compare: le ultime richieste passano davanti (quelle che si vedono adesso). */
    @Synchronized fun want(s: Song) {
        if (!Conf.cover || s.stream) return
        val k = Covers.key(s)
        if (got.containsKey(k) || k in none) return
        cache.get(k)?.let { got[k] = it; return }
        if (disk(k)) return
        if (Deezer.mine(k)) { web(k); return }
        if (!asked.add(k)) { todo.removeIf { it.first == k }; todo.addFirst(k to s.file); return }
        todo.addFirst(k to s.file)
        if (running.compareAndSet(false, true)) scope.launch { work() }
    }

    private val gate = kotlinx.coroutines.sync.Semaphore(2)

    /** Copertina di Deezer: da internet; se non riesce si riprova la prossima volta che compare. */
    private fun web(k: String) {
        if (!asked.add(k)) return
        scope.launch {
            gate.acquire()
            val b = try { Player.dzCover(k)?.let { d -> Covers.save(k, d, big = false) } } catch (e: Exception) { null } finally { gate.release() }
            synchronized(this@Thumbs) { asked.remove(k); if (b != null) { cache.put(k, b); got[k] = b } }
        }
    }

    /** Cartella: la copertina del primo disco che contiene (chiave = la cartella stessa). */
    @Synchronized fun wantDir(path: String) {
        if (!Conf.cover) return
        val k = path.trim('/')
        if (k.isEmpty() || got.containsKey(k) || k in none) return
        cache.get(k)?.let { got[k] = it; return }
        if (disk(k)) return
        if (!asked.add(k)) { todo.removeIf { it.first == k }; todo.addFirst(k to "/"); return }
        todo.addFirst(k to "/")
        if (running.compareAndSet(false, true)) scope.launch { work() }
    }

    fun getDir(path: String): Bitmap? = got[path.trim('/')]

    /** Primo brano dentro la cartella (o nella prima sottocartella che ne ha, fino a 2 livelli). */
    private fun firstSong(m: Mpd, dir: String, depth: Int = 0): String? {
        val r = m.cmd("lsinfo", dir)
        Parse.songs(r).firstOrNull { !it.stream }?.let { return it.file }
        if (depth >= 2) return null
        for (d in Parse.dirs(r).take(3)) firstSong(m, d.path, depth + 1)?.let { return it }
        return null
    }

    /** Elenco chiuso: le richieste non ancora fatte si lasciano perdere. */
    @Synchronized fun drop() { todo.forEach { asked.remove(it.first) }; todo.clear() }

    fun clear() { synchronized(this) { todo.clear(); asked.clear(); none.clear() }; cache.evictAll(); got.clear() }

    private suspend fun work() {
        var ran = false
        try {
            Player.big { m ->
                ran = true
                var idle = 0
                while (idle < 30) {
                    val (k, f) = todo.pollFirst() ?: run { Thread.sleep(100); idle++; null } ?: continue
                    idle = 0
                    val b = try {
                        val file = if (f == "/") firstSong(m, k) else f
                        file?.let { (Player.ready?.get(it, true) ?: if ('\u0000' in k) m.picture("readpicture", it) ?: m.picture("albumart", it) else m.picture("albumart", it) ?: m.picture("readpicture", it))?.let { d -> Covers.save(k, d, big = false) ?: small(d) } }
                    } catch (e: MpdError) { null }
                    synchronized(this) { if (b != null) { cache.put(k, b); got[k] = b } else { none += k; Covers.none(k) } }
                }
            }
        } finally {
            running.set(false)
            // collegamento non riuscito: niente giri a vuoto, si richiederanno quando ricompaiono
            if (!ran) drop()
            // arrivate mentre si chiudeva: si riparte
            else if (todo.isNotEmpty() && running.compareAndSet(false, true)) scope.launch { work() }
        }
    }

    private fun small(d: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(d, 0, d.size, o)
        var k = 1
        while (minOf(o.outWidth, o.outHeight) / (k * 2) >= PX) k *= 2
        val b = BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = k }) ?: return null
        val s = PX.toFloat() / minOf(b.width, b.height)
        return if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
    }
}

/** Miniatura di un brano: copertina, nota se manca, radio per gli stream; altoparlante sopra se suona. */
@Composable
fun Thumb(s: Song, now: Boolean) {
    LaunchedEffect(s.file, Conf.cover) { Thumbs.want(s) }
    val b = if (Conf.cover) Thumbs.get(s) else null
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A3136)), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(30.dp), contentScale = ContentScale.Crop)
        else Icon(painterResource(if (s.stream) R.drawable.ic_radio else R.drawable.ic_note), null, Modifier.size(16.dp), tint = GREY)
        if (now) Box(Modifier.size(30.dp).background(Color(0x66000000)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_volume), null, Modifier.size(16.dp), tint = Color.White)
        }
    }
}

/** Miniatura di una cartella: la copertina del disco dentro, se c'e'; se no l'icona della cartella. */
@Composable
fun DirThumb(path: String, now: Boolean) {
    LaunchedEffect(path, Conf.cover) { Thumbs.wantDir(path) }
    val b = if (Conf.cover) Thumbs.getDir(path) else null
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(if (b == null) Color.Transparent else Color(0xFF2A3136)), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(30.dp), contentScale = ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(20.dp), tint = if (now) INK else Color.White)
    }
}
