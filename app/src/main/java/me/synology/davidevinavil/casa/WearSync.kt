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
        val ctx = applicationContext
        // telecamere sull'orologio: il telefono legge le foto dal relay e le manda piccole
        when (e.path) {
            "/casa/cam/start" -> { val cam = String(e.data); Handler(Looper.getMainLooper()).post { CamStream.start(ctx, e.sourceNodeId, cam) }; return }
            "/casa/cam/keep" -> { CamStream.keep(); return }
            "/casa/cam/stop" -> { CamStream.stop(); return }
            "/casa/fg" -> { Push.watchFg(ctx, String(e.data) == "1"); return }
            "/casa/diag" -> { WatchDiag.text.value = String(e.data); WatchDiag.at.value = System.currentTimeMillis(); return }
        }
        if (e.path != "/casa/need") return
        // CookieManager dal thread principale
        Handler(Looper.getMainLooper()).post { WearSync.push(ctx, force = true) }
    }
}

/**
 * Telecamera per l'orologio: il telefono scarica dal relay l'ultima immagine
 * della telecamera (Frigate), la riduce a 300 pixel di larghezza e la manda
 * all'orologio come JPEG leggero, una dopo l'altra (il prossimo invio parte
 * quando il precedente e' arrivato: il Bluetooth detta il ritmo, al massimo
 * 12 al secondo). Si ferma se l'orologio non si fa sentire per 8 secondi.
 * Messaggio: 1 byte lunghezza del nome della telecamera, il nome, il JPEG.
 */
object CamStream {
    @Volatile private var cam: String? = null
    @Volatile private var node: String? = null
    @Volatile private var until = 0L
    @Volatile private var ck: String? = null
    private var th: Thread? = null

    fun start(ctx: Context, node: String, cam: String) {
        this.node = node; this.cam = cam; ck = Relay.cookie(); keep()
        if (th?.isAlive == true) return
        th = kotlin.concurrent.thread(name = "cam-wear") { loop(ctx.applicationContext) }
    }
    fun keep() { until = System.currentTimeMillis() + 8000 }
    fun stop() { until = 0 }

    private fun loop(ctx: Context) {
        val mc = Wearable.getMessageClient(ctx)
        while (System.currentTimeMillis() < until) {
            val c = cam ?: break; val n = node ?: break
            val t0 = System.currentTimeMillis()
            val jpg = try { frame(c) } catch (e: Exception) { null }
            if (jpg == null) { Thread.sleep(500); continue }
            val name = c.toByteArray()
            val msg = ByteArray(1 + name.size + jpg.size)
            msg[0] = name.size.toByte(); System.arraycopy(name, 0, msg, 1, name.size); System.arraycopy(jpg, 0, msg, 1 + name.size, jpg.size)
            try { com.google.android.gms.tasks.Tasks.await(mc.sendMessage(n, "/casa/cam/f", msg), 5, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { Thread.sleep(300) }
            val dt = System.currentTimeMillis() - t0
            if (dt < 83) Thread.sleep(83 - dt)
        }
    }

    private fun frame(cam: String): ByteArray? {
        val c = (java.net.URL(Relay.api() + "/frigate/api/" + java.net.URLEncoder.encode(cam, "UTF-8").replace("+", "%20") + "/latest.jpg?height=720").openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 4000; readTimeout = 6000; useCaches = false
            ck?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
        }
        val raw = if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else { c.errorStream?.use { it.readBytes() }; null }
        raw ?: return null
        val src = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        // larga come lo schermo dell'orologio (Pixel Watch 3 45 mm: 456 pixel)
        val w = 456; val h = (src.height * w / src.width.toFloat()).toInt().coerceAtLeast(1)
        val small = android.graphics.Bitmap.createScaledBitmap(src, w, h, true)
        val out = java.io.ByteArrayOutputStream()
        small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
        if (small !== src) small.recycle(); src.recycle()
        return out.toByteArray()
    }
}

/** Registro comandi dell'orologio, letto dal telefono (Altro → Avanzate → Registro orologio). */
object WatchDiag {
    val text = androidx.compose.runtime.mutableStateOf<String?>(null)
    val at = androidx.compose.runtime.mutableStateOf(0L)
    /** Chiede il registro (o lo cancella) a tutti gli orologi collegati: arriva su "/casa/diag". */
    fun ask(ctx: android.content.Context, clear: Boolean = false) {
        Wearable.getNodeClient(ctx).connectedNodes.addOnSuccessListener { nodes ->
            if (nodes.isEmpty()) text.value = "nessun orologio collegato"
            nodes.forEach { n -> Wearable.getMessageClient(ctx).sendMessage(n.id, if (clear) "/casa/diag/clear" else "/casa/diag/get", ByteArray(0)) }
        }.addOnFailureListener { text.value = "orologio non raggiungibile" }
    }
}
