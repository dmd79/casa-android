package me.synology.davidevinavil.mpd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Errore detto dal ponte: il testo va mostrato cosi' com'e'. */
class DzError(message: String) : Exception(message)

/** Voce di Deezer: brano, album, playlist o artista. */
data class DzItem(
    val type: String, val id: Long, val title: String, val artist: String = "", val album: String = "",
    val cover: String? = null, val secs: Int = 0, val tracks: Int? = null, val available: Boolean = true,
    /** playlist creata da chi usa l'app: si puo' cambiare (deezer-ponte 1.4) */
    val mine: Boolean = false,
)

/** Coda da riprendere quando Deezer e' fermo (deezer-ponte 1.5: resta anche dopo un riavvio). */
data class DzResume(val index: Int, val title: String)

data class DzState(
    val state: String, val version: Long? = null, val elapsed: Double = 0.0, val duration: Double = 0.0,
    val index: Int = 0, val length: Int = 0, val shuffle: Boolean = false, val repeat: String = "none", val flow: Boolean = false,
    val reason: String? = null, val track: DzItem? = null, val codec: String? = null, val bitrate: Int = 0, val rate: Int = 0, val bits: Int = 0,
    val resume: DzResume? = null,
) {
    /** Deezer e' il player attivo; se no lo e' MPD. */
    val active get() = state == "playing" || state == "paused" || state == "loading"
}

/**
 * Indirizzo del player in numeri, IPv4 se c'e' (il ponte ascolta solo li'). Si
 * trova una volta per collegamento: cercare il nome a ogni richiesta puo'
 * fallire anche mentre MPD, che resta collegato, funziona. Chiamata bloccante.
 */
fun numeric(host: String, all: (String) -> Array<java.net.InetAddress>): java.net.InetAddress =
    all(host).let { l -> l.firstOrNull { it is java.net.Inet4Address } ?: l.first() }

/**
 * deezer-ponte: servizio HTTP/JSON sul Raspberry con moOde (API.md), stesso
 * indirizzo del player MPD. Qui solo le richieste, senza Android: si prova anche
 * sul PC. Le richieste si interrompono davvero quando la coroutine e' annullata.
 */
class DzApi(host: String, port: Int, private val open: (URL) -> HttpURLConnection) {
    private val base = "http://${if (host.contains(':') && !host.startsWith("[")) "[$host]" else host}:$port/api"

    companion object {
        private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
        private fun JSONObject.num(k: String) = if (isNull(k)) 0.0 else optDouble(k, 0.0).let { if (it.isNaN()) 0.0 else it }

        fun item(j: JSONObject, type: String = "track") = DzItem(
            j.str("type").ifEmpty { type }, j.optLong("id"), j.str("title"), j.str("artist"), j.str("album"),
            j.str("cover").ifEmpty { null }, j.num("duration").toInt(), if (j.isNull("tracks")) null else j.optInt("tracks"), j.optBoolean("available", true), j.optBoolean("mine"))

        fun items(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { item(it) }

        fun state(j: JSONObject): DzState {
            val t = j.optJSONObject("track")
            return DzState(j.str("state").ifEmpty { "offline" }, if (j.isNull("version")) null else j.optLong("version"), j.num("elapsed"), j.num("duration"),
                j.optInt("index"), j.optInt("length"), j.optBoolean("shuffle"), j.str("repeat").ifEmpty { "none" }, j.optBoolean("flow"), j.str("reason").ifEmpty { null },
                t?.let { item(it) }, t?.str("codec")?.ifEmpty { null }, t?.num("bitrate")?.toInt() ?: 0, t?.num("sample_rate")?.toInt() ?: 0, t?.num("bits")?.toInt() ?: 0,
                j.optJSONObject("resume")?.let { DzResume(it.optInt("index"), it.str("title")) })
        }
    }

    private fun read(c: HttpURLConnection, body: JSONObject?): JSONObject {
        if (body != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val txt = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        val j = try { JSONObject(txt) } catch (e: Exception) { if (code >= 400) throw DzError("Deezer: errore $code") else throw IOException("risposta non valida") }
        if (code >= 400 || !j.optBoolean("ok", true)) throw DzError(j.str("error").ifEmpty { "Deezer: errore $code" })
        return j
    }

    suspend fun call(path: String, body: JSONObject? = null, readMs: Int = 20_000): JSONObject = suspendCancellableCoroutine { k ->
        val c = try { open(URL(base + path)) } catch (e: Exception) { k.resumeWithException(e); return@suspendCancellableCoroutine }
        c.connectTimeout = 4000; c.readTimeout = readMs; c.useCaches = false
        // niente collegamenti tenuti da parte: dopo una pausa del telefono possono essere morti e far scadere il tempo
        c.setRequestProperty("Connection", "close")
        // chiudere il collegamento e' lavoro di rete: mai sul filo dello schermo
        k.invokeOnCancellation { io.launch { try { c.disconnect() } catch (e: Exception) { } } }
        io.launch { try { k.resume(read(c, body)) } catch (e: Throwable) { if (k.isActive) k.resumeWithException(e) } }
    }

    /** Senza versione risponde subito; con la versione aspetta un cambiamento, al massimo "wait" secondi. */
    suspend fun status(version: Long?, wait: Int): DzState =
        state(if (version == null) call("/status", readMs = 6000) else call("/status?version=$version&wait=$wait", readMs = (wait + 10) * 1000))

    suspend fun items(path: String): List<DzItem> = items(call(path).optJSONArray("items"))
    suspend fun search(q: String, type: String, limit: Int = 50) = items("/search?q=${URLEncoder.encode(q, "UTF-8")}&type=$type&limit=$limit")
    suspend fun queue(): Pair<DzState, List<DzItem>> = call("/queue").let { state(it) to items(it.optJSONArray("queue")) }
    suspend fun post(path: String, body: JSONObject): DzState = state(call(path, body))
}
