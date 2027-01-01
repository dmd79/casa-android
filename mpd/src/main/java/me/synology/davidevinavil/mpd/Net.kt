package me.synology.davidevinavil.mpd

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

open class NoNet(message: String) : IOException(message)
/** Il telefono c'e' e ha detto che al player non ci arriva (fuori casa): il Wi-Fi dell'orologio non serve. */
class Away(message: String) : NoNet(message)
/** Il telefono non c'e' proprio: Wear OS lo ha detto chiaramente, non e' una domanda rimasta senza risposta. */
class Absent : NoNet("telefono non collegato")

/** Una rete da usare; se e' stata chiesta al sistema va restituita con release(). */
class Way(val net: Network?, val label: String, private val tunnel: Tunnel? = null, private val free: () -> Unit = {}) {
    /** Collegamento per MPD, ancora da aprire, e il suo indirizzo. */
    fun socket(host: String, port: Int): Pair<java.net.Socket, InetSocketAddress> =
        if (tunnel != null) java.net.Socket() to InetSocketAddress("127.0.0.1", tunnel.port(host, port))
        else net!!.socketFactory.createSocket() to InetSocketAddress(numeric(host) { net.getAllByName(it) }, port)

    /** deezer-ponte sul player (chiamata bloccante). */
    fun ponte(host: String, port: Int): DzApi =
        if (tunnel != null) DzApi("127.0.0.1", tunnel.port(host, port)) { it.openConnection() as java.net.HttpURLConnection }
        else DzApi(try { numeric(host) { net!!.getAllByName(it) }.hostAddress ?: host } catch (e: IOException) { host }, port) { web(it) }

    /** Internet (copertine, testi): dal telefono va bene la rete di Wear OS. */
    fun web(u: java.net.URL) = (net?.openConnection(u) ?: u.openConnection()) as java.net.HttpURLConnection

    /** Pagina web del player (porta 80). */
    fun page(host: String, path: String): java.net.HttpURLConnection =
        if (tunnel != null) java.net.URL("http://127.0.0.1:${tunnel.port(host, 80)}$path").openConnection() as java.net.HttpURLConnection
        else { val h = numeric(host) { net!!.getAllByName(it) }.hostAddress ?: host; web(java.net.URL("http://${if (':' in h) "[$h]" else h}$path")) }

    /** Perche' il telefono non arriva al player, se lo ha detto. */
    val why get() = tunnel?.error

    private val done = AtomicBoolean(false)
    fun release() { if (done.compareAndSet(false, true)) free() }
}

/**
 * Copertine gia' pronte e rimpicciolite, se il player e' pure-bit (se no "off" e si
 * chiedono a MPD come sempre). Null = non ce l'ha: si prova con MPD.
 */
class Ready(private val open: (String) -> java.net.HttpURLConnection) {
    /** null = ancora da provare */
    @Volatile private var on: Boolean? = null

    /** Bloccante: lettura, o comando se c'e' "body". Null = non e' pure-bit, o non risponde; se rifiuta, il motivo e' in "errore". */
    fun api(path: String, body: org.json.JSONObject? = null): org.json.JSONObject? {
        if (on == false) return null
        return try {
            val c = open(path)
            try {
                c.connectTimeout = 4000; c.readTimeout = if (body != null) 20000 else 6000; c.useCaches = false
                if (body != null) {
                    c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val ok = c.responseCode == 200
                on = c.getHeaderField("Server").orEmpty().startsWith("pure-bit")
                val t = (if (ok) c.inputStream else c.errorStream)?.use { it.readBytes() }?.decodeToString().orEmpty()
                if (on != true) null else try { org.json.JSONObject(t) } catch (e: org.json.JSONException) { null }
            } finally { c.disconnect() }
        } catch (e: IOException) { null }
    }

    /** Bloccante. small = 320 px, se no 1200. */
    fun get(file: String, small: Boolean): ByteArray? {
        if (on == false) return null
        return try {
            val c = open("/api/copertina?u=" + java.net.URLEncoder.encode(file, "UTF-8") + if (small) "&p=1" else "")
            try {
                c.connectTimeout = 4000; c.readTimeout = if (on == true) 20000 else 6000; c.useCaches = false
                val ok = c.responseCode == 200
                on = c.getHeaderField("Server").orEmpty().startsWith("pure-bit")
                if (ok && on == true && c.contentType.orEmpty().startsWith("image/")) c.inputStream.use { it.readBytes() } else { c.errorStream?.use { it.readBytes() }; null }
            } finally { c.disconnect() }
        } catch (e: IOException) { if (on == null) on = false; null }
    }
}

/** Collegamento pronto: uno per i comandi e uno che aspetta le novita' (idle). */
class Link(val server: Server, val way: Way, val m: Mpd, val idle: Mpd, val ms: Int) {
    fun close() { m.close(); idle.close(); way.release() }
    val ready = Ready { way.page(server.host, it) }
    fun openExtra() = Net.mpd(way, server, 4000, 15000)
}

/**
 * Quale strada usare per arrivare al player:
 *  - Automatica: il telefono via Bluetooth (Tunnel.kt); se non riesce, il Wi-Fi
 *    se e' gia' acceso. Lo accende se il telefono non c'e' o non risponde (spento,
 *    modalita' aereo, app bloccata), una volta per apertura dell'app, e lo lascia
 *    appena dal telefono si arriva di nuovo al player. Se il telefono risponde
 *    che e' fuori casa non lo accende mai;
 *  - Solo telefono: Bluetooth e basta;
 *  - Solo Wi-Fi: lo accende, per usare l'orologio senza telefono.
 * Il Wi-Fi si accende solo per quest'ultima scelta, per "Cerca in rete" e per le
 * copertine con l'orologio in carica (Covers.kt).
 */
object Net {
    private fun cm(ctx: Context) = ctx.getSystemService(ConnectivityManager::class.java)

    private fun label(ctx: Context, n: Network): String {
        val c = cm(ctx).getNetworkCapabilities(n)
        return when {
            c == null -> "rete"
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "telefono"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "rete mobile"
            else -> "rete"
        }
    }

    private suspend fun request(ctx: Context, transport: Int, timeoutMs: Int, name: String, missing: String, why: String): Way {
        val t0 = SystemClock.elapsedRealtime()
        Diag.log(ctx, "$name chiesto ($why)")
        return try {
            suspendCancellableCoroutine { k ->
                val cm = cm(ctx)
                val once = AtomicBoolean(false)
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val me = this
                        if (once.compareAndSet(false, true)) {
                            val t1 = SystemClock.elapsedRealtime()
                            Diag.log(ctx, "$name pronto in ${Diag.dur(t1 - t0)} ($why)")
                            val w = Way(network, name) {
                                try { cm.unregisterNetworkCallback(me) } catch (_: Exception) { }
                                Diag.log(ctx, "$name lasciato dopo ${Diag.dur(SystemClock.elapsedRealtime() - t1)} ($why)")
                            }
                            // arrivato proprio mentre chi l'ha chiesto ha rinunciato: si restituisce subito
                            k.resume(w) { w.release() }
                        }
                    }
                    override fun onUnavailable() { if (once.compareAndSet(false, true)) k.resumeWith(Result.failure(NoNet(missing))) }
                }
                // la rete di casa va bene anche se in quel momento non c'e' internet
                val r = NetworkRequest.Builder().addTransportType(transport).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                try { cm.requestNetwork(r, cb, timeoutMs) } catch (e: Exception) { if (once.compareAndSet(false, true)) k.resumeWith(Result.failure(NoNet(missing))) }
                k.invokeOnCancellation { once.set(true); try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) { } }
            }
        } catch (e: Throwable) {
            Diag.log(ctx, "$name non arrivato dopo ${Diag.dur(SystemClock.elapsedRealtime() - t0)} ($why)")
            throw e
        }
    }

    suspend fun wifi(ctx: Context, why: String) = request(ctx, NetworkCapabilities.TRANSPORT_WIFI, 15000, "Wi-Fi", "Wi-Fi dell'orologio non disponibile", why)

    fun mpd(w: Way, s: Server, connectMs: Int, readMs: Int): Mpd =
        w.socket(s.host, s.port).let { (sock, addr) -> Mpd.open(sock, addr, s.pass, connectMs, readMs) }

    /** Il player passando dal telefono, via Bluetooth. */
    suspend fun phone(ctx: Context): Way { val t = Tunnel.open(ctx); return Way(null, "telefono", t) { t.close() } }

    private suspend fun over(w: Way, s: Server, ms: Int): Link {
        var m: Mpd? = null; var idle: Mpd? = null
        try {
            return withContext(Dispatchers.IO) {
                val a = mpd(w, s, ms, 6000); m = a
                val t = SystemClock.elapsedRealtime(); a.cmd("ping")
                val dt = (SystemClock.elapsedRealtime() - t).toInt()
                val b = mpd(w, s, ms, 0); idle = b
                Link(s, w, a, b, dt)
            }
        } catch (e: Throwable) {   // anche se annullato a meta'
            m?.close(); idle?.close(); w.release()
            val y = w.why
            throw if (y != null && e is IOException) Away(y) else e
        }
    }

    /** Si arriva al player passando dal telefono? Si prova davvero: puo' essere vicino ma bloccato o fuori casa. */
    suspend fun phoneWorks(ctx: Context, s: Server): Boolean = try { over(phone(ctx), s, 8000).close(); true } catch (e: IOException) { false } catch (e: MpdError) { false }

    /** Wi-Fi gia' acceso per niente (fuori casa senza telefono): non si riprova finche' non si riapre l'app. */
    @Volatile var tried = false

    suspend fun link(ctx: Context, mode: Mode, s: Server, step: (String) -> Unit = {}): Link = when (mode) {
        Mode.WIFI -> { step("Wi-Fi…"); over(wifi(ctx, "player"), s, 5000) }
        Mode.PHONE -> { step("telefono…"); over(phone(ctx), s, 8000) }
        Mode.AUTO -> {
            step("telefono…")
            try { over(phone(ctx), s, 8000) } catch (e: IOException) {
                Diag.log(ctx, "telefono: ${why(e, s)}")
                val n = cm(ctx).activeNetwork
                if (n != null && label(ctx, n) == "Wi-Fi") { step("Wi-Fi già acceso…"); over(Way(n, "Wi-Fi già acceso"), s, 5000) }
                // telefono proprio assente (fuori portata, spento): l'orologio da solo col suo Wi-Fi.
                // Torna al telefono appena ricompare (Player.session)
                else {
                    if (e is Away || tried) throw e
                    if (e is Absent) {
                        delay(3000)   // il Bluetooth puo' mancare un attimo: si richiede prima di accendere
                        if (!withContext(Dispatchers.IO) { phoneGone(ctx) }) throw e   // e' tornato: si riprova da lui
                    }
                    tried = true
                    step("accendo il Wi-Fi…"); over(wifi(ctx, if (e is Absent) "player, telefono non collegato" else "player, il telefono non risponde"), s, 5000).also { tried = false }
                }
            }
        }
    }

    /** Spiegazione breve di un errore di collegamento. */
    fun why(e: Throwable, s: Server?): String = when (e) {
        is MpdError -> if (e.code == 3) "password errata" else e.message ?: "comando rifiutato"
        is NoNet -> e.message ?: "nessuna rete"
        is UnknownHostException -> "nome non trovato: ${s?.host}"
        is SocketTimeoutException -> "${s?.host}: nessuna risposta"
        is ConnectException, is NoRouteToHostException -> "${s?.host}:${s?.port} non raggiungibile"
        else -> e.message?.take(80) ?: "errore di rete"
    }

    /**
     * Cerca i player nella rete di casa: prova la porta su tutti gli indirizzi
     * della sottorete del Wi-Fi (non serve che il player si annunci).
     */
    suspend fun scan(ctx: Context, port: Int, progress: (Int) -> Unit, found: (String) -> Unit) {
        val w = wifi(ctx, "ricerca player")
        try {
            val me = cm(ctx).getLinkProperties(w.net!!)?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
                ?: throw NoNet("indirizzo Wi-Fi non trovato")
            val base = me.hostAddress!!.substringBeforeLast('.')
            val gate = Semaphore(40)
            var n = 0
            coroutineScope {
                (1..254).map { i ->
                    async {
                        val h = "$base.$i"
                        val ok = gate.withPermit { withContext(Dispatchers.IO) {
                            try { mpd(w, Server("", host = h, port = port), 900, 1000).close(); true } catch (e: Exception) { false }
                        } }
                        n++; progress(n * 100 / 254)
                        if (ok) found(h)
                    }
                }.awaitAll()
            }
        } finally { w.release() }
    }

    /** Inizio dell'indirizzo della rete di casa ("192.168.188."), per non riscriverlo. */
    fun prefix(ctx: Context): String = try {
        val c = cm(ctx); val n = c.activeNetwork
        if (n == null || label(ctx, n) != "Wi-Fi") "192.168."
        else c.getLinkProperties(n)!!.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().first().hostAddress!!.substringBeforeLast('.') + "."
    } catch (e: Exception) { "192.168." }
}
