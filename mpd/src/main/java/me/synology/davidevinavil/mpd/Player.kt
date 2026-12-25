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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Stato del player e comandi. Lo stato mostrato e' sempre quello letto da MPD:
 * dopo un comando si rilegge, e "idle" avvisa quando cambia qualcosa da fuori.
 * Il collegamento resta aperto solo con l'app a schermo.
 */
object Player {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context

    var status by mutableStateOf(Status()); private set
    var song by mutableStateOf<Song?>(null); private set
    var art by mutableStateOf<Bitmap?>(null); private set
    /** quando e' stato letto lo stato: il tempo del brano prosegue da li' */
    var at by mutableStateOf(0L); private set
    /** null = collegato; altrimenti cosa sta facendo o perche' non si collega */
    var info by mutableStateOf<String?>("collegamento…"); private set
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
    var queueVer by mutableStateOf(0); private set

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
                io { it.cmd("seekid", v.first, "%.1f".format(java.util.Locale.ROOT, v.second)) }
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
        visible = true; bye?.cancel()
        if (job?.isActive != true) job = scope.launch { loop() }
        // il collegamento tenuto in sottofondo puo' essere vecchio: si rilegge subito
        else link.value?.let { l -> scope.launch { try { read(l) } catch (e: IOException) { l.close() } catch (e: MpdError) { } } }
        live()
    }

    /** App non piu' a schermo: qualche secondo di margine (tastiera, polso abbassato un attimo). */
    fun stop() { visible = false; bye?.cancel(); bye = scope.launch { delay(4000); if (!Live.on) halt() else Diag.log(app, "app chiusa: resto collegato per la notifica fissa") } }

    // ── notifica fissa (Live.kt) ───────────────────────────

    private var visible = false
    private var quiet: Job? = null

    /**
     * Accende, aggiorna o spegne la notifica secondo lo stato letto. Parte solo con
     * l'app a schermo (regola di Android). In pausa o senza collegamento resta 5
     * minuti, poi si spegne da sola per non consumare batteria.
     */
    fun live() {
        if (!::app.isInitialized) return
        val ok = Conf.live != Show.NONE && Live.allowed(app)
        val going = link.value != null && status.playing
        if (!Live.on) { if (ok && going && visible) Live.start(app); return }
        if (!ok || link.value != null && status.state == "stop") { Live.stop(app); return }
        if (going) { quiet?.cancel(); quiet = null }
        else if (quiet == null) quiet = scope.launch { delay(5 * 60_000); quiet = null; Live.stop(app) }
        Live.update(app)
    }

    /** Notifica spenta: con l'app chiusa non serve piu' nemmeno il collegamento. */
    fun liveGone() { quiet?.cancel(); quiet = null; if (!visible) halt() }

    private fun halt() { if (link.value != null) Diag.log(app, "player scollegato"); job?.cancel(); job = null; link.value?.close(); link.value = null }

    /** Server o strada cambiati: si ricomincia da capo. */
    fun restart() {
        halt()
        status = Status(); song = null; art = null; artFor = null; volAsk = null; seekAsk = null; via = ""
        info = "collegamento…"; failed = false
        job = scope.launch { loop() }
    }

    private suspend fun loop() {
        var wait = 1000L
        while (true) {
            val s = Conf.server ?: run { info = "nessun player"; failed = true; return }
            var l: Link? = null
            try {
                if (info == null) info = "collegamento…"
                val x = Net.link(app, Conf.mode, s) { info = it; failed = false }
                l = x
                session(x) { wait = 1000 }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                // chiuso apposta (altro player o altra strada): il suo errore non va mostrato
                currentCoroutineContext().ensureActive()
                info = Net.why(e, s); failed = true
            } finally {
                l?.close()
                if (link.value === l) link.value = null
                live()
            }
            delay(wait); wait = (wait * 2).coerceAtMost(8000)
        }
    }

    private suspend fun session(l: Link, ready: () -> Unit) {
        read(l)
        via = "${l.way.label}, ${l.ms} ms"
        Diag.log(app, "player collegato via ${l.way.label}" + if (visible) " (app aperta)" else " (app chiusa)")
        info = null; failed = false; link.value = l; queueVer++
        live()
        ready()
        coroutineScope {
            launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val ch = l.idle.cmd("idle", "player", "mixer", "playlist", "options", "output").filter { it.first == "changed" }.map { it.second }
                        withContext(Dispatchers.Main) { read(l); if ("playlist" in ch || "output" in ch) queueVer++ }
                    }
                } finally { l.close() }
            }
            // si accorge se la rete e' caduta senza avvisare (e tiene aperto il collegamento dei comandi)
            // (con l'app chiusa e solo la notifica fissa, ogni minuto: meno risvegli della radio)
            launch { try { while (true) { delay(if (visible) 20_000 else 60_000); withContext(Dispatchers.IO) { l.m.cmd("ping") } } } finally { l.close() } }
        }
    }

    private suspend fun read(l: Link) = reading.withLock {
        val r = withContext(Dispatchers.IO) { l.m.batch(listOf(listOf("status"), listOf("currentsong"))) }
        val was = status.songId
        status = Parse.status(r[0]); if (status.songId != was) seekAsk = null; at = SystemClock.elapsedRealtime()
        song = Parse.songs(r[1]).firstOrNull()
        picture(l)
        if (link.value === l) live()
    }

    /** Posizione nel brano adesso. */
    fun now(): Double = (status.elapsed + if (status.playing) (SystemClock.elapsedRealtime() - at) / 1000.0 else 0.0).let { if (status.duration > 0) it.coerceAtMost(status.duration) else it }

    // ── comandi ────────────────────────────────────────────

    fun say(t: String, ok: Boolean = false) { note = t; noteOk = ok; noteJob?.cancel(); noteJob = scope.launch { delay(3500); note = null } }

    /** Esegue con il collegamento; appena aperta l'app aspetta che sia pronto. Null = non riuscito (l'avviso e' gia' dato). */
    suspend fun <T> io(block: (Mpd) -> T): T? {
        val l = link.value ?: withTimeoutOrNull(10_000) { link.filterNotNull().first() } ?: run { say("non collegato"); return null }
        return try { withContext(Dispatchers.IO) { block(l.m) } }
        catch (e: MpdError) { say(if (e.code == 4) "serve la password" else e.message ?: "comando rifiutato"); null }
        catch (e: IOException) { l.close(); say("comando non riuscito"); null }
    }

    /** Letture lunghe (coda intera): su un collegamento a parte, cosi' i comandi non aspettano. */
    suspend fun <T> big(block: (Mpd) -> T): T? {
        val l = link.value ?: withTimeoutOrNull(10_000) { link.filterNotNull().first() } ?: return null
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

    fun toggle() { val st = song?.stream == true; act { Cmd.toggle(it, st) } }
    /** Stop vero: il brano riparte dall'inizio. */
    fun stopPlay() = act { listOf(listOf("stop")) }
    fun next() = act { listOf(listOf("next")) }
    fun prev() = act { listOf(listOf("previous")) }
    fun random() = act { listOf(listOf("random", if (it.random) "0" else "1")) }
    fun repeat() = act { Cmd.repeat(it) }
    fun play(id: String) = act { listOf(listOf("playid", id)) }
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

    // ── copertina ──────────────────────────────────────────

    private fun picture(l: Link) {
        val s = song
        if (!Conf.cover || s == null || s.stream) { artJob?.cancel(); art = null; artFor = null; return }
        if (artFor == s.file) return
        artFor = s.file
        artJob?.cancel()
        arts.get(s.file)?.let { art = it; return }
        art = null
        val album = s.file.substringBeforeLast('/', s.file)
        // su un collegamento a parte: i comandi non aspettano l'immagine
        artJob = scope.launch {
            val b = try {
                withContext(Dispatchers.IO) {
                    // gia' sull'orologio: subito, senza rete
                    Covers.big(album) ?: run {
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
