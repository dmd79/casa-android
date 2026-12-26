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

class NoNet(message: String) : IOException(message)

/** Una rete da usare; se e' stata chiesta al sistema va restituita con release(). */
class Way(val net: Network, val label: String, private val free: () -> Unit = {}) {
    private val done = AtomicBoolean(false)
    fun release() { if (done.compareAndSet(false, true)) free() }
}

/** Collegamento pronto: uno per i comandi e uno che aspetta le novita' (idle). */
class Link(val server: Server, val way: Way, val m: Mpd, val idle: Mpd, val ms: Int) {
    fun close() { m.close(); idle.close(); way.release() }
    fun openExtra() = Net.mpd(way, server, 4000, 15000)
}

/**
 * Quale strada usare per arrivare al player:
 *  - Automatica: il telefono via Bluetooth, o la rete che c'e' gia'. Non accende
 *    mai il Wi-Fi;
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
    private suspend fun phone(ctx: Context) = request(ctx, NetworkCapabilities.TRANSPORT_BLUETOOTH, 8000, "telefono", "telefono non collegato", "player")

    fun mpd(w: Way, s: Server, connectMs: Int, readMs: Int): Mpd =
        Mpd.open(w.net.socketFactory.createSocket(), InetSocketAddress(w.net.getByName(s.host), s.port), s.pass, connectMs, readMs)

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
        } catch (e: Throwable) { m?.close(); idle?.close(); w.release(); throw e }   // anche se annullato a meta'
    }

    suspend fun link(ctx: Context, mode: Mode, s: Server, step: (String) -> Unit = {}): Link = when (mode) {
        Mode.WIFI -> { step("Wi-Fi…"); over(wifi(ctx, "player"), s, 5000) }
        Mode.PHONE -> { step("telefono…"); over(phone(ctx), s, 6000) }
        Mode.AUTO -> {
            // telefono via Bluetooth; il Wi-Fi qui non si accende mai: chiesto anche una volta sola
            // resterebbe acceso finche' dura il collegamento, notifica fissa compresa
            val all = cm(ctx)
            fun has(n: Network?, t: Int) = n != null && all.getNetworkCapabilities(n)?.hasTransport(t) == true
            @Suppress("DEPRECATION") val bt = all.allNetworks.firstOrNull { has(it, NetworkCapabilities.TRANSPORT_BLUETOOTH) }
            val now = all.activeNetwork
            step("collegamento…")
            if (bt != null) try { over(Way(bt, "telefono"), s, 6000) }
                // la rete gia' accesa dal sistema (in carica) si puo' usare, senza chiederla
                catch (e: IOException) { if (now == null || now == bt) throw e; over(Way(now, label(ctx, now)), s, 5000) }
            else if (now != null) over(Way(now, label(ctx, now)), s, 5000)
            else over(phone(ctx), s, 6000)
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
            val me = cm(ctx).getLinkProperties(w.net)?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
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
