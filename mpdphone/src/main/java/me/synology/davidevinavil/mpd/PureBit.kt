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
    /** avviso sul DAC, solo quando qualcosa non va */
    val warn: String = j.str("dac_avviso")
    /** cambia quando qualcuno, da qui o da un'altra app, tocca le impostazioni (dalla 0.4.20) */
    val marks: String = j.optJSONObject("segni")?.let { it.str("impostazioni") + it.str("radio") }.orEmpty()
    /** ultimo brano ("musica") o ultima radio da riprendere (dalla 0.4.25) */
    fun again(what: String): String? = j.optJSONObject("riprendibile")?.optJSONObject(what)?.str("t")?.ifBlank { null }
    /** cambia quando cambia la libreria */
    val shelf: String = j.optJSONObject("segni")?.str("libreria").orEmpty()
    /** cambia quando il player prepara o toglie delle copertine (dalla 0.4.34) */
    val art: String = j.optJSONObject("segni")?.str("copertine").orEmpty()
    /** stato del DAC in parole (dalla 0.4.21) */
    val dacNow: JSONObject? = j.optJSONObject("dac_adesso")
    val dac: String = j.optString("dac_stato")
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

    /** Copertine gia' pronte: si riparte da capo a ogni collegamento. */
    @Volatile var covers = Ready { Player.local(80, it) }; private set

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

    /** Tante miniature in una richiesta sola (dalla 0.4.32): "u:brano" o "d:cartella". null = non c'e', vuota = non ancora pronta. */
    fun many(v: List<String>): List<ByteArray?> {
        val c = Player.local(80, "/api/miniature")
        try {
            c.connectTimeout = 5000; c.readTimeout = 20_000; c.useCaches = false
            c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("v", org.json.JSONArray(v)).toString().toByteArray()) }
            if (c.responseCode != 200) { c.errorStream?.use { it.readBytes() }; throw PbError("miniature non disponibili (${c.responseCode})") }
            return java.io.DataInputStream(c.inputStream.buffered(32768)).use { i ->
                v.map { val n = i.readInt(); if (n == 0) null else if (n < 0) ByteArray(0) else ByteArray(n).also { b -> i.readFully(b) } }
            }
        } finally { c.disconnect() }
    }

    fun answer(c: HttpURLConnection): JSONObject {
        val code = c.responseCode
        val t = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        val j = try { JSONObject(t) } catch (e: org.json.JSONException) { throw PbError("il player ha dato una risposta che non capisco ($code)") }
        if (code >= 400) throw PbError(j.optString("errore").ifBlank { "non riuscito ($code)" })
        return j
    }

    /** Un file di testo, com'e'. */
    fun file(path: String): ByteArray {
        val c = Player.local(80, path)
        try { c.connectTimeout = 5000; c.readTimeout = 20_000; if (c.responseCode != 200) throw IOException("${c.responseCode}"); return c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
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
        covers = Ready { Player.local(80, it) }
        try {
            while (true) {
                if (!visible() && on) { kick.receive(); continue }
                try {
                    val o = Ora(get("/api/ora", 6000).also { if (!it.has("perfetto") || !it.has("fisso")) return })
                    val old = ora
                    ora = o; on = true; fails = 0
                    if (old == null || old.shelf != o.shelf) Art.all() else if (old.art != o.art) Art.again()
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

/**
 * Copertine gia' pronte e rimpicciolite, se il player e' pure-bit (se no "off" e si
 * chiedono a MPD come sempre). Null = non ce l'ha: si prova con MPD.
 */
class Ready(private val open: (String) -> java.net.HttpURLConnection) {
    /** null = ancora da provare */
    @Volatile private var on: Boolean? = null

    /** Bloccante. small = 320 px, se no 1200. */
    fun get(file: String, small: Boolean): ByteArray? {
        if (on == false) return null
        return try {
            val c = open("/api/copertina?u=" + java.net.URLEncoder.encode(file, "UTF-8") + if (small) "&p=1" else "")
            try {
                c.connectTimeout = 4000; c.readTimeout = if (on == true) 20000 else 6000; c.useCaches = false
                val ok = c.responseCode == 200
                on = c.getHeaderField("Server").orEmpty().startsWith("pure-bit")
                if (ok && on == true && c.contentType.orEmpty().startsWith("image/")) c.inputStream.use { it.readBytes() } else { c.errorStream?.use { it.readBytes() }; null }
            } finally { c.disconnect() }  // sempre: ogni richiesta ha un collegamento suo, e aperti riempiono il player
        } catch (e: IOException) { if (on == null) on = false; null }
    }
}
