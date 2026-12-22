package me.synology.davidevinavil.casa

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService

/**
 * Accesso dell'orologio: la sessione del relay (cookie della WebView) passa
 * all'app Casa del Pixel Watch con il Data Layer di Google (collegamento
 * cifrato tra telefono e orologio abbinati, solo app con la stessa firma).
 * Si manda aprendo e chiudendo l'app e quando l'orologio la chiede.
 */
object WearSync {
    const val PATH = "/casa/auth"

    fun push(ctx: Context, force: Boolean = false) {
        val ck = Relay.cookie().orEmpty()
        if (ck.isBlank()) return
        try {
            val r = PutDataMapRequest.create(PATH).apply {
                dataMap.putString("ck", ck)
                dataMap.putString("who", Relay.account ?: "")
                // sensore scelto per la temperatura di ogni condizionatore {"<id>":"<chiave>"}
                val acs = try { org.json.JSONObject(((ctx.applicationContext as CasaApp).acSrc.choice.value) as Map<*, *>).toString() } catch (e: Exception) { "{}" }
                dataMap.putString("acs", acs)
                // indirizzi del relay (in casa e pubblico): l'orologio usa gli stessi
                dataMap.putString("loc", Relay.LOCAL)
                dataMap.putString("pub", Relay.BASE)
                // forzato: valore nuovo, cosi' l'orologio lo riceve anche se uguale
                if (force) dataMap.putLong("t", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(ctx.applicationContext).putDataItem(r).addOnFailureListener { }
        } catch (e: Exception) { }
    }
}

/** L'orologio chiede l'accesso ("/casa/need"): si rimanda la sessione. */
class PhoneWear : WearableListenerService() {
    override fun onMessageReceived(e: MessageEvent) {
        if (e.path != "/casa/need") return
        val ctx = applicationContext
        // CookieManager dal thread principale
        Handler(Looper.getMainLooper()).post { WearSync.push(ctx, force = true) }
    }
}
