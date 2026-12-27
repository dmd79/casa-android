package me.synology.davidevinavil.mpd

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** L'orologio apre il canale: Android sveglia l'app anche se e' chiusa. */
class TunnelDoor : WearableListenerService() {
    override fun onChannelOpened(c: ChannelClient.Channel) { if (c.path == "/mpd/tunnel") Tunnel.serve(applicationContext, c) }
}

/**
 * Porta l'orologio al player: l'app dell'orologio, via Bluetooth, chiede i
 * collegamenti e questa li apre sul Wi-Fi di casa. Il servizio, con una notifica
 * discreta, c'e' solo finche' l'orologio e' collegato: senza, Android ferma l'app
 * dopo pochi secondi a schermo spento.
 */
class Tunnel : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Orologio collegato", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_launcher_foreground).setContentTitle("Orologio collegato al player").setContentText("passa da questo telefono, via Bluetooth")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .setLocalOnly(true).setOngoing(true).build()
        try { if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(ID, n) }
        catch (e: Exception) { log(this, "servizio non partito: ${e.javaClass.simpleName}"); stopSelf() }
        if (open.get() == 0) stopSelf()
        return START_NOT_STICKY
    }

    companion object {
        private const val CH = "orologio"
        private const val ID = 8
        private val open = AtomicInteger(0)

        /** Android lascia lavorare l'app a schermo spento. */
        fun free(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

        fun serve(ctx: Context, c: ChannelClient.Channel) {
            open.incrementAndGet()
            try { val i = Intent(ctx, Tunnel::class.java); if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i) }
            catch (e: Exception) { log(ctx, "senza servizio (${e.javaClass.simpleName}): a schermo spento puo' fermarsi") }
            thread(isDaemon = true, name = "tunnel") {
                val cc = Wearable.getChannelClient(ctx)
                val t = System.currentTimeMillis()
                try {
                    log(ctx, "orologio collegato")
                    val i = Tasks.await(cc.getInputStream(c), 10, TimeUnit.SECONDS)
                    val o = Tasks.await(cc.getOutputStream(c), 10, TimeUnit.SECONDS)
                    Mux(i, o) { h, p -> dial(ctx, h, p) }.loop()
                } catch (e: Exception) { log(ctx, "canale: ${e.message ?: e.javaClass.simpleName}") }
                finally {
                    try { cc.close(c) } catch (e: Exception) { }
                    log(ctx, "orologio scollegato dopo ${(System.currentTimeMillis() - t) / 1000} s")
                    if (open.decrementAndGet() == 0) try { ctx.stopService(Intent(ctx, Tunnel::class.java)) } catch (e: Exception) { }
                }
            }
        }

        private fun dial(ctx: Context, h: String, p: Int): Socket {
            val away = Net.away(ctx)
            // sulla rete mobile un indirizzo di casa non rispondera' mai: si dice subito, senza aspettare
            if (away && try { Net.find(ctx, h).isSiteLocalAddress } catch (e: Exception) { true }) {
                log(ctx, "$h:$p: fuori casa, telefono senza Wi-Fi")
                throw java.io.IOException("telefono fuori casa")
            }
            val s = Net.home(ctx)?.socketFactory?.createSocket() ?: Socket()
            try { s.connect(InetSocketAddress(Net.find(ctx, h), p), 5000); return s }
            catch (e: Exception) {
                try { s.close() } catch (x: Exception) { }
                log(ctx, "$h:$p non raggiungibile (${e.javaClass.simpleName})")
                throw java.io.IOException("il telefono non raggiunge $h:$p")
            }
        }

        private val fmt = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ITALY)
        @Synchronized fun log(ctx: Context, s: String) {
            val p = ctx.getSharedPreferences("tunnel", Context.MODE_PRIVATE)
            p.edit().putString("l", (listOf(fmt.format(java.util.Date()) + "  " + s) + lines(ctx)).take(40).joinToString("\n")).apply()
        }
        fun lines(ctx: Context) = (ctx.getSharedPreferences("tunnel", Context.MODE_PRIVATE).getString("l", "") ?: "").split('\n').filter { it.isNotBlank() }
    }
}
