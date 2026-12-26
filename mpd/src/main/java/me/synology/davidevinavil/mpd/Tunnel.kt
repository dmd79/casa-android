package me.synology.davidevinavil.mpd

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Il player passando dall'app MPD del telefono, via Bluetooth. La rete che Wear OS
 * prende dal telefono arriva a internet ma non agli indirizzi di casa: qui invece
 * e' la nostra app sul telefono a collegarsi al player. Per il resto dell'app il
 * player sta su questo orologio, a una porta locale.
 */
class Tunnel private constructor(private val mux: Mux, private val end: () -> Unit) {
    private val ports = HashMap<String, ServerSocket>()
    private val shut = AtomicBoolean(false)
    val error get() = mux.error

    /** Porta locale che porta a host:port. */
    @Synchronized fun port(host: String, port: Int): Int {
        if (shut.get()) throw IOException("telefono scollegato")
        return ports.getOrPut("$host:$port") {
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).also { l ->
                thread(isDaemon = true, name = "tunnel-$port") { try { while (true) mux.open(host, port, l.accept()) } catch (e: Exception) { } }
            }
        }.localPort
    }

    fun close() {
        if (!shut.compareAndSet(false, true)) return
        synchronized(this) { ports.values.forEach { try { it.close() } catch (e: Exception) { } } }
        thread(isDaemon = true) { mux.close(); try { end() } catch (e: Exception) { } }
    }

    companion object {
        suspend fun open(ctx: Context): Tunnel {
            val t = withContext(Dispatchers.IO) {
                val p = try { phoneChannel(ctx) } catch (e: IOException) { throw e } catch (e: Exception) { throw NoNet("il telefono non risponde") }
                val m = Mux(p.inp, p.out)
                val t = Tunnel(m, p.close)
                thread(isDaemon = true, name = "tunnel") { m.loop(); t.close() }
                if (!m.greet(8000)) { t.close(); throw NoNet("sul telefono apri o aggiorna l'app MPD") }
                t
            }
            try { currentCoroutineContext().ensureActive() } catch (e: Throwable) { t.close(); throw e }
            return t
        }
    }
}
