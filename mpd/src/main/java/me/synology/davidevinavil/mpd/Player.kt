package me.synology.davidevinavil.mpd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Quello che si legge quando il player non si raggiunge. */
const val OFF = "Disconnesso"

/**
 * Stato del player e comandi. Lo stato mostrato e' sempre quello letto da MPD:
 * dopo un comando si rilegge, e "idle" avvisa quando cambia qualcosa da fuori.
 * Il collegamento resta aperto solo con l'app a schermo.
 */
object Player {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context

    /** stato letto da MPD; quello da mostrare e comandare e' "status": Deezer se e' attivo, se no MPD */
    private var mStatus by mutableStateOf(Status())
    private var mSong by mutableStateOf<Song?>(null)
    val status: Status get() = if (Deezer.active) Deezer.status else mStatus
    val song: Song? get() = if (Deezer.active) Deezer.song else mSong
    var art by mutableStateOf<Bitmap?>(null); private set
    /** quando e' stato letto lo stato: il tempo del brano prosegue da li' */
    private var mAt by mutableStateOf(0L)
    val at: Long get() = if (Deezer.active) Deezer.at else mAt
    /** null = collegato; altrimenti cosa sta facendo o perche' non si collega */
    var info by mutableStateOf<String?>("collegamento…"); private set
    /** il player non si raggiunge (fuori casa, spento…): si dice "Disconnesso" e basta */
    var off by mutableStateOf(false); private set
    /** il motivo preciso, per le impostazioni */
    var cause by mutableStateOf(""); private set
    var failed by mutableStateOf(false); private set
    var via by mutableStateOf(""); private set
    /** volume chiesto e non ancora confermato dal player */
    var volAsk by mutableStateOf<Int?>(null); private set
    /** posizione chiesta con la corona e non ancora confermata */
    var seekAsk by mutableStateOf<Double?>(null); private set
    /** avviso breve in fondo allo schermo */
    var note by mutableStateOf<String?>(null); private set
    var noteOk by mutableStateOf(false); private set
    /** cresce quando cambia la coda */
    private var mQueueVer by mutableStateOf(0)
    val queueVer: Int get() = mQueueVer + Deezer.queueVer

    private val link = MutableStateFlow<Link?>(null)
    private val reading = Mutex()
    private var job: Job? = null
    private var bye: Job? = null
    private var noteJob: Job? = null
    private var artJob: Job? = null
    private var artFor: String? = null
    private val arts = object : LruCache<String, Bitmap>(12 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val seeks = Channel<Pair<String, Double>>(Channel.CONFLATED)
    private val vols = Channel<Int>(Channel.CONFLATED)

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        Conf.init(app); Covers.init(app); Covers.schedule(app)
        // avanzamento: si aspetta che la corona si fermi un attimo, poi si va all'ultimo punto scelto
        scope.launch {
            for (first in seeks) {
                var v = first
                while (true) { delay(250); val n = seeks.tryReceive().getOrNull() ?: break; v = n }
                if (v.first.startsWith("d")) Deezer.cmd("seek", "seconds" to v.second.toInt())
                else io { it.cmd("seekid", v.first, "%.1f".format(java.util.Locale.ROOT, v.second)) }
                link.value?.let { l -> try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { } }
                if (seekAsk == v.second) seekAsk = null
            }
        }
        // il volume va a raffica con la corona: si manda solo l'ultimo valore
        scope.launch {
            for (v in vols) {
                io { it.cmd("setvol", v.toString()) }
                if (volAsk == v) { link.value?.let { l -> try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { } }; if (volAsk == v) volAsk = null }
            }
        }
    }

    // ── collegamento ───────────────────────────────────────

    fun start() {
        if (!visible) Net.tried = false
        visible = true; bye?.cancel()
        if (job?.isActive != true) { if (off) { info = "collegamento…"; failed = false; off = false }; job = scope.launch { loop() } }
        // il collegamento tenuto in sottofondo puo' essere vecchio: si rilegge subito
        else link.value?.let { l -> scope.launch { try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { } } }
        Deezer.reopen()
        live()
    }

    /** App non piu' a schermo: qualche secondo di margine (tastiera, polso abbassato un attimo). */
    // app chiusa: dopo 4 s ci si scollega sempre (niente notifica fissa, niente rete in sottofondo)
    fun stop() { visible = false; bye?.cancel(); bye = scope.launch { delay(4000); if (Live.on) Live.stop(app); halt() } }

    // ── notifica fissa (Live.kt) ───────────────────────────

    private var visible = false
    private var quiet: Job? = null
    private var ending: Job? = null

    /**
     * Accende, aggiorna o spegne la notifica secondo lo stato letto. Parte solo con
     * l'app a schermo (regola di Android). In pausa o senza collegamento resta 5
     * minuti, poi si spegne da sola per non consumare batteria.
     */
    fun live() {
        if (!::app.isInitialized) return
        // notifica fissa tolta: ad app chiusa l'orologio non deve ricevere niente
        if (Live.on) Live.stop(app)
        return
        val ok = Conf.live != Show.NONE && Live.allowed(app)
        val going = link.value != null && status.going
        if (!Live.on) { if (ok && going && visible) Live.start(app); return }
        if (!ok) { Live.stop(app); return }
        if (link.value != null && status.state == "stop") {
            // con il ponte Deezer si aspetta un attimo: magari MPD si e' fermato perche' parte Deezer, o viceversa
            if (!Deezer.shown) Live.stop(app)
            else if (ending == null) ending = scope.launch { delay(4000); ending = null; if (status.state == "stop") Live.stop(app) }
            return
        }
        ending?.cancel(); ending = null
        if (going) { quiet?.cancel(); quiet = null }
        else if (quiet == null) quiet = scope.launch { delay(5 * 60_000); quiet = null; Live.stop(app) }
        Live.update(app)
    }

    /** Notifica spenta: con l'app chiusa non serve piu' nemmeno il collegamento. */
    fun liveGone() { quiet?.cancel(); quiet = null; ending?.cancel(); ending = null; if (!visible) halt() }

    private fun halt() { Deezer.hide(); if (link.value != null) Diag.log(app, "player scollegato"); job?.cancel(); job = null; link.value?.close(); link.value = null }

    /** Server o strada cambiati: si ricomincia da capo. */
    fun restart() {
        halt(); Net.tried = false
        mStatus = Status(); mSong = null; art = null; artFor = null; volAsk = null; seekAsk = null; via = ""
        info = "collegamento…"; failed = false; off = false; last = null
        job = scope.launch { loop() }
    }

    private suspend fun loop() {
        var wait = 1000L
        while (true) {
            val s = Conf.server ?: run { info = "nessun player"; failed = true; return }
            var l: Link? = null
            var good = false
            try {
                if (info == null) info = "collegamento…"
                val x = Net.link(app, Conf.mode, s) { if (!off) { info = it; failed = false } else cause = it }   // gia' "Disconnesso": si riprova senza dirlo ogni volta
                l = x
                session(x) { wait = 1000; good = true }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                // chiuso apposta (altro player o altra strada): il suo errore non va mostrato
                currentCoroutineContext().ensureActive()
                if (e is MpdError) { info = Net.why(e, s); failed = true; off = false }   // risponde, ma rifiuta: password
                else if (good) { info = "collegamento…"; failed = false }   // caduto adesso: si riprova subito
                else { cause = Net.why(e, s); info = OFF; failed = true; off = true }
                if (e is Away) wait = 15_000   // fuori casa: inutile insistere ogni pochi secondi
            } finally {
                l?.close()
                if (link.value === l) link.value = null
                live()
            }
            delay(wait); wait = if (wait > 8000) 1000 else (wait * 2).coerceAtMost(8000)
        }
    }

    private suspend fun session(l: Link, ready: () -> Unit) {
        read(l)
        // Deezer sul player: stessa strada di MPD (telefono o Wi-Fi)
        val dz = if (l.server.deezer) withContext(Dispatchers.IO) { l.way.ponte(l.server.host, l.server.dzPort) } else null
        if (dz != null) Deezer.first(dz) else Deezer.hide()
        via = "${l.way.label}, ${l.ms} ms"
        Diag.log(app, "player collegato via ${l.way.label}" + if (visible) " (app aperta)" else " (app chiusa)")
        info = null; failed = false; off = false; link.value = l; mQueueVer++
        live()
        ready()
        coroutineScope {
            launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val ch = l.idle.cmd("idle", "player", "mixer", "playlist", "options", "output").filter { it.first == "changed" }.map { it.second }
                        withContext(Dispatchers.Main) { read(l); Deezer.wake(); if ("playlist" in ch || "output" in ch) mQueueVer++ }
                    }
                } finally { l.close() }
            }
            if (dz != null) launch { Deezer.run(dz) { visible } }
            // Wi-Fi acceso perche' il telefono non c'era o non rispondeva: appena funziona si ripassa da lui
            if (Conf.mode == Mode.AUTO && l.way.label == "Wi-Fi") launch {
                while (true) {
                    delay(30_000)
                    if (withContext(Dispatchers.IO) { phoneNear(app) } && Net.phoneWorks(app, l.server)) { Diag.log(app, "telefono tornato: lascio il Wi-Fi"); throw IOException("torno al telefono") }
                }
            }
            // si accorge se la rete e' caduta senza avvisare (e tiene aperto il collegamento dei comandi)
            // (con l'app chiusa e solo la notifica fissa, ogni minuto: meno risvegli della radio)
            launch { try { while (true) { delay(if (visible) 20_000 else 60_000); withContext(Dispatchers.IO) { l.m.cmd("ping") } } } finally { l.close() } }
        }
    }

    private suspend fun read(l: Link) = reading.withLock {
        val r = withContext(Dispatchers.IO) { l.m.batch(listOf(listOf("status"), listOf("currentsong"))) }
        val was = status.songId
        mStatus = Parse.status(r[0]); if (status.songId != was) seekAsk = null; mAt = SystemClock.elapsedRealtime()
        mSong = Parse.songs(r[1]).firstOrNull()
        picture(l)
        if (link.value === l) live()
    }

    /** Posizione nel brano adesso. */
    fun now(): Double = (status.elapsed + if (status.playing) (SystemClock.elapsedRealtime() - at) / 1000.0 else 0.0).let { if (status.duration > 0) it.coerceAtMost(status.duration) else it }

    // ── comandi ────────────────────────────────────────────

    /** Senza collegamento ogni errore ha lo stesso motivo: si dice solo quello. */
    fun say(t: String, ok: Boolean = false) { note = if (off && !ok) OFF else t; noteOk = ok; noteJob?.cancel(); noteJob = scope.launch { delay(3500); note = null } }

    /**
     * Una richiesta al player non e' riuscita: prima di dare la colpa a Deezer o allo spettro si guarda
     * se MPD risponde ancora. Se no il motivo e' uno solo: non si e' collegati.
     */
    suspend fun lost(t: String) {
        if (!off) {
            val a = link.value
            val alive = a != null && scope.async(Dispatchers.IO) { try { a.m.cmd("ping"); true } catch (e: Exception) { false } }.let { withTimeoutOrNull(3000) { it.await() } == true }
            if (!alive) { a?.close(); say(OFF); return }
        }
        say(t)
    }

    /** Esegue con il collegamento; appena aperta l'app aspetta che sia pronto. Null = non riuscito (l'avviso e' gia' dato). */
    suspend fun <T> io(block: (Mpd) -> T): T? {
        val l = link.value ?: soon() ?: run { say(OFF); return null }
        return try { withContext(Dispatchers.IO) { block(l.m) } }
        catch (e: MpdError) { say(if (e.code == 4) "serve la password" else e.message ?: "comando rifiutato"); null }
        catch (e: IOException) { l.close(); say("comando non riuscito"); null }
    }

    /** Appena aperta l'app il collegamento sta arrivando: lo si aspetta un po', ma non se si sa gia' che non c'e'. */
    private suspend fun soon(): Link? = if (off) null else withTimeoutOrNull(10_000) { combine(link, snapshotFlow { off }) { l, o -> l to o }.first { it.first != null || it.second }.first }

    /** Letture lunghe (coda intera): su un collegamento a parte, cosi' i comandi non aspettano. */
    /** Copertine gia' pronte, se il player e' pure-bit. */
    val ready get() = link.value?.ready

    suspend fun <T> big(block: (Mpd) -> T): T? {
        val l = link.value ?: soon() ?: return null
        return try { withContext(Dispatchers.IO) { val m = l.openExtra(); try { m.light(); block(m) } finally { m.close() } } }
        catch (e: MpdError) { null } catch (e: IOException) { null }
    }

    /** I comandi si calcolano dallo stato letto in quel momento. */
    fun act(cmds: (Status) -> List<List<String>>) {
        scope.launch {
            io { m -> m.batch(cmds(Parse.status(m.cmd("status")))) }
            link.value?.let { l -> try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { } }
        }
    }

    /** Comando a chi sta suonando: Deezer se e' attivo, se no MPD. Appena aperta l'app si aspetta di saperlo. */
    private fun ctl(dz: suspend () -> Unit, mpd: () -> Unit) {
        scope.launch { if (link.value == null && soon() == null) { say(OFF); return@launch }; Deezer.check(); if (Deezer.active) dz() else mpd() }
    }
    /** Stato di Deezer cambiato: copertina, corona e notifica fissa. */
    fun dzChanged() {
        if (!::app.isInitialized) return
        if (status.songId != seekFor) { seekFor = status.songId; if (seekAsk != null) seekAsk = null }
        link.value?.let { picture(it); live() }
    }
    private var seekFor: String? = null
    /** Azioni di Deezer che devono finire anche se si cambia pagina. */
    fun deezer(done: String? = null, f: suspend () -> Boolean) { scope.launch { if (f() && done != null) say(done, true) } }
    /** Copertina da internet, dalla stessa strada del player (chiamata bloccante). */
    fun dzCover(key: String): ByteArray? { val l = link.value ?: return null; return Deezer.download(key) { l.way.web(it) } }

    /** Collegamento a internet (testi), dalla stessa strada del player. */
    fun web(u: java.net.URL) = link.value?.way?.web(u) ?: u.openConnection() as java.net.HttpURLConnection

    /** La coda di chi sta suonando. */
    suspend fun queue(): List<Song>? = if (Deezer.active) Deezer.queue() else big { Parse.songs(it.cmd("playlistinfo")) }

    fun toggle() = ctl({ Deezer.cmd("toggle") }) { val st = song?.stream == true; act { Cmd.toggle(it, st) } }
    /** Stop vero: il brano riparte dall'inizio. */
    fun stopPlay() = ctl({ Deezer.cmd("stop") }) { act { listOf(listOf("stop")) } }
    fun next() = ctl({ Deezer.cmd("next") }) { act { listOf(listOf("next")) } }
    fun prev() = ctl({ Deezer.cmd("previous") }) { act { listOf(listOf("previous")) } }
    fun random() = ctl({ Deezer.shuffle() }) { act { listOf(listOf("random", if (it.random) "0" else "1")) } }
    fun repeat() = ctl({ Deezer.repeat() }) { act { Cmd.repeat(it) } }
    /** Brano della coda: quelli di Deezer hanno la posizione ("d12"), quelli di MPD il loro id. */
    fun play(id: String) { if (id.startsWith("d")) scope.launch { Deezer.cmd("jump", "index" to id.drop(1).toInt()) } else act { listOf(listOf("playid", id)) } }
    fun output(id: String) = act { listOf(listOf("toggleoutput", id)) }

    fun volume(delta: Int): Boolean {
        val cur = volAsk ?: status.volume ?: return false
        val v = Cmd.volume(cur, delta, Conf.max)
        if (v != cur) { volAsk = v; vols.trySend(v) }
        return true
    }

    /** Avanti o indietro nel brano; false se non si puo' (radio, player fermo). */
    fun seek(delta: Int): Boolean {
        val s = status; val id = s.songId
        if (id == null || s.duration <= 0 || s.state == "stop") return false
        val to = Cmd.seek(seekAsk ?: now(), delta, s.duration)
        seekAsk = to; seeks.trySend(id to to)
        return true
    }

    suspend fun radio(e: Entry): Boolean = io { Cmd.radio(it, e.path, Conf.replace); true } ?: false

    // ── riprendi (solo pure-bit) ───────────────────────────

    private var last by mutableStateOf<org.json.JSONObject?>(null)

    /** Legge dal player l'ultimo ascolto di MPD e l'ultima radio. */
    suspend fun readAgain() { val l = link.value ?: soon() ?: return; last = withContext(Dispatchers.IO) { l.ready.api("/api/riprendi") } }

    /** "Titolo · 3 di 12" o il nome della radio; null se non c'e', o se e' quello che sta gia' suonando. */
    fun again(what: String): String? {
        val s = mSong
        if (!Deezer.active && mStatus.state != "stop" && s != null && s.stream == (what == "radio")) return null
        val j = last?.optJSONObject(what) ?: return null
        val t = j.optString("t").ifBlank { return null }
        val n = j.optInt("totale")
        return if (n > 1) "$t · ${j.optInt("indice") + 1} di $n" else t
    }

    suspend fun resume(what: String): Boolean {
        val l = link.value ?: soon() ?: run { say(OFF); return false }
        val r = withContext(Dispatchers.IO) { l.ready.api("/api/riprendi", org.json.JSONObject().put("cosa", what)) }
        if (r == null) { lost("pure-bit non risponde"); return false }
        r.optString("errore").let { if (it.isNotBlank()) { say(it); return false } }
        try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { }
        return true
    }

    // ── copertina ──────────────────────────────────────────

    private fun picture(l: Link) {
        val s = song
        if (!Conf.cover || s == null || s.stream) { artJob?.cancel(); art = null; artFor = null; return }
        if (artFor == s.file) return
        artFor = s.file
        artJob?.cancel()
        arts.get(s.file)?.let { art = it; return }
        art = null
        val album = Covers.key(s)
        // su un collegamento a parte: i comandi non aspettano l'immagine
        artJob = scope.launch {
            val b = try {
                withContext(Dispatchers.IO) {
                    // gia' sull'orologio: subito, senza rete
                    Covers.big(album) ?: if (Deezer.mine(album)) dzCover(album)?.let { d -> Covers.save(album, d); shrink(d) } else run {
                        l.ready.get(s.file, false)?.let { d -> Covers.save(album, d); return@run shrink(d) }
                        val m = l.openExtra()
                        try { (m.picture("readpicture", s.file) ?: m.picture("albumart", s.file))?.let { d -> Covers.save(album, d); shrink(d) } } finally { m.close() }
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (artFor == s.file) { art = b; if (b != null) arts.put(s.file, b) }
        }
    }

    fun coverChanged() { artFor = null; link.value?.let { picture(it) } ?: run { art = null } }

    private fun shrink(d: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(d, 0, d.size, o)
        var k = 1
        while (minOf(o.outWidth, o.outHeight) / (k * 2) >= 450) k *= 2
        return BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = k })
    }
}
