package me.synology.davidevinavil.mpd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Copertine: una per album, in due misure, salvate sul
 * telefono. Si leggono una alla volta su un collegamento a parte, prima quelle
 * che si vedono. Per una cartella si usa il primo disco che contiene.
 */
object Art {
    private const val SMALL = 160
    private const val BIG = 1000
    private var dir: File? = null
    /** miniature pronte (chiave = cartella) */
    val small = mutableStateMapOf<String, Bitmap>()
    /** copertine grandi pronte */
    val big = mutableStateMapOf<String, Bitmap>()
    private val mem = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val none = HashSet<String>()
    private val asked = HashSet<String>()
    // (chiave, brano o "/" = cartella, grande?)
    private val todo = ConcurrentLinkedDeque<Triple<String, String, Boolean>>()
    private val running = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(ctx: Context) { if (dir == null) dir = File(ctx.filesDir, "covers").apply { mkdirs() } }
    /** Una per album: in una cartella ce ne possono essere tanti (una playlist salvata sul NAS). */
    fun key(s: Song): String {
        val d = s.file.substringBeforeLast('/', s.file).trim('/')
        return if (s.album.isBlank() || Deezer.mine(d)) d else d + "\u0000" + s.album
    }
    private fun name(k: String) = MessageDigest.getInstance("SHA-1").digest(((Conf.server?.id ?: "x") + "|" + k).toByteArray()).joinToString("") { "%02x".format(it) }
    private fun f(k: String, b: Boolean) = File(dir ?: File("/dev/null"), name(k) + if (b) "_b.jpg" else "_s.jpg")
    private fun noneF(k: String) = File(dir ?: File("/dev/null"), name(k) + "_n")

    /** Copertina per un brano (grande per la schermata in riproduzione). */
    @Synchronized fun want(s: Song, large: Boolean = false) { if (!s.stream) ask(key(s), s.file, large) }
    /** Copertina per una cartella: quella del primo disco dentro. */
    @Synchronized fun wantDir(path: String) { val k = path.trim('/'); if (k.isNotEmpty()) ask(k, "/", false) }

    private fun ask(k: String, src: String, large: Boolean) {
        if (!Conf.cover) return
        val map = if (large) big else small
        if (map.containsKey(k) || k in none) return
        mem.get(k + large)?.let { map[k] = it; return }
        val id = k + large
        if (Deezer.mine(k)) { web(k, large); return }
        if (!asked.add(id)) { todo.removeIf { it.first == k && it.third == large }; todo.addFirst(Triple(k, src, large)); return }
        todo.addFirst(Triple(k, src, large))
        if (running.compareAndSet(false, true)) scope.launch { work() }
    }

    private val gate = kotlinx.coroutines.sync.Semaphore(4)

    /** Copertina di Deezer: da internet, qualcuna insieme; se non riesce si riprova la prossima volta che compare. */
    private fun web(k: String, large: Boolean) {
        if (!asked.add(k + large)) return
        scope.launch {
            gate.acquire()
            val b = try { fromDisk(k, large) ?: Deezer.download(k) { it.openConnection() as java.net.HttpURLConnection }?.let { save(k, it, large) } } catch (e: Exception) { null } finally { gate.release() }
            synchronized(this@Art) { asked.remove(k + large); if (b != null) { mem.put(k + large, b); (if (large) big else small)[k] = b } }
        }
    }

    fun reset() { synchronized(this) { todo.clear(); asked.clear(); none.clear() }; mem.evictAll(); small.clear(); big.clear() }
    fun clear(ctx: Context) { init(ctx); dir?.listFiles()?.forEach { it.delete() }; reset() }
    fun size(): String { val l = dir?.listFiles().orEmpty(); return "${l.count { it.name.endsWith("_s.jpg") }} copertine · " + "%.1f MB".format(java.util.Locale.ITALY, l.sumOf { it.length() } / 1048576.0) }

    private suspend fun work() {
        var ran = false
        try {
            // prima quelle gia' salvate (senza rete)
            Player.big { m ->
                ran = true
                try { m.cmd("binarylimit", "1048576") } catch (e: Exception) { }
                var idle = 0
                while (idle < 30) {
                    val (k, src, large) = todo.pollFirst() ?: run { Thread.sleep(100); idle++; null } ?: continue
                    idle = 0
                    val b = fromDisk(k, large) ?: try {
                        if (noneF(k).exists()) null else {
                            val file = if (src == "/") firstSong(m, k) else src
                            file?.let { x ->
                                PureBit.covers.get(x, !large)?.let { save(k, it, large, large) }
                                    ?: (if ('\u0000' in k) m.picture("readpicture", x) ?: m.picture("albumart", x) else m.picture("albumart", x) ?: m.picture("readpicture", x))?.let { save(k, it, large) }
                            }
                        }
                    } catch (e: MpdError) { null }
                    synchronized(this) {
                        if (b != null) { mem.put(k + large, b); (if (large) big else small)[k] = b }
                        else { none += k; if (!noneF(k).exists()) try { noneF(k).createNewFile() } catch (e: Exception) { } }
                    }
                }
            }
        } finally {
            running.set(false)
            if (!ran) synchronized(this) { todo.forEach { asked.remove(it.first + it.third) }; todo.clear() }
            else if (todo.isNotEmpty() && running.compareAndSet(false, true)) scope.launch { work() }
        }
    }

    private fun fromDisk(k: String, large: Boolean): Bitmap? = f(k, large).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** full = [d] basta anche per la grande (quella piccola di pure-bit no). */
    private fun save(k: String, d: ByteArray, large: Boolean, full: Boolean = true): Bitmap? {
        val s = scaled(d, SMALL) ?: return null
        val b = if (full) scaled(d, BIG) else null
        try {
            f(k, false).outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            b?.let { x -> f(k, true).outputStream().use { x.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        } catch (e: Exception) { }
        if (large) b?.let { mem.put(k + false, s); small[k] = s }
        return if (large) b ?: s else s
    }

    private fun firstSong(m: Mpd, dir: String, depth: Int = 0): String? {
        val r = m.cmd("lsinfo", dir)
        Parse.songs(r).firstOrNull { !it.stream }?.let { return it.file }
        if (depth >= 2) return null
        for (d in Parse.dirs(r).take(3)) firstSong(m, d.path, depth + 1)?.let { return it }
        return null
    }

    private fun scaled(d: ByteArray, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(d, 0, d.size, o)
        if (o.outWidth <= 0) return null
        var k = 1
        while (minOf(o.outWidth, o.outHeight) / (k * 2) >= px) k *= 2
        val b = BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = k }) ?: return null
        val s = px.toFloat() / minOf(b.width, b.height)
        return if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
    }
}
