package me.synology.davidevinavil.mpd

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap

/**
 * Deezer sul player (deezer-ponte). Suona fuori da MPD, con una coda sua; e' il
 * ponte che ferma uno quando parte l'altro. Quando e' attivo, Player mostra e
 * comanda questo stato al posto di quello di MPD. Lo stato e' solo quello che
 * dice il ponte: nelle risposte ai comandi e in quella che aspetta i cambiamenti.
 * Se il ponte non risponde "shown" e' falso e tutto va come senza Deezer.
 * File uguale nell'app del telefono e dell'orologio.
 */
object Deezer {
    /** il ponte risponde: la sezione si vede */
    var shown by mutableStateOf(false); private set
    private var st by mutableStateOf<DzState?>(null)
    var status by mutableStateOf(Status()); private set
    var song by mutableStateOf<Song?>(null); private set
    /** "FLAC · 44,1 kHz · 16 bit · 900 kbit/s" */
    var audio by mutableStateOf<String?>(null); private set
    var at by mutableStateOf(0L); private set
    /** cresce quando la coda da mostrare e' cambiata (anche passando da MPD a Deezer e viceversa) */
    var queueVer by mutableStateOf(0); private set

    val active get() = shown && st?.active == true
    /** il ponte c'e' ma il programma che suona Deezer e' spento */
    val offline get() = shown && st?.state == "offline"
    /** "Titolo · 11 di 43" se c'e' una coda da riprendere, altrimenti null */
    val toResume: String? get() = st?.takeIf { shown && !active }?.let { s -> s.resume?.let { "${it.title} · ${it.index + 1} di ${s.length}" } }
    val track: Long? get() = if (active) st?.track?.id else null

    private var api: DzApi? = null
    private var queueIds: List<Long>? = null
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val again = Channel<Unit>(Channel.CONFLATED)
    /** cresce a ogni richiesta non riuscita: chi apre i collegamenti prova un'altra strada, e tiene quella che va */
    @Volatile var misses = 0; private set
    /** ultimi problemi con il ponte, dal piu' recente: si leggono in Impostazioni, nella pagina del player */
    var log by mutableStateOf<List<String>>(emptyList()); private set
    private fun note(t: String) { log = (listOf(java.text.SimpleDateFormat("d/M HH:mm:ss", java.util.Locale.ITALY).format(java.util.Date()) + "  " + t) + log).take(12) }
    /** il ponte che ha gia' risposto almeno una volta */
    private var seen: DzApi? = null

    // ── stato ──────────────────────────────────────────────

    /** MPD appena cambiato: se si stava aspettando per riprovare, si guarda subito. */
    fun wake() { kick.trySend(Unit) }
    /**
     * App tornata a schermo: anche la richiesta in attesa si butta e si rilegge da
     * capo. Con il telefono in tasca il collegamento puo' essere morto senza
     * avvisare, e si vedrebbe (e comanderebbe) lo stato di prima.
     */
    fun reopen() { again.trySend(Unit); kick.trySend(Unit) }

    /**
     * Prima di un comando: chi sta suonando adesso? Il ponte lo dice in un attimo;
     * senza, un "avanti" potrebbe finire a MPD mentre suona Deezer. Se il ponte non
     * ha mai risposto non si aspetta nulla.
     */
    suspend fun check() {
        val a = api ?: return
        if (seen !== a) return
        val ok = withTimeoutOrNull(1500) { try { apply(a.status(null, 0), false); true } catch (e: IOException) { null } catch (e: DzError) { null } }
        if (ok == null) { misses++; again.trySend(Unit) }
    }

    /** Prima lettura, prima di mostrare il player: se no il primo tocco andrebbe a MPD. Breve: se il ponte manca non si aspetta. */
    suspend fun first(a: DzApi) {
        api = a
        withTimeoutOrNull(2500) { try { apply(a.status(null, 0), true) } catch (e: IOException) { } catch (e: DzError) { } }
    }

    /** Finche' il collegamento al player e' aperto: ogni richiesta resta in attesa del prossimo cambiamento. */
    suspend fun run(a: DzApi, visible: () -> Boolean) {
        api = a
        var v = st?.version; var fails = 0
        try {
            while (true) {
                // app chiusa e suona MPD: nessuna richiesta finche' non cambia qualcosa (batteria)
                if (!visible() && !active && fails == 0) kick.receive()
                val t = SystemClock.elapsedRealtime()
                try {
                    while (again.tryReceive().isSuccess) v = null
                    val s = coroutineScope {
                        val r = async { a.status(v, if (visible()) 25 else 50) }
                        select<DzState?> { r.onAwait { it }; again.onReceive { r.cancel(); null } }
                    }
                    if (s == null) { v = null; continue }
                    apply(s, true)
                    if (fails > 0) note("risponde di nuovo")
                    fails = 0
                    if (s.version == null) pause(10_000)
                    else if (s.version == v && SystemClock.elapsedRealtime() - t < 1000) delay(1000)
                    v = s.version
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    v = null; fails++; misses++
                    note(why(e) + (if (visible()) "" else " (app chiusa)"))
                    if (fails >= 2 || !shown) {
                        if (shown && visible()) Player.lost("Deezer non risponde: " + why(e))
                        hide()
                    }
                    pause((1000L shl fails.coerceAtMost(6)).coerceAtMost(if (visible()) 15_000 else 60_000))
                }
            }
        } finally { if (api === a) { api = null; hide() } }
    }

    fun why(e: Exception) = when (e) {
        is DzError -> e.message ?: "errore del ponte"
        is java.net.UnknownHostException -> "indirizzo del player non trovato"
        is java.net.SocketTimeoutException -> "nessuna risposta"
        is java.net.ConnectException, is java.net.NoRouteToHostException -> "non raggiungibile" + (e.message?.let { m -> Regex("E[A-Z]{4,}").find(m)?.let { " (${it.value})" } } ?: "")
        else -> e.message?.take(60) ?: "errore di rete"
    }

    private suspend fun pause(ms: Long) { withTimeoutOrNull(ms) { kick.receive() } }

    fun hide() {
        if (!shown && st == null) return
        val was = active
        shown = false; st = null; status = Status(); song = null; audio = null; queueIds = null
        if (was) queueVer++
        Player.dzChanged()
    }

    /** latest = viene dall'attesa dei cambiamenti; la risposta a un comando non deve coprire uno stato piu' nuovo. */
    private fun apply(s: DzState, latest: Boolean) {
        val old = st; val was = active
        if (!latest && old?.version != null && s.version != null && s.version < old.version) return
        at = SystemClock.elapsedRealtime()
        st = s; shown = true; seen = api
        status = Status(state = when (s.state) { "playing" -> "play"; "paused" -> "pause"; "loading" -> "load"; else -> "stop" }, volume = null,
            elapsed = s.elapsed, duration = s.duration, random = s.shuffle, repeat = s.repeat != "none", single = s.repeat == "one",
            pos = if (s.length > 0) s.index else -1, songId = "d${s.index}", len = s.length)
        song = s.track?.let { song(it, s.index) }
        audio = if (s.track == null) null else listOfNotNull(s.codec?.uppercase(), if (s.rate > 0) "%.1f kHz".format(java.util.Locale.ITALY, s.rate / 1000.0) else null,
            if (s.bits > 0) "${s.bits} bit" else null, if (s.bitrate > 0) "${s.bitrate} kbit/s" else null).joinToString(" · ").ifEmpty { null }
        val ids = queueIds
        if (active != was || s.length != old?.length || s.shuffle != old.shuffle || s.flow != old.flow ||
            ids != null && s.track != null && ids.getOrNull(s.index) != s.track.id) queueVer++
        if (was && s.state == "stopped" && s.reason != null) Player.say(s.reason)
        Player.dzChanged()
    }

    // ── comandi ────────────────────────────────────────────

    private suspend fun post(path: String, body: JSONObject): Boolean {
        val a = api ?: run { Player.lost("Deezer non risponde"); return false }
        return try { apply(a.post(path, body), false); true }
        catch (e: DzError) { Player.say(e.message ?: "Deezer: comando rifiutato"); false }
        catch (e: IOException) { Player.lost("Deezer non risponde"); false }
    }

    suspend fun cmd(c: String, vararg p: Pair<String, Any>) = post("/command", JSONObject().put("cmd", c).apply { p.forEach { put(it.first, it.second) } })
    suspend fun shuffle() = cmd("shuffle", "on" to !status.random)
    /** Ripetizione: no → coda → brano → no, come per MPD. */
    suspend fun repeat() = cmd("repeat", "mode" to if (!status.repeat) "all" else if (!status.single) "one" else "none")

    /** Playlist, album, artista, preferiti ("favorites") o "flow". */
    suspend fun play(type: String, id: Long, shuffle: Boolean = false) = post("/play", src(type, id).put("shuffle", shuffle))
    /** Brani simili a quello scelto, che suona per primo (deezer-ponte 1.3). */
    suspend fun mix(id: Long): Boolean {
        val a = api ?: run { Player.lost("Deezer non risponde"); return false }
        return try { apply(a.post("/play", src("mix", id)), false); true }
        catch (e: DzError) { Player.say(e.message.orEmpty().let { if ("type deve essere" in it) "per il mix aggiorna il ponte sul Raspberry" else it.ifEmpty { "Deezer: comando rifiutato" } }); false }
        catch (e: IOException) { Player.lost("Deezer non risponde"); false }
    }
    suspend fun add(type: String, id: Long) = post("/add", src(type, id))
    private fun src(type: String, id: Long) = JSONObject().put("type", type).apply { if (type != "favorites" && type != "flow") put("id", id) }

    /** I brani di un elenco, partendo da quello scelto; quelli non disponibili si saltano. */
    suspend fun playFrom(l: List<DzItem>, t: DzItem): Boolean {
        val ok = l.filter { it.available }
        val i = ok.indexOf(t).coerceAtLeast(0)
        // al massimo 2000 per volta
        val from = if (ok.size <= 2000) 0 else (i - 200).coerceIn(0, ok.size - 2000)
        val w = ok.subList(from, minOf(ok.size, from + 2000))
        return post("/play", JSONObject().put("ids", JSONArray(w.map { it.id })).put("index", i - from))
    }

    // ── elenchi ────────────────────────────────────────────

    private class Kept(val api: DzApi, val at: Long, val l: List<DzItem>)
    private val kept = ConcurrentHashMap<String, Kept>()

    /** Elenco gia' letto da poco (tornando indietro si rivede subito). */
    fun ready(path: String): List<DzItem>? = kept[path]?.takeIf { it.api === api && SystemClock.elapsedRealtime() - it.at < 5 * 60_000 }?.l

    /** Elenco, o il testo dell'errore da mostrare. */
    suspend fun list(path: String): Pair<List<DzItem>?, String?> = ask { a -> a.items(path).also { kept[path] = Kept(a, SystemClock.elapsedRealtime(), it) } }
    suspend fun search(q: String, type: String) = ask { it.search(q, type) }
    private suspend fun ask(f: suspend (DzApi) -> List<DzItem>): Pair<List<DzItem>?, String?> {
        val a = api ?: return null to (if (Player.off) OFF else "Deezer non risponde")
        return try { f(a) to null } catch (e: DzError) { null to e.message } catch (e: IOException) { null to (if (Player.off) OFF else "Deezer non risponde") }
    }

    fun path(type: String, id: Long) = when (type) { "favorites" -> "/my/tracks"; else -> "/$type/$id" }

    /** Testo di un brano; null se Deezer non ce l'ha o il ponte e' di una versione vecchia. */
    suspend fun lyrics(id: Long): Lyrics.Found? {
        val a = api ?: return null
        return try {
            val j = a.call("/lyrics/$id"); val v = j.optJSONArray("lines") ?: JSONArray()
            Lyrics.Found((0 until v.length()).map { v.getJSONObject(it) }.map { Lyrics.Line(it.optInt("ms"), it.optString("text")) }, j.optString("text"), "Deezer")
        } catch (e: DzError) { null } catch (e: IOException) { null }
    }

    /** Le proprie playlist, lette adesso, o il testo da mostrare. */
    suspend fun mine(): Pair<List<DzItem>?, String?> {
        val (l, e) = list("/my/playlists")
        if (l == null) return null to e
        return l.filter { it.mine }.let { if (it.isEmpty()) null to "nessuna playlist tua, oppure il ponte sul Raspberry è da aggiornare" else it to null }
    }

    /** cresce quando una propria playlist puo' essere cambiata: le pagine aperte si rileggono */
    var listVer by mutableStateOf(0); private set
    /** Playlist e album si rileggono da capo. */
    fun reload() { kept.remove("/my/playlists"); kept.remove("/my/albums"); listVer++ }
    private fun changed(p: DzItem) { kept.remove(path("playlist", p.id)); kept.remove("/my/playlists"); listVer++ }

    /** Mette un brano in fondo a una propria playlist; dice com'e' andata. */
    suspend fun addTo(p: DzItem, track: Long): Boolean {
        val a = api ?: run { Player.lost("Deezer non risponde"); return false }
        Player.say("aggiungo a ${p.title}…", true)
        return try {
            a.call("/playlist/add", JSONObject().put("playlist", p.id).put("track", track))
            true
        } catch (e: DzError) { Player.say(e.message.orEmpty().let { if ("c'è già" in it) "c'è già in ${p.title}" else it.ifEmpty { "Deezer: comando rifiutato" } }); false }
        catch (e: IOException) { Player.lost("Deezer non risponde"); false }
        // anche dopo un errore: il brano puo' esserci gia', o essere entrato senza che arrivasse la risposta
        finally { changed(p); later.launch { delay(5000); changed(p) } }   // il catalogo di Deezer si aggiorna con un po' di ritardo
    }
    private val later = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

    /** Coda di Deezer come elenco di brani dell'app. */
    suspend fun queue(): List<Song>? {
        val a = api ?: return null
        return try { val (_, l) = a.queue(); queueIds = l.map { it.id }; l.mapIndexed { i, t -> song(t, i) } } catch (e: DzError) { Player.say(e.message ?: ""); null } catch (e: IOException) { null }
    }

    /** Voce scelta in un elenco, per l'intestazione della sua pagina. */
    private val items = ConcurrentHashMap<String, DzItem>()
    fun keep(i: DzItem): String { val k = "${i.type}/${i.id}"; items[k] = i; return k }
    fun kept(k: String): DzItem = items[k] ?: DzItem(k.substringBefore('/'), k.substringAfter('/').toLongOrNull() ?: 0, "Deezer")

    // ── copertine ──────────────────────────────────────────

    /** immagini su internet: chiave di Art/Covers → indirizzo */
    private val covers = ConcurrentHashMap<String, String>()

    /** Brano dell'app per una voce: "deezer:<copertina>/<id>", cosi' la copertina vale per tutto l'album. */
    fun song(t: DzItem, index: Int = -1): Song {
        val k = "deezer:" + (t.cover?.let { java.util.UUID.nameUUIDFromBytes(it.toByteArray()).toString() } ?: "0")
        t.cover?.let { covers[k] = it }
        return Song("$k/${t.id}", t.title, listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · "), if (index >= 0) "d$index" else null, index, t.secs.takeIf { it > 0 } ?: st?.duration?.toInt() ?: 0, t.artist, t.album)
    }
    fun mine(key: String) = key.startsWith("deezer:")

    /** Immagine da internet (chiamata bloccante, fuori dallo schermo). */
    fun download(key: String, open: (java.net.URL) -> HttpURLConnection): ByteArray? {
        val u = covers[key] ?: return null
        return try {
            val c = open(java.net.URL(u)); c.connectTimeout = 6000; c.readTimeout = 15000
            if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null
        } catch (e: Exception) { null }
    }
}
