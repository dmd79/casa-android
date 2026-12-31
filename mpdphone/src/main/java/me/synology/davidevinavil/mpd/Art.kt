package me.synology.davidevinavil.mpd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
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

    private var net: android.net.ConnectivityManager? = null
    /** rete a consumo: dati del telefono, anche se si passa dalla VPN */
    private val metered get() = net?.isActiveNetworkMetered != false

    fun init(ctx: Context) { net = ctx.applicationContext.getSystemService(android.net.ConnectivityManager::class.java); if (dir == null) dir = File(ctx.filesDir, "covers").apply { mkdirs() } }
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
        wanted += id
        if (PureBit.on && batch) {
            val t = Triple(k, src, large)
            if (!asked.add(id)) { if (quick.removeIf { it.first == k && it.third == large }) quick.addFirst(t) }
            else { quick.addFirst(t); hurry() }
            return
        }
        if (!asked.add(id)) { todo.removeIf { it.first == k && it.third == large }; todo.addFirst(Triple(k, src, large)); return }
        todo.addFirst(Triple(k, src, large))
        if (running.compareAndSet(false, true)) scope.launch { work() }
    }

    // ── strada veloce: pure-bit ne manda tante insieme ────

    private const val LOT = 24
    private val quick = ConcurrentLinkedDeque<Triple<String, String, Boolean>>()
    /** quelle da mostrare; le altre si salvano soltanto */
    private val wanted = HashSet<String>()
    private val busy = java.util.concurrent.atomic.AtomicInteger(0)
    /** falso con un pure-bit prima della 0.4.32 */
    @Volatile private var batch = true

    private fun hurry() { if (busy.get() < 3) { busy.incrementAndGet(); scope.launch { rush() } } }

    /** Le prime di un elenco appena aperto, prima che si scorra fin li'. */
    @Synchronized fun soon(dirs: List<String>, songs: List<Song>) {
        if (!Conf.cover || !PureBit.on || !batch) return
        val l = dirs.map { it.trim('/') to "/" } + songs.filter { !it.stream }.map { key(it) to it.file }
        for ((k, src) in l.distinctBy { it.first }.take(120)) {
            if (small.containsKey(k) || k in none || Deezer.mine(k) || !asked.add(k + false)) continue
            quick.addLast(Triple(k, src, false))
        }
        if (quick.isNotEmpty()) hurry()
    }

    private suspend fun rush() {
        try {
            while (true) {
                kotlinx.coroutines.delay(12)  // le righe compaiono insieme: si chiedono insieme
                val l = ArrayList<Triple<String, String, Boolean>>()
                while (l.size < LOT) {
                    val t = quick.pollFirst() ?: break
                    val (k, src, large) = t
                    val b = fromDisk(k, large)
                    if (b != null) show(k, large, b)
                    else if (!large) l += t
                    else PureBit.covers.get(src, false)?.let { save(k, it, true) }?.let { show(k, true, it) } ?: slow(t)
                }
                if (l.isNotEmpty()) lot(l) else if (quick.isEmpty()) return
            }
        } finally {
            if (busy.decrementAndGet() == 0 && quick.isNotEmpty()) hurry()
        }
    }

    private suspend fun lot(l: List<Triple<String, String, Boolean>>) {
        repeat(3) { n ->
            try {
                val r = PureBit.many(l.map { (k, src, _) -> if (src == "/") "d:$k" else "u:$src" })
                l.forEachIndexed { i, t ->
                    val d = r[i]
                    if (d == null) synchronized(this) { none += t.first }
                    else (if (d.isEmpty()) null else thumb(listOf(t.first), d))?.let { show(t.first, false, it) } ?: slow(t)
                }
                return
            } catch (e: PbError) { batch = false; l.forEach { slow(it) }; return
            } catch (e: java.io.IOException) { kotlinx.coroutines.delay(800L * (n + 1)) }
        }
        synchronized(this) { l.forEach { asked.remove(it.first + false) } }  // si riprova quando ricompare
    }

    /** Salva la miniatura cosi' com'e' arrivata: e' gia' della misura giusta. */
    private fun thumb(keys: List<String>, d: ByteArray): Bitmap? {
        val b = if (d.size > 60_000) scaled(d, SMALL) else BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        if (b == null) return null
        try {
            for (k in keys) {
                val t = File(dir, name(k) + ".t" + Thread.currentThread().id)
                if (d.size > 60_000) t.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } else t.writeBytes(d)
                t.renameTo(f(k, false)); noneF(k).delete()
            }
        } catch (e: java.io.IOException) { }
        return b
    }

    @Synchronized private fun show(k: String, large: Boolean, b: Bitmap) {
        val id = k + large
        if (id !in wanted) { asked.remove(id); return }
        mem.put(id, b); (if (large) big else small)[k] = b
    }

    /** Non ancora pronta sul player: la strada di sempre, una alla volta. */
    @Synchronized private fun slow(t: Triple<String, String, Boolean>) {
        noneF(t.first).delete(); todo.addFirst(t)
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

    /** Il player ne ha di nuove: quelle che mancavano si possono richiedere. */
    @Synchronized fun again() { none.forEach { asked.remove(it + false); asked.remove(it + true) }; none.clear() }

    fun reset() { synchronized(this) { todo.clear(); quick.clear(); wanted.clear(); asked.clear(); none.clear() }; batch = true; mem.evictAll(); small.clear(); big.clear() }
    fun clear(ctx: Context) { init(ctx); dir?.listFiles()?.forEach { it.delete() }; count = null; reset() }
    /** album della libreria gia' scaricati, su quanti; solo con la precarica */
    @Volatile private var count: Pair<Int, Int>? = null

    /** Quante e quanto occupano: possono essere migliaia di file, da chiamare fuori dallo schermo. */
    fun size(): String {
        val it = java.util.Locale.ITALY; var n = 0; var big = 0; var bytes = 0L
        dir?.listFiles().orEmpty().forEach { f -> if (f.name.endsWith("_s.jpg")) n++ else if (f.name.endsWith("_b.jpg")) big++; bytes += f.length() }
        val m = bytes / 1048576.0
        val weight = if (m < 10) "%.1f MB".format(it, m) else if (m < 1000) "%.0f MB".format(it, m) else "%.1f GB".format(it, m / 1024)
        val c = count
        fun k(x: Int) = if (x > 9999) "%,d".format(it, x) else "$x"
        return (if (Conf.coverPre > 0 && c != null) "${k(c.first)} di ${k(c.second)} album" else "${k(n)} ${if (n == 1) "immagine" else "immagini"}") + (if (big > 0) ", ${k(big)} anche grandi" else "") + " · $weight"
    }

    // ── tutte in anticipo ─────────────────────────────────

    /** a che punto e' lo scaricamento di tutte */
    var ahead by mutableStateOf(""); private set
    private var job: kotlinx.coroutines.Job? = null

    /** Tutte le copertine della libreria, se scelto: solo da pure-bit (0.4.26), che le ha gia' pronte. Va avanti con l'app aperta. */
    @Synchronized fun all() {
        job?.cancel(); ahead = ""; batch = true
        if (Conf.coverPre == 0 || !Conf.cover || !PureBit.on) return
        job = scope.launch {
            try { fetch(this) }
            catch (e: PbError) { ahead = "serve pure-bit 0.4.26 sul player" }
            catch (e: java.io.IOException) { if (isActive) { ahead = "interrotto, riprovo tra poco"; kotlinx.coroutines.delay(20_000); all() } }
            catch (e: org.json.JSONException) { ahead = "risposta non valida" }
        }
    }

    private fun fetch(me: CoroutineScope) {
        // coi dati del telefono si aspetta il Wi-Fi: sono centinaia di MB
        while (metered) { ahead = "aspetto il Wi-Fi"; Thread.sleep(3000); if (me.coroutineContext[kotlinx.coroutines.Job]?.isActive == false) return }
        ahead = "leggo l'elenco…"
        val l = PureBit.call("/api/copertine", null, 60_000).optJSONArray("copertine").objects()
        val note = File(dir ?: return, name("tutte") + "_l")
        val have = try { org.json.JSONObject(note.readText()) } catch (e: Exception) { org.json.JSONObject() }
        fun keep() { try { note.writeText(have.toString()) } catch (e: java.io.IOException) { } }
        var n = 0; var lost = 0; var row = 0; val large = Conf.coverPre == 2
        val src = PureBit.covers; val id = Conf.server?.id
        try {
            if (!large) {  // solo miniature: a gruppi
                val need = l.filter { x -> val k = names(x); k.isNotEmpty() && !(have.optLong(x.str("u")) == x.optLong("v") && k.all { f(it, false).exists() }) }
                try {
                    need.chunked(LOT).forEachIndexed { i, ch ->
                        if (me.coroutineContext[kotlinx.coroutines.Job]?.isActive == false || Conf.server?.id != id) return
                        if (metered) throw java.io.IOException("dati")
                        val done = l.size - need.size + i * LOT
                        count = done - lost to l.size; ahead = "scarico, $done di ${l.size}"
                        PureBit.many(ch.map { "u:" + it.str("u") }).forEachIndexed { j, d ->
                            if (d == null || d.isEmpty() || thumb(names(ch[j]), d) == null) lost++
                            else { have.put(ch[j].str("u"), ch[j].optLong("v")); synchronized(this@Art) { none -= names(ch[j]).toSet() }; n++ }
                        }
                        if (i % 10 == 9) keep()
                    }
                    count = l.size - lost to l.size
                    ahead = "tutte pronte" + if (lost > 0) " ($lost non riuscite)" else ""
                    return
                } catch (e: PbError) { lost = 0 }  // pure-bit prima della 0.4.32: una alla volta
            }
            l.forEachIndexed { i, x ->
                count = i - lost to l.size
                if (me.coroutineContext[kotlinx.coroutines.Job]?.isActive == false || Conf.server?.id != id) return
                if (metered) throw java.io.IOException("dati")
                val u = x.str("u"); val v = x.optLong("v")
                val keys = x.optJSONArray("k")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                if (keys.isEmpty()) return@forEachIndexed
                keys.drop(1).forEach { f(it, true).delete() }  // le cartelle usano solo la miniatura
                if (have.optLong(u) == v && keys.all { f(it, false).exists() } && (!large || f(keys[0], true).exists())) return@forEachIndexed
                ahead = "scarico, $i di ${l.size}"
                val d = src.get(u, !large)
                if (d == null || !store(keys, d, large)) { lost++; if (++row >= 5) throw java.io.IOException("copertine"); return@forEachIndexed }
                row = 0; have.put(u, v)
                synchronized(this@Art) { none -= keys.toSet() }
                if (++n % 50 == 0) keep()
            }
            count = l.size - lost to l.size
            ahead = "tutte pronte" + if (lost > 0) " ($lost non riuscite)" else ""
        } finally { if (n > 0) keep() }
    }

    private fun names(x: org.json.JSONObject) = x.optJSONArray("k")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()

    /** La miniatura per tutti i nomi, la grande solo per l'album, senza tenerle in memoria. */
    private fun store(keys: List<String>, d: ByteArray, large: Boolean): Boolean {
        val b = if (large) scaled(d, BIG) ?: return false else null
        val s = scaled(d, SMALL) ?: return false
        return try {
            for ((x, big, q) in listOfNotNull(Triple(s, false, 88), b?.let { Triple(it, true, 85) })) {
                val o = java.io.ByteArrayOutputStream(); x.compress(Bitmap.CompressFormat.JPEG, q, o); val z = o.toByteArray()
                for (k in if (big) keys.take(1) else keys) { val t = File(dir, name(k) + ".t"); t.writeBytes(z); t.renameTo(f(k, big)); noneF(k).delete() }
            }
            true
        } catch (e: java.io.IOException) { false }
    }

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
