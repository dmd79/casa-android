package me.synology.davidevinavil.mpd

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Quello che si legge quando il player non si raggiunge. */
const val OFF = "Disconnesso"

/** Numeri del database, per la scheda in cima alla home. */
data class Stats(val version: String = "", val songs: Int = 0, val playtime: Long = 0)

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
    val status: Status get() = if (Deezer.active) Deezer.status else PureBit.status ?: mStatus
    val song: Song? get() = if (Deezer.active) Deezer.song else PureBit.song ?: mSong
    val mpdStopped get() = mStatus.state == "stop"
    val mpdSong get() = mSong
    /** suona una radio */
    val stream get() = !Deezer.active && !PureBit.ready && mSong?.stream == true
    /** numero del brano di Deezer, in corso o pronto a ripartire: serve a mix e playlist */
    val dzId: Long? get() = song?.file?.takeIf { it.startsWith("deezer:") }?.substringAfterLast('/')?.toLongOrNull()
    /** "44100:16:2" da status */
    var audio by mutableStateOf<String?>(null); private set
    private var mAt by mutableStateOf(0L)
    val at: Long get() = if (Deezer.active) Deezer.at else mAt
    /** null = collegato; altrimenti cosa sta facendo o perche' non si collega */
    var info by mutableStateOf<String?>("collegamento…"); private set
    var failed by mutableStateOf(false); private set
    /** il player non si raggiunge (fuori casa, spento…): si dice "Disconnesso" e basta */
    var off by mutableStateOf(false); private set
    /** il motivo preciso, per le impostazioni */
    var cause by mutableStateOf(""); private set
    var stats by mutableStateOf(Stats()); private set
    var note by mutableStateOf<String?>(null); private set
    /** verde se e' andata bene, rosso se no */
    var noteOk by mutableStateOf(false); private set
    /** cresce quando cambia la coda */
    private var mQueueVer by mutableStateOf(0)
    val queueVer: Int get() = mQueueVer + Deezer.queueVer + PureBit.ver
    /** volume chiesto e non ancora confermato dal player */
    var volAsk by mutableStateOf<Int?>(null); private set

    private var m: Mpd? = null
    private var idle: Mpd? = null
    private val reading = Mutex()
    private var job: Job? = null
    private var bye: Job? = null
    private var noteJob: Job? = null
    private val vols = Channel<Int>(Channel.CONFLATED)

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        Conf.init(app); Art.init(app)
        // il volume va a raffica col cursore: si manda solo l'ultimo valore
        scope.launch {
            for (v in vols) {
                io { it.cmd("setvol", v.toString()) }
                if (volAsk == v) { reread(); if (volAsk == v) volAsk = null }
            }
        }
    }

    /** indirizzo in numeri a cui MPD ha risposto: il ponte Deezer si cerca li' */
    @Volatile private var ip: String? = null

    private fun open(s: Server, readMs: Int): Mpd =
        Net.home(app).let { n -> Mpd.open(n?.socketFactory?.createSocket() ?: Socket(), InetSocketAddress(Net.find(app, s.host).also { ip = it.hostAddress }, s.port), s.pass, 4000, readMs) }

    fun start() {
        bye?.cancel()
        if (job?.isActive != true) { off = false; job = scope.launch { loop() } } else scope.launch { reread() }
        Deezer.reopen(); PureBit.wake()
    }

    var visible = false; private set

    fun shown(v: Boolean) { visible = v; if (v) start() else stop() }

    /** App non piu' a schermo: qualche secondo di margine, poi si chiude il collegamento (non con la notifica accesa). */
    fun stop() { bye?.cancel(); bye = scope.launch { delay(8000); if (!Notify.on) halt() } }

    /** Notifica tolta: con l'app chiusa non serve piu' il collegamento. */
    fun notifyGone() { if (!visible) halt() }

    private fun halt() { Deezer.hide(); PureBit.hide(); job?.cancel(); job = null; m?.close(); idle?.close(); m = null; idle = null }

    /** Player cambiato: si ricomincia da capo. */
    fun restart() {
        halt()
        Deezer.hide()
        mStatus = Status(); mSong = null; audio = null; stats = Stats(); volAsk = null
        info = "collegamento…"; failed = false; off = false; mQueueVer++
        Art.reset()
        job = scope.launch { loop() }
    }

    private suspend fun loop() {
        var wait = 1000L
        while (true) {
            val s = Conf.server ?: run { info = "nessun player: aggiungilo in Impostazioni"; failed = true; return }
            var a: Mpd? = null; var b: Mpd? = null
            var good = false
            try {
                // dopo un tentativo fallito resta "Disconnesso": si riprova senza dirlo ogni volta
                if (!off) { info = "collegamento a ${s.label}…"; failed = false }
                if (withContext(Dispatchers.IO) { Net.outside(app, s.host) }) throw IOException("il telefono non è sulla rete di casa")
                a = withContext(Dispatchers.IO) { open(s, 8000) }
                b = withContext(Dispatchers.IO) { open(s, 0) }
                m = a; idle = b
                session(a, b) { wait = 100; good = true }   // era collegato: se cade si riprova subito
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                // chiuso apposta (altro player, app chiusa): il suo errore non va mostrato
                currentCoroutineContext().ensureActive()
                if (e is MpdError) { info = why(e, s); failed = true; off = false }   // risponde, ma rifiuta: password
                else if (good) { info = "collegamento a ${s.label}…"; failed = false }   // caduto adesso: si riprova subito
                else { cause = why(e, s); info = OFF; failed = true; off = true }
            } finally {
                a?.close(); b?.close()
                if (m === a) { m = null; idle = null }   // potrebbe essercene gia' uno nuovo
            }
            delay(wait); wait = (wait * 2).coerceIn(1000, 8000)
        }
    }

    private suspend fun session(a: Mpd, b: Mpd, ready: () -> Unit) {
        read(a)
        val s = Conf.server
        val dz = if (s != null && s.deezer) DzApi(ip ?: s.host, s.dzPort) { Net.http(app, it, Deezer.misses) } else null
        if (dz != null) Deezer.first(dz) else Deezer.hide()
        info = null; failed = false; off = false; mQueueVer++
        ready()
        scope.launch { try { val st = withContext(Dispatchers.IO) { a.cmd("stats").toMap() }; stats = Stats(a.version, st["songs"]?.toIntOrNull() ?: 0, st["db_playtime"]?.toLongOrNull() ?: 0) } catch (e: Exception) { } }
        coroutineScope {
            launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val ch = b.cmd("idle", "player", "mixer", "playlist", "options", "output", "database").filter { it.first == "changed" }.map { it.second }
                        withContext(Dispatchers.Main) { read(a); Deezer.wake(); PureBit.wake(); if ("playlist" in ch || "output" in ch) mQueueVer++ }
                    }
                } finally { a.close(); b.close() }
            }
            if (dz != null) launch { Deezer.run(dz) { visible } }
            launch { PureBit.run { visible } }
            // uscito di casa: si sa subito, senza aspettare che scada una richiesta
            launch { try { while (true) { delay(if (visible) 2000 else 20_000); if (withContext(Dispatchers.IO) { s != null && Net.outside(app, s.host) }) throw IOException("fuori casa") } } finally { a.close(); b.close() } }
            // si accorge se la rete e' caduta senza avvisare. Si chiudono sempre tutti e due: MPD chiude
            // quello dei comandi dopo un minuto di silenzio (telefono che dorme), e "idle" da solo
            // resterebbe in attesa, senza mai ricominciare e con Deezer staccato
            launch { try { while (true) { delay(20_000); withContext(Dispatchers.IO) { a.cmd("ping") } } } finally { a.close(); b.close() } }
        }
    }

    private suspend fun read(a: Mpd) = reading.withLock {
        val r = withContext(Dispatchers.IO) { a.batch(listOf(listOf("status"), listOf("currentsong"))) }
        mStatus = Parse.status(r[0]); mAt = SystemClock.elapsedRealtime()
        audio = r[0].toMap()["audio"]
        mSong = Parse.songs(r[1]).firstOrNull()
    }

    private suspend fun reread() { val a = m ?: return; try { read(a) } catch (e: IOException) { drop(a) } catch (e: MpdError) { } }

    /** Collegamento caduto: si chiude tutto e si ricomincia. */
    private fun drop(a: Mpd) { a.close(); if (m === a) idle?.close() }

    /** Posizione nel brano adesso. */
    fun now(): Double = (status.elapsed + if (status.playing) (SystemClock.elapsedRealtime() - at) / 1000.0 else 0.0).let { if (status.duration > 0) it.coerceAtMost(status.duration) else it }

    /** Senza collegamento ogni errore ha lo stesso motivo: si dice solo quello. */
    fun say(t: String, ok: Boolean = false) { note = if (off && !ok) OFF else t; noteOk = ok; noteJob?.cancel(); noteJob = scope.launch { delay(3500); note = null } }

    /**
     * Una richiesta al player non e' riuscita: prima di dare la colpa a Deezer o allo spettro si guarda
     * se MPD risponde ancora. Se no il motivo e' uno solo: non si e' collegati.
     */
    suspend fun lost(t: String) {
        if (!off) {
            val a = m
            val alive = a != null && scope.async(Dispatchers.IO) { try { a.cmd("ping"); true } catch (e: Exception) { false } }.let { withTimeoutOrNull(3000) { it.await() } == true }
            if (!alive) { if (a != null) drop(a); say(OFF); return }
        }
        say(t)
    }

    /** Esegue con il collegamento dei comandi. Null = non riuscito (l'avviso e' gia' dato). */
    suspend fun <T> io(block: (Mpd) -> T): T? {
        val a = m ?: run { say(info ?: "non collegato"); return null }
        return try { withContext(Dispatchers.IO) { block(a) } }
        catch (e: MpdError) { say(if (e.code == 4) "serve la password" else e.message ?: "comando rifiutato"); null }
        catch (e: IOException) { drop(a); say("comando non riuscito"); null }
    }

    /** Letture lunghe (coda intera, copertine): su un collegamento a parte, cosi' i comandi non aspettano. */
    suspend fun <T> big(block: (Mpd) -> T): T? {
        val s = Conf.server ?: return null
        if (m == null) return null
        return try { withContext(Dispatchers.IO) { val x = open(s, 30000); try { block(x) } finally { x.close() } } }
        catch (e: MpdError) { null } catch (e: IOException) { null }
    }

    private fun run(vararg c: List<String>) { scope.launch { io { it.batch(c.toList()) }; reread() } }

    /** Comando a chi sta suonando: Deezer se e' attivo, se no MPD. Appena aperta l'app si aspetta di saperlo, poi lo si chiede al ponte. */
    private fun ctl(dz: suspend () -> Unit, rest: suspend () -> Unit = dz, mpd: () -> List<List<String>>) {
        scope.launch {
            if (info != null && !failed) withTimeoutOrNull(6000) { snapshotFlow { info == null || failed }.first { it } }
            if (off) { say(OFF); return@launch }
            Deezer.check()
            if (Deezer.active) dz() else if (PureBit.ready) rest() else run(*mpd().toTypedArray())
        }
    }
    /** Stato di Deezer cambiato: qui lo schermo si aggiorna da solo. */
    fun dzChanged() { PureBit.wake() }
    /** Azioni di Deezer che devono finire anche se si cambia pagina. */
    fun deezer(done: String? = null, f: suspend () -> Boolean) { scope.launch { if (f() && done != null) say(done, true) } }

    /** Richiesta al player stesso (spettro, display): stesso indirizzo e stessa strada di MPD. Chiamata bloccante. */
    fun local(port: Int, path: String): java.net.HttpURLConnection {
        val h = ip ?: Conf.server?.host ?: throw IOException("nessun player")
        return Net.http(app, java.net.URL("http://${if (h.contains(':')) "[$h]" else h}:$port$path"), Deezer.misses)
    }

    /** Collegamento a internet (testi). */
    fun web(u: java.net.URL) = u.openConnection() as java.net.HttpURLConnection

    /** La coda di chi sta suonando. */
    suspend fun queue(): List<Song>? = if (Deezer.active || PureBit.ready) Deezer.queue() else big { Parse.songs(it.cmd("playlistinfo")) }

    fun toggle() = ctl({ Deezer.cmd("toggle") }, { Deezer.cmd("resume") }) { Cmd.toggle(status, stream) }
    fun next() = ctl({ Deezer.cmd("next") }, { Deezer.cmd("jump", "index" to status.pos + 1) }) { listOf(listOf("next")) }
    fun prev() = ctl({ Deezer.cmd("previous") }, { Deezer.cmd("jump", "index" to (status.pos - 1).coerceAtLeast(0)) }) { listOf(listOf("previous")) }
    fun stopPlay() = ctl({ Deezer.cmd("stop") }, { }) { listOf(listOf("stop")) }
    /** Brano della coda: quelli di Deezer hanno la posizione ("d12"), quelli di MPD il loro id. */
    fun play(id: String) { if (id.startsWith("d")) scope.launch { Deezer.cmd("jump", "index" to id.drop(1).toInt()) } else run(listOf("playid", id)) }
    fun random() = ctl({ Deezer.shuffle() }) { listOf(listOf("random", if (status.random) "0" else "1")) }
    fun repeat() = ctl({ Deezer.repeat() }) { Cmd.repeat(status) }
    fun seekTo(t: Double) { if (PureBit.ready) return; val id = status.songId ?: return; scope.launch { if (id.startsWith("d")) Deezer.cmd("seek", "seconds" to t.toInt()) else run(listOf("seekid", id, "%.1f".format(java.util.Locale.ROOT, t))) } }
    fun seekBy(d: Int) = seekTo(Cmd.seek(now(), d, status.duration))
    fun volume(v: Int) { volAsk = v; vols.trySend(v) }
    fun remove(id: String) = run(listOf("deleteid", id))
    /** Subito dopo il brano in corso. */
    fun playNext(id: String) { val p = status.pos; if (p >= 0) run(listOf("moveid", id, "${p + 1}")) }
    fun move(from: Int, to: Int) = run(listOf("move", "$from", "$to"))
    fun clear() = run(listOf("clear"))

    /** Radio in fondo alla coda, e parte subito: come dalla pagina web. */
    fun radio(name: String, path: String) { scope.launch { io { Cmd.radio(it, path, false) } ?: return@launch; reread(); say(name, true) } }

    /** Mette musica nella coda e avvisa quante voci sono entrate. */
    fun put(label: String, how: How, block: (Mpd, How) -> Int) {
        scope.launch {
            val n = io { block(it, how) } ?: return@launch
            reread()
            val done = (when (how) { How.REPLACE -> "$label: in riproduzione"; How.END -> (if (n == 1) "1 brano" else "$n brani") + " in coda"; How.START -> (if (n == 1) "1 brano" else "$n brani") + " all'inizio" })
            say(done, true)
        }
    }

    fun why(e: Throwable, s: Server?): String = when (e) {
        is MpdError -> if (e.code == 3) "password errata" else e.message ?: "comando rifiutato"
        is java.net.UnknownHostException -> "nome non trovato: ${s?.host}"
        is java.net.SocketTimeoutException -> "${s?.host}: nessuna risposta"
        is java.net.ConnectException, is java.net.NoRouteToHostException -> "${s?.host}:${s?.port} non raggiungibile"
        else -> e.message?.take(80) ?: "errore di rete"
    }
}
