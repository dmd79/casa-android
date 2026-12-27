package me.synology.davidevinavil.mpd

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Notifica come player (tendina e schermata di blocco) mentre la musica suona
 * con l'app chiusa: tiene aperto il collegamento a MPD, cosi' i tasti
 * rispondono subito. In pausa o ferma resta 5 minuti, poi si toglie da sola.
 * All'orologio non arriva la copia (l'app dell'orologio la rifiuta): il
 * telefono gli manda un avviso e l'orologio mostra la sua, che apre MPD li'.
 */
class Notify : Service() {
    companion object {
        @Volatile var on = false; private set
        private const val CH = "player"
        private const val ID = 7

        /** Da chiamare con l'app a schermo (Android lascia partire il servizio solo cosi'). */
        fun start(ctx: Context) {
            if (on || !Conf.notify) return
            try {
                val i = Intent(ctx, Notify::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) { }
        }
        fun stop(ctx: Context) { if (on) ctx.stopService(Intent(ctx, Notify::class.java)) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var ses: MediaSession
    private var idle: Job? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        on = true
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CH, "Player", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        ses = MediaSession(this, "mpd").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!Player.status.going) Player.toggle() }
                override fun onPause() { if (Player.status.going) Player.toggle() }
                override fun onSkipToNext() = Player.next()
                override fun onSkipToPrevious() = Player.prev()
                override fun onStop() = Player.stopPlay()
                override fun onSeekTo(pos: Long) = Player.seekTo(pos / 1000.0)
                override fun onCustomAction(a: String, extras: android.os.Bundle?) { if (a == "close") stopSelf() }
            })
            // non attiva: Wear OS apre da solo il player del telefono sopra l'app dell'orologio ogni volta
            // che una sessione attiva parte o cambia brano. Notifica e tasti qui funzionano lo stesso
            isActive = false
        }
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
        // si ridisegna a ogni cambio di stato, brano o copertina
        scope.launch {
            snapshotFlow { Triple(Player.status, Player.song, Player.song?.let { Art.big[Art.key(it.file)] ?: Art.small[Art.key(it.file)] }) }.collectLatest { (st, s, _) ->
                s?.let { Art.want(it, large = true) }
                update()
                watch(st.going, s)
                if (st.going) { idle?.cancel(); idle = null }
                else if (idle == null) idle = scope.launch { delay(5 * 60_000); stopSelf() }
                if (!Conf.notify) stopSelf()
            }
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "toggle" -> Player.toggle(); "next" -> Player.next(); "prev" -> Player.prev(); "stop" -> Player.stopPlay()
            "close" -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        on = false
        watch(false, null)
        scope.cancel()
        try { ses.release() } catch (e: Exception) { }
        stopForeground(STOP_FOREGROUND_REMOVE)
        Player.notifyGone()
        super.onDestroy()
    }

    private fun act(a: String, n: Int) = PendingIntent.getService(this, n, Intent(this, Notify::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(): Notification {
        val st = Player.status
        val s = Player.song
        val art = s?.let { Art.big[Art.key(it.file)] ?: Art.small[Art.key(it.file)] }
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, s?.title ?: "MPD")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, s?.sub ?: (Conf.server?.label ?: ""))
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (st.duration * 1000).toLong())
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
        ses.setMetadata(md.build())
        // "load" e' il cambio brano: per il sistema non si e' mai fermato
        ses.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO)
            .setState(when { st.playing -> PlaybackState.STATE_PLAYING; st.state == "pause" -> PlaybackState.STATE_PAUSED; st.state == "load" -> PlaybackState.STATE_PLAYING; else -> PlaybackState.STATE_STOPPED },
                (Player.now() * 1000).toLong(), if (st.playing) 1f else 0f)
            .addCustomAction(PlaybackState.CustomAction.Builder("close", "Chiudi", android.R.drawable.ic_menu_close_clear_cancel).build())
            .build())
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        fun a(icon: Int, t: String, x: String, n: Int) = Notification.Action.Builder(Icon.createWithResource(this, icon), t, act(x, n)).build()
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(s?.title ?: "MPD")
            .setContentText(s?.sub ?: (Player.info ?: Conf.server?.label ?: ""))
            .setSubText(listOfNotNull(Conf.server?.label, if (Deezer.active) "Deezer" else null).joinToString(" · "))
            .setLargeIcon(art)
            .setContentIntent(open)
            .setDeleteIntent(act("close", 9))
            .setOngoing(st.going)
            .setLocalOnly(true)   // l'orologio mostra la sua
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(a(R.drawable.n_stop, "Stop", "stop", 1))
            .addAction(a(R.drawable.n_prev, "Precedente", "prev", 2))
            .addAction(if (st.going) a(R.drawable.n_pause, "Pausa", "toggle", 3) else a(R.drawable.n_play, "Play", "toggle", 3))
            .addAction(a(R.drawable.n_next, "Successivo", "next", 4))
            .addAction(a(R.drawable.n_close, "Chiudi", "close", 5))
            .setStyle(Notification.MediaStyle().setMediaSession(ses.sessionToken).setShowActionsInCompactView(1, 2, 3))
        return b.build()
    }

    private fun update() { try { getSystemService(NotificationManager::class.java).notify(ID, build()) } catch (e: Exception) { } }

    // ── orologio ──────────────────────────────────────────

    private var told: String? = null

    /** Avviso all'orologio: suona (titolo, sotto) oppure niente. */
    private fun watch(playing: Boolean, s: Song?) {
        // tolto: con l'app dell'orologio chiusa non le si manda niente (si apre e mostra tutto subito)
        return
        val msg = if (playing && s != null) "1\n" + s.title + "\n" + s.sub + "\n" + (Conf.server?.label ?: "") else "0"
        if (msg == told) return
        told = msg
        val app = applicationContext
        Wearable.getNodeClient(app).connectedNodes.addOnSuccessListener { l ->
            l.forEach { n -> Wearable.getMessageClient(app).sendMessage(n.id, "/mpd/phone", msg.toByteArray()) }
        }
    }
}
