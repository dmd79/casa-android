package me.synology.davidevinavil.casa

import android.content.Context
import com.google.android.gms.wearable.Wearable
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Notifiche push (relay 2.7.0): il relay avvisa quando un accesso si apre o
 * si chiude, o dopo un comando a un dispositivo. Avvisi silenziosi: si
 * aggiornano subito i widget e si gira l'avviso all'orologio.
 */
class CasaPush : FirebaseMessagingService() {
    override fun onNewToken(t: String) { Push.reg(applicationContext, t) }

    override fun onMessageReceived(m: RemoteMessage) {
        val ctx = applicationContext
        val k = m.data["k"]
        // accesso: stato riletto per qualche minuto (si sta muovendo)
        GatePoll.kick(ctx, if (k == "gate") 2 else 0)
        W1.refreshAll(ctx)
        refreshWidgets2(ctx)
        Push.toWatch(ctx, m.data)
    }
}

object Push {
    private fun p(ctx: Context) = ctx.getSharedPreferences("push", Context.MODE_PRIVATE)

    /** Registrazione presso il relay: col token nuovo, o una volta alla settimana. */
    fun ensure(ctx0: Context) {
        val ctx = ctx0.applicationContext
        try {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { t ->
                val p = p(ctx)
                if (t != p.getString("tok", null) || System.currentTimeMillis() - p.getLong("t", 0) > 7 * 86_400_000L) reg(ctx, t)
            }
        } catch (e: Exception) { }
    }

    fun reg(ctx: Context, t: String) {
        val ck = Relay.cookie()
        if (ck.isNullOrBlank()) return
        thread {
            try {
                val c = URL(Relay.api() + "/_fcm/reg").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 5000; c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("Cookie", ck)
                c.outputStream.use { it.write(JSONObject().put("tok", t).toString().toByteArray()) }
                val ok = c.responseCode == 200 && JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optBoolean("ok")
                c.disconnect()
                if (ok) p(ctx).edit().putString("tok", t).putLong("t", System.currentTimeMillis()).apply()
            } catch (e: Exception) { }
        }
    }

    /** All'orologio abbinato: rilegge e aggiorna riquadri e complicazioni. */
    fun toWatch(ctx: Context, data: Map<String, String>) {
        try {
            val body = JSONObject(data as Map<*, *>).toString().toByteArray()
            Wearable.getNodeClient(ctx).connectedNodes.addOnSuccessListener { nodes ->
                nodes.forEach { n -> Wearable.getMessageClient(ctx).sendMessage(n.id, "/casa/ping", body) }
            }
        } catch (e: Exception) { }
    }
}
