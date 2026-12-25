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
    suspend fun get(ctx: Context, ms: Long = 6000): WifiLease? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        var cbRef: ConnectivityManager.NetworkCallback? = null
        val r = withTimeoutOrNull(ms) {
            suspendCancellableCoroutine<WifiLease?> { k ->
                val once = AtomicBoolean(false)
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val me = this
                        if (once.compareAndSet(false, true)) k.resume(WifiLease(network) { try { cm.unregisterNetworkCallback(me) } catch (_: Exception) { } })
                    }
                    override fun onUnavailable() { if (once.compareAndSet(false, true)) k.resume(null) }
                }
                cbRef = cb
                val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                try { cm.requestNetwork(req, cb) } catch (e: Exception) { if (once.compareAndSet(false, true)) k.resume(null) }
            }
        }
        if (r == null) cbRef?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
        return r
    }
}
