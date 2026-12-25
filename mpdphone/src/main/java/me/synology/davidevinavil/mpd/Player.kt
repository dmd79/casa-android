package me.synology.davidevinavil.mpd

import android.content.Context
import android.os.SystemClock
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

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

    var status by mutableStateOf(Status()); private set
    var song by mutableStateOf<Song?>(null); private set
    /** "44100:16:2" da status */
    var audio by mutableStateOf<String?>(null); private set
    var at by mutableStateOf(0L); private set
    /** null = collegato; altrimenti cosa sta facendo o perche' non si collega */
    var info by mutableStateOf<String?>("collegamento…"); private set
    var failed by mutableStateOf(false); private set
    var stats by mutableStateOf(Stats()); private set
    var note by mutableStateOf<String?>(null); private set
    /** cresce quando cambia la coda */
    var queueVer by mutableStateOf(0); private set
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

    private fun open(s: Server, readMs: Int): Mpd =
        Mpd.open(Socket(), InetSocketAddress(s.host, s.port), s.pass, 4000, readMs)

    fun start() {
        bye?.cancel()
        if (job?.isActive != true) job = scope.launch { loop() } else scope.launch { reread() }
    }

    var visible = false; private set

    fun shown(v: Boolean) { visible = v; if (v) start() else stop() }

    /** App non piu' a schermo: qualche secondo di margine, poi si chiude il collegamento (non con la notifica accesa). */
    fun stop() { bye?.cancel(); bye = scope.launch { delay(8000); if (!Notify.on) halt() } }

    /** Notifica tolta: con l'app chiusa non serve piu' il collegamento. */
    fun notifyGone() { if (!visible) halt() }

    private fun halt() { job?.cancel(); job = null; m?.close(); idle?.close(); m = null; idle = null }

    /** Player cambiato: si ricomincia da capo. */
    fun restart() {
        halt()
        status = Status(); song = null; audio = null; stats = Stats(); volAsk = null
        info = "collegamento…"; failed = false; queueVer++
        Art.reset()
        job = scope.launch { loop() }
    }

    private suspend fun loop() {
        var wait = 1000L
        while (true) {
            val s = Conf.server ?: run { info = "nessun player: aggiungilo in Impostazioni"; failed = true; return }
            try {
                info = "collegamento a ${s.label}…"; failed = false
                val a = withContext(Dispatchers.IO) { open(s, 8000) }
                val b = try { withContext(Dispatchers.IO) { open(s, 0) } } catch (e: Exception) { a.close(); throw e }
                m = a; idle = b
                session(a, b)
                wait = 1000
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                info = why(e, s); failed = true
            } finally {
                m?.close(); idle?.close(); m = null; idle = null
            }
            delay(wait); wait = (wait * 2).coerceAtMost(8000)
        }
    }

    private suspend fun session(a: Mpd, b: Mpd) {
        read(a)
        info = null; failed = false; queueVer++
        scope.launch { try { val st = withContext(Dispatchers.IO) { a.cmd("stats").toMap() }; stats = Stats(a.version, st["songs"]?.toIntOrNull() ?: 0, st["db_playtime"]?.toLongOrNull() ?: 0) } catch (e: Exception) { } }
        coroutineScope {
            launch(Dispatchers.IO) {
                try {
                    while (true) {
                        val ch = b.cmd("idle", "player", "mixer", "playlist", "options", "output", "database").filter { it.first == "changed" }.map { it.second }
                        withContext(Dispatchers.Main) { read(a); if ("playlist" in ch || "output" in ch) queueVer++ }
                    }
                } finally { b.close() }
            }
            // si accorge se la rete e' caduta senza avvisare
            launch { try { while (true) { delay(20_000); withContext(Dispatchers.IO) { a.cmd("ping") } } } finally { a.close() } }
        }
    }

    private suspend fun read(a: Mpd) = reading.withLock {
        val r = withContext(Dispatchers.IO) { a.batch(listOf(listOf("status"), listOf("currentsong"))) }
        status = Parse.status(r[0]); at = SystemClock.elapsedRealtime()
        audio = r[0].toMap()["audio"]
        song = Parse.songs(r[1]).firstOrNull()
    }

    private suspend fun reread() { val a = m ?: return; try { read(a) } catch (e: IOException) { a.close() } catch (e: MpdError) { } }

    /** Posizione nel brano adesso. */
    fun now(): Double = (status.elapsed + if (status.playing) (SystemClock.elapsedRealtime() - at) / 1000.0 else 0.0).let { if (status.duration > 0) it.coerceAtMost(status.duration) else it }

    fun say(t: String) { note = t; noteJob?.cancel(); noteJob = scope.launch { delay(3500); note = null } }

    /** Esegue con il collegamento dei comandi. Null = non riuscito (l'avviso e' gia' dato). */
    suspend fun <T> io(block: (Mpd) -> T): T? {
        val a = m ?: run { say(info ?: "non collegato"); return null }
        return try { withContext(Dispatchers.IO) { block(a) } }
        catch (e: MpdError) { say(if (e.code == 4) "serve la password" else e.message ?: "comando rifiutato"); null }
        catch (e: IOException) { a.close(); say("comando non riuscito"); null }
    }

    /** Letture lunghe (coda intera, copertine): su un collegamento a parte, cosi' i comandi non aspettano. */
    suspend fun <T> big(block: (Mpd) -> T): T? {
        val s = Conf.server ?: return null
        if (m == null) return null
        return try { withContext(Dispatchers.IO) { val x = open(s, 30000); try { block(x) } finally { x.close() } } }
        catch (e: MpdError) { null } catch (e: IOException) { null }
    }

    private fun run(vararg c: List<String>) { scope.launch { io { it.batch(c.toList()) }; reread() } }

    fun toggle() = run(*Cmd.toggle(status, song?.stream == true).toTypedArray())
    fun next() = run(listOf("next"))
    fun prev() = run(listOf("previous"))
    fun stopPlay() = run(listOf("stop"))
    fun play(id: String) = run(listOf("playid", id))
    fun random() = run(listOf("random", if (status.random) "0" else "1"))
    fun repeat() = run(*Cmd.repeat(status).toTypedArray())
    fun seekTo(t: Double) { val id = status.songId ?: return; run(listOf("seekid", id, "%.1f".format(java.util.Locale.ROOT, t))) }
    fun seekBy(d: Int) = seekTo(Cmd.seek(now(), d, status.duration))
    fun volume(v: Int) { volAsk = v; vols.trySend(v) }
    fun remove(id: String) = run(listOf("deleteid", id))
    /** Subito dopo il brano in corso. */
    fun playNext(id: String) { val p = status.pos; if (p >= 0) run(listOf("moveid", id, "${p + 1}")) }
    fun move(from: Int, to: Int) = run(listOf("move", "$from", "$to"))
    fun clear() = run(listOf("clear"))

    /** Mette musica nella coda e avvisa quante voci sono entrate. */
    fun put(label: String, how: How, block: (Mpd, How) -> Int) {
        scope.launch {
            val n = io { block(it, how) } ?: return@launch
            reread()
            say(when (how) { How.REPLACE -> "$label: in riproduzione"; How.END -> (if (n == 1) "1 brano" else "$n brani") + " in coda"; How.START -> (if (n == 1) "1 brano" else "$n brani") + " all'inizio" })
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
