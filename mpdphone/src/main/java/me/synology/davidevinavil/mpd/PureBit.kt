package me.synology.davidevinavil.mpd

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection

/** Il player ha detto di no: il testo va mostrato cosi' com'e'. */
class PbError(message: String) : Exception(message)

/** Che cosa suona adesso, secondo la pagina web di pure-bit (/api/ora). */
class Ora(val j: JSONObject) {
    val at = SystemClock.elapsedRealtime()
    val deezer = j.optString("chi") == "deezer"
    val state: String = j.optString("stato", "stop")
    val song: JSONObject? = j.optJSONObject("brano")
    val queue: String = j.optString("coda")
    val perfect: Boolean? = if (j.isNull("perfetto")) null else j.optBoolean("perfetto")
    val why: String = j.optString("perche")
    val audio: String = j.optString("audio")
    /** volume al 100%, escluso */
    val fixed = j.optBoolean("fisso")
    val library = j.optBoolean("libreria")
    val out: JSONObject? = j.optJSONObject("uscita")
}

/**
 * Il player pure-bit, se quello scelto lo e': stessi comandi della sua pagina web,
 * sulla porta 80. Con altri player "on" resta falso e l'app va come sempre.
 */
object PureBit {
    var on by mutableStateOf(false); private set
    var ora by mutableStateOf<Ora?>(null); private set
    /** cresce quando cambia la coda da mostrare */
    var ver by mutableStateOf(0); private set
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val kick = Channel<Unit>(Channel.CONFLATED)

    fun hide() { on = false; ora = null }
    fun wake() { kick.trySend(Unit) }

    /** Richiesta bloccante; con body e' un comando. */
    fun call(path: String, body: JSONObject? = null, wait: Int = 20_000, open: (String) -> HttpURLConnection = { Player.local(80, it) }): JSONObject {
        val c = open(path)
        try {
            c.connectTimeout = 5000; c.readTimeout = wait; c.useCaches = false
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            return answer(c)
        } finally { c.disconnect() }
    }

    fun answer(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        val t = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        val j = try { JSONObject(t) } catch (e: org.json.JSONException) { throw PbError("il player ha dato una risposta che non capisco ($code)") }
        if (code >= 400) throw PbError(j.optString("errore").ifBlank { "non riuscito ($code)" })
        return j
    }

    suspend fun get(path: String, wait: Int = 20_000) = withContext(Dispatchers.IO) { call(path, null, wait) }
    suspend fun post(path: String, vararg p: Pair<String, Any?>, wait: Int = 60_000) = withContext(Dispatchers.IO) { call(path, JSONObject().apply { p.forEach { put(it.first, it.second ?: JSONObject.NULL) } }, wait) }

    fun text(e: Exception) = if (Player.off && e !is PbError) OFF else when (e) {
        is PbError -> e.message.orEmpty().replaceFirstChar { it.uppercase() }
        is java.net.SocketTimeoutException -> "Il player ci mette troppo a rispondere"
        else -> "Il player non risponde"
    }

    /** Azione che finisce anche cambiando pagina; gli errori diventano un avviso. */
    fun act(done: String? = null, then: () -> Unit = {}, f: suspend () -> Unit) {
        bg.launch {
            try { f(); if (done != null) Player.say(done, true); then() }
            catch (e: PbError) { Player.say(text(e)) } catch (e: IOException) { Player.say(text(e)) } catch (e: org.json.JSONException) { Player.say("Risposta non valida") }
        }
    }

    /** Finche' il collegamento a MPD e' aperto. Se sulla porta 80 c'e' altro (moOde) non si insiste. */
    suspend fun run(visible: () -> Boolean) {
        var fails = 0
        try {
            while (true) {
                if (!visible() && on) { kick.receive(); continue }
                try {
                    val o = Ora(get("/api/ora", 6000).also { if (!it.has("perfetto") || !it.has("fisso")) return })
                    val old = ora
                    ora = o; on = true; fails = 0
                    if (old == null || old.queue != o.queue || (old.deezer && old.state == "stop") != (o.deezer && o.state == "stop")) ver++
                    if (old?.library == true && !o.library) Player.say("Libreria aggiornata", true)
                } catch (e: PbError) { if (!on) return; fails++
                } catch (e: IOException) { fails++ }
                if (fails > 3) hide()
                withTimeoutOrNull(if (on) 1200 else if (fails > 3) 30_000 else 2500) { kick.receive() }
            }
        } finally { hide() }
    }

    /** Da fermo: la coda di Deezer salvata, pronta a ripartire. */
    private val rest get() = ora?.takeIf { on && it.deezer && it.state == "stop" && it.song != null && Player.mpdStopped && !Deezer.active }
    val ready get() = rest != null
    val status: Status? get() = rest?.let { o ->
        val i = o.j.optInt("indice")
        Status(state = "stop", elapsed = o.j.optDouble("pos", 0.0), duration = o.j.optDouble("durata", 0.0), random = o.j.optBoolean("casuale"),
            repeat = o.j.optInt("ripeti") > 0, single = o.j.optInt("ripeti") == 2, pos = i, songId = "d$i", len = o.j.optInt("totale"))
    }

    /** Il brano da mostrare al posto di quello di MPD: Deezer pronto a ripartire, o quello che dice la radio. */
    val song: Song? get() {
        rest?.let { o -> val b = o.song!!; return Deezer.song(item(b, "track", b.optString("uri").substringAfterLast('/').toLongOrNull() ?: 0), o.j.optInt("indice")) }
        val m = Player.mpdSong ?: return null
        val b = ora?.takeIf { on && !it.deezer }?.song ?: return null
        if (!m.stream || b.optString("uri") != m.file) return null
        val s = Deezer.song(item(b, "radio", 0))
        return s.copy(file = s.file.substringBeforeLast('/') + "/radio", sub = b.str("s"), id = m.id, pos = m.pos, secs = 0)
    }

    private fun item(b: JSONObject, type: String, id: Long) = DzItem(type, id, b.str("t"), b.str("a"), b.str("al"), b.str("c").ifBlank { null }, b.optInt("d"))
}

/** Testo, o vuoto se manca o e' null. */
fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)
fun org.json.JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
fun org.json.JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
