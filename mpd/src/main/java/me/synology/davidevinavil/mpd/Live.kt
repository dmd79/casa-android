package me.synology.davidevinavil.mpd

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status as OngoingStatus

/**
 * "In funzione": mentre la musica suona resta una notifica fissa con i comandi
 * e l'icona sul quadrante, anche con l'app chiusa. Tiene aperto il collegamento;
 * quando finisce lo decide Player.live(). Si disattiva nelle impostazioni.
 */
class Live : Service() {
    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Player.init(this)
        try {
            ServiceCompat.startForeground(this, ID, build(this, Conf.live == Show.FACE), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
            on = true
            face(this)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        when (i?.action) { "prev" -> Player.prev(); "toggle" -> Player.toggle(); "next" -> Player.next() }
        // la musica puo' essersi fermata mentre il servizio partiva
        Player.live()
        return START_NOT_STICKY
    }

    override fun onDestroy() { on = false; getSystemService(NotificationManager::class.java).cancel(FACE); Player.liveGone(); super.onDestroy() }

    companion object {
        private const val ID = 1
        private const val FACE = 2
        private const val CH = "play"
        var on = false; private set

        fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, Live::class.java)) } catch (e: Exception) { } }
        fun stop(ctx: Context) { if (on) ctx.stopService(Intent(ctx, Live::class.java)) }
        fun update(ctx: Context) {
            if (!on || !allowed(ctx)) return
            ctx.getSystemService(NotificationManager::class.java).notify(ID, build(ctx, Conf.live == Show.FACE))
            face(ctx)
        }

        /**
         * Nota sul quadrante: una seconda notifica, perche' quella che ha la nota
         * Wear OS la toglie dall'elenco (provato con Wear OS 5).
         */
        private fun face(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Conf.live == Show.BOTH && allowed(ctx)) nm.notify(FACE, build(ctx, true)) else nm.cancel(FACE)
        }

        private fun act(ctx: Context, a: String, code: Int) =
            PendingIntent.getForegroundService(ctx, code, Intent(ctx, Live::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun build(ctx: Context, face: Boolean): android.app.Notification {
            // importanza normale ma senza suono ne' vibrazione: quelle "silenziose" o di tipo
            // lettore musicale Wear OS puo' non mostrarle nell'elenco delle notifiche
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CH, "In funzione", NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(false); setSound(null, null); enableVibration(false) })
            val playing = Player.status.playing
            val title = Player.song?.title ?: "MPD"
            val open = PendingIntent.getActivity(ctx, 10, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val b = NotificationCompat.Builder(ctx, CH)
                .setSmallIcon(R.drawable.ic_note).setContentTitle(title)
                .setContentText(if (Player.info != null) "ricollego…" else Player.song?.sub?.ifBlank { null } ?: Conf.server?.label)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setLocalOnly(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) "Pausa" else "Riproduci", act(ctx, "toggle", 11))
                .addAction(R.drawable.ic_next, "Successivo", act(ctx, "next", 12))
                .addAction(R.drawable.ic_prev, "Precedente", act(ctx, "prev", 13))
            // icona sul quadrante e voce "in corso" tra le app
            if (face) OngoingActivity.Builder(ctx, if (Conf.live == Show.BOTH) FACE else ID, b).setStaticIcon(R.drawable.ic_note).setTouchIntent(open)
                .setStatus(OngoingStatus.Builder().addTemplate(title.replace("#", "")).build()).build().apply(ctx)
            return b.build()
        }
    }
}
