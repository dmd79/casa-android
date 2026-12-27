package me.synology.davidevinavil.mpd

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/**
 * Avviso dall'app MPD del telefono: la musica suona (o si e' fermata).
 * La notifica del telefono non viene copiata qui (notificationBridgeMode =
 * NO_BRIDGING nel manifest): al suo posto questa, che apre l'app dell'orologio.
 * Se l'app dell'orologio ha gia' la sua notifica fissa, questa non serve.
 * Risponde anche alle richieste del registro (/mpd/diag/get, /mpd/diag/clear).
 */
class PhoneNote : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        if (e.path == "/mpd/diag/get" || e.path == "/mpd/diag/clear") {
            if (e.path == "/mpd/diag/clear") Diag.clear(this)
            val txt = Diag.text(this).toByteArray()
            try { com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getMessageClient(this).sendMessage(e.sourceNodeId, "/mpd/diag", txt), 5, java.util.concurrent.TimeUnit.SECONDS) } catch (x: Exception) { }
            return
        }
        if (e.path != "/mpd/phone") return
        // avviso tolto (ad app chiusa niente): si toglie solo quello eventualmente rimasto
        getSystemService(NotificationManager::class.java).cancel(ID); return
        val nm = getSystemService(NotificationManager::class.java)
        val p = String(e.data).split('\n')
        if (p.firstOrNull() != "1" || Live.on) { nm.cancel(ID); return }
        nm.createNotificationChannel(NotificationChannel(CH, "Musica dal telefono", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(p.getOrNull(1) ?: "MPD")
            .setContentText(listOfNotNull(p.getOrNull(2)?.ifBlank { null }, p.getOrNull(3)?.ifBlank { null }).joinToString(" · "))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        try { nm.notify(ID, n) } catch (x: SecurityException) { }
    }

    companion object { private const val CH = "phone"; private const val ID = 77 }
}
