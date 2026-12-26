package me.synology.davidevinavil.casa.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Wi-Fi dell'orologio chiesto apposta (come fa l'app MPD): col telefono
 * collegato Wear OS manda tutto dal Bluetooth, lento per l'APK e per il
 * video. Solo per aggiornamenti e telecamera dal vivo; comandi e stati
 * restano sulla rete normale (il Wi-Fi impiega qualche secondo ad accendersi).
 */
class WifiLease(val net: Network, private val free: () -> Unit) {
    private val done = AtomicBoolean(false)
    fun release() { if (done.compareAndSet(false, true)) free() }

    /** Indirizzo del relay su questo Wi-Fi: quello di casa se risponde, se no quello pubblico. */
    @Volatile var base: String? = null

    fun open(ctx: Context, path: String, connectMs: Int = 4000, readMs: Int = 15000): HttpURLConnection {
        val b = base ?: run {
            // in casa: indirizzo locale (niente giro dal router); fuori: pubblico
            val ok = try {
                (net.openConnection(URL(Api.LOCAL + "/_version")) as HttpURLConnection).run {
                    connectTimeout = 1500; readTimeout = 1500
                    val r = responseCode; disconnect(); r in 200..499
                }
            } catch (e: Exception) { false }
            (if (ok) Api.LOCAL else BuildConfig.BASE_URL).also { base = it }
        }
        return (net.openConnection(URL(b + path)) as HttpURLConnection).apply {
            connectTimeout = connectMs; readTimeout = readMs
            useCaches = false
            setRequestProperty("Cache-Control", "no-store")
            Api.cookie(ctx).let { if (it.isNotBlank()) setRequestProperty("Cookie", it) }
        }
    }
}

object Wifi {
    /** Chiede il Wi-Fi; null se non arriva entro [ms] (orologio senza rete nota, fuori casa...). */
    suspend fun get(ctx: Context, why: String, ms: Long = 6000): WifiLease? = net(ctx, NetworkCapabilities.TRANSPORT_WIFI, ms, why)

    /** Nome della rete che le app usano adesso ("Wi-Fi", "telefono", ...). */
    fun now(ctx: Context): String = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            c == null -> "nessuna rete"
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "telefono"
            c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "rete mobile"
            else -> "rete"
        }
    } catch (e: Exception) { "?" }

    /** Una rete precisa (Wi-Fi o Bluetooth del telefono); null se non arriva entro [ms]. */
    suspend fun net(ctx: Context, transport: Int, ms: Long, why: String): WifiLease? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        val name = if (transport == NetworkCapabilities.TRANSPORT_WIFI) "Wi-Fi" else "telefono"
        val t0 = android.os.SystemClock.elapsedRealtime()
        Diag.log(ctx, "$name chiesto ($why)")
        var cbRef: ConnectivityManager.NetworkCallback? = null
        val drop = { cbRef?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }; Unit }
        val r = try {
            withTimeoutOrNull(ms) {
                suspendCancellableCoroutine<WifiLease?> { k ->
                    val once = AtomicBoolean(false)
                    val cb = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            val me = this
                            if (once.compareAndSet(false, true)) {
                                val t1 = android.os.SystemClock.elapsedRealtime()
                                Diag.log(ctx, "$name pronto in ${t1 - t0} ms ($why)")
                                val lease = WifiLease(network) {
                                    try { cm.unregisterNetworkCallback(me) } catch (_: Exception) { }
                                    Diag.log(ctx, "$name lasciato dopo ${(android.os.SystemClock.elapsedRealtime() - t1) / 1000} s ($why)")
                                }
                                // arrivato proprio mentre chi l'ha chiesto ha rinunciato: si restituisce subito
                                k.resume(lease) { lease.release() }
                            }
                        }
                        override fun onUnavailable() { if (once.compareAndSet(false, true)) k.resume(null) }
                    }
                    cbRef = cb
                    val req = NetworkRequest.Builder().addTransportType(transport)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                    try { cm.requestNetwork(req, cb) } catch (e: Exception) { if (once.compareAndSet(false, true)) k.resume(null) }
                    // uscito dalla schermata mentre il Wi-Fi si accendeva: la richiesta va tolta
                    k.invokeOnCancellation { if (once.compareAndSet(false, true)) drop() }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            drop(); Diag.log(ctx, "$name non piu' necessario ($why)"); throw e
        }
        if (r == null) { drop(); Diag.log(ctx, "$name non arrivato ($why)") }
        return r
    }
}

/**
 * Orologio senza telefono e senza rete: Wear OS accende il Wi-Fi solo se un'app
 * lo chiede. Lo chiede qui per stati e comandi e lo tiene finche' serve: lasciato
 * dopo un minuto senza richieste (o appena c'e' di nuovo un'altra rete).
 */
object Alone {
    private var lease: WifiLease? = null
    @Volatile private var used = 0L
    private var timer: Thread? = null

    private fun none(ctx: Context) = try { ctx.getSystemService(ConnectivityManager::class.java).activeNetwork == null } catch (e: Exception) { false }

    /** Wi-Fi da usare se non c'e' nessuna rete; null se c'e' gia' una rete (o il Wi-Fi non arriva). */
    @Synchronized fun get(ctx: Context): WifiLease? {
        lease?.let { used = System.currentTimeMillis(); return it }
        if (!none(ctx)) return null
        val l = kotlinx.coroutines.runBlocking { Wifi.get(ctx, "senza telefono", 10000) } ?: return null
        lease = l; used = System.currentTimeMillis()
        if (timer?.isAlive != true) timer = kotlin.concurrent.thread(isDaemon = true, name = "wifi-alone") {
            while (true) {
                Thread.sleep(15_000)
                synchronized(this) {
                    val old = System.currentTimeMillis() - used > 60_000
                    // telefono tornato: la rete normale c'e' di nuovo (diversa dal nostro Wi-Fi)
                    val other = try { val n = ctx.getSystemService(ConnectivityManager::class.java).activeNetwork; n != null && n != lease?.net } catch (e: Exception) { false }
                    if (old || other) { lease?.release(); lease = null; timer = null; return@thread }
                }
            }
        }
        return l
    }

    /** Il collegamento sul Wi-Fi non va: si lascia, alla prossima si richiede. */
    @Synchronized fun drop(l: WifiLease) { if (lease === l) { l.release(); lease = null } }
}

/**
 * Nome del relay che non si risolve (rete appena cambiata): si usa l'ultimo
 * indirizzo IP visto, con il certificato verificato sempre sul nome vero
 * (SNI e controllo del nome come per una richiesta normale).
 */
object LastIp {
    private fun key(h: String) = "ip_$h"
    @Volatile private var savedAt = 0L

    /** Dopo una richiesta riuscita: si ricorda l'IP (al massimo ogni 10 minuti). */
    fun remember(ctx: Context, url: String) {
        val now = System.currentTimeMillis()
        if (now - savedAt < 600_000) return
        try {
            val h = URL(url).host
            val ip = java.net.InetAddress.getByName(h).hostAddress ?: return
            Api.prefs(ctx).edit().putString(key(h), ip).apply()
            savedAt = now
        } catch (e: Exception) { }
    }

    /** Collegamento allo stesso indirizzo passando dall'IP ricordato; null se non c'e'. */
    fun open(ctx: Context, url: String): HttpURLConnection? {
        val u = URL(url)
        val ip = Api.prefs(ctx).getString(key(u.host), null) ?: return null
        val c = URL(u.protocol, ip, u.port, u.file).openConnection() as HttpURLConnection
        val host = u.host
        if (c is javax.net.ssl.HttpsURLConnection) {
            val d = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
            c.sslSocketFactory = Sni(d, host)
            val v = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, ses -> v.verify(host, ses) }
        }
        c.setRequestProperty("Host", if (u.port > 0) "$host:${u.port}" else host)
        Diag.log(ctx, "nome del relay non trovato: provo con l'IP ricordato")
        return c
    }

    private class Sni(private val d: javax.net.ssl.SSLSocketFactory, private val host: String) : javax.net.ssl.SSLSocketFactory() {
        private fun fix(s: java.net.Socket): java.net.Socket {
            (s as? javax.net.ssl.SSLSocket)?.let { t ->
                val p = t.sslParameters
                p.serverNames = listOf(javax.net.ssl.SNIHostName(host))
                t.sslParameters = p
            }
            return s
        }
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        override fun createSocket(s: java.net.Socket?, h: String?, port: Int, autoClose: Boolean) = fix(d.createSocket(s, host, port, autoClose))
        override fun createSocket(h: String?, port: Int) = fix(d.createSocket(h, port))
        override fun createSocket(h: String?, port: Int, la: java.net.InetAddress?, lp: Int) = fix(d.createSocket(h, port, la, lp))
        override fun createSocket(a: java.net.InetAddress?, port: Int) = fix(d.createSocket(a, port))
        override fun createSocket(a: java.net.InetAddress?, port: Int, la: java.net.InetAddress?, lp: Int) = fix(d.createSocket(a, port, la, lp))
    }
}
