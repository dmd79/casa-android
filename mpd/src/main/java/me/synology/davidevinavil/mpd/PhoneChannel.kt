package me.synology.davidevinavil.mpd

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Canale Bluetooth aperto con l'app MPD del telefono. */
class Pipe(val inp: InputStream, val out: OutputStream, val close: () -> Unit)

/** Chiamata bloccante. Il telefono sveglia da solo la sua app (Tunnel.kt in mpdphone). */
fun phoneChannel(ctx: Context): Pipe {
    val node = Tasks.await(Wearable.getNodeClient(ctx).connectedNodes, 5, TimeUnit.SECONDS).firstOrNull { it.isNearby } ?: throw NoNet("telefono non collegato")
    val cc = Wearable.getChannelClient(ctx)
    val ch = Tasks.await(cc.openChannel(node.id, "/mpd/tunnel"), 10, TimeUnit.SECONDS)
    val end = { cc.close(ch); Unit }
    try { return Pipe(Tasks.await(cc.getInputStream(ch), 5, TimeUnit.SECONDS), Tasks.await(cc.getOutputStream(ch), 5, TimeUnit.SECONDS), end) }
    catch (e: Throwable) { end(); throw e }
}

/** Telefono collegato e vicino (chiamata bloccante). */
fun phoneNear(ctx: Context): Boolean = try {
    Tasks.await(Wearable.getNodeClient(ctx).connectedNodes, 5, TimeUnit.SECONDS).any { it.isNearby }
} catch (e: Exception) { false }
