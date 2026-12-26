package me.synology.davidevinavil.mpd

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Testi dei brani. Con Deezer si chiede al ponte (deezer-ponte 1.3); per MPD, e
 * per i brani che Deezer non ha, a lrclib.net: archivio pubblico, senza accesso,
 * a cui si mandano solo titolo, artista, album e durata.
 * File uguale nell'app del telefono e dell'orologio.
 */
object Lyrics {
    /** Verso con il momento in cui comincia, in millisecondi. */
    data class Line(val ms: Int, val text: String)
    /** lines vuoto = testo senza tempi. */
    class Found(val lines: List<Line>, val plain: String, val from: String)

    private const val BASE = "https://lrclib.net/api"
    private val kept = object : LinkedHashMap<String, Found?>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Found?>?) = size > 30
    }

    /** secs = durata del brano, 0 se non si sa. Null = nessuno ha il testo; IOException = rete assente (si puo' riprovare). */
    suspend fun of(s: Song, secs: Int, open: (URL) -> HttpURLConnection): Found? {
        val k = s.file + "|" + s.title
        synchronized(kept) { if (kept.containsKey(k)) return kept[k] }
        val dz = if (Deezer.mine(s.file)) s.file.substringAfterLast('/').toLongOrNull()?.let { Deezer.lyrics(it) } else null
        // Deezer a volte ha solo il testo, senza i tempi: si cerca chi li ha
        val r = if (dz != null && dz.lines.isNotEmpty()) dz else {
            val web = try { withContext(Dispatchers.IO) { lrclib(s, secs, open) } } catch (e: IOException) { if (dz == null) throw e else return dz }
            if (web != null && web.lines.isNotEmpty()) web else dz ?: web
        }
        synchronized(kept) { kept[k] = r }
        return r
    }

    private fun lrclib(s: Song, secs: Int, open: (URL) -> HttpURLConnection): Found? {
        var title = s.title; var artist = s.artist.substringBefore(", ")
        // le radio mandano "Artista - Titolo" tutto insieme
        if (artist.isBlank() && " - " in title) { artist = title.substringBefore(" - "); title = title.substringAfter(" - ") }
        if (artist.isBlank() || title.isBlank()) return null
        var plain: Found? = null   // senza tempi: si usa solo se non se ne trova uno migliore
        if (secs > 0) get("/get?" + q("track_name" to title, "artist_name" to artist, "album_name" to s.album, "duration" to "$secs"), open)
            ?.let { found(JSONObject(it)) }?.let { if (it.lines.isNotEmpty()) return it; plain = it }
        for (t in listOf(title, plainTitle(title)).distinct()) {
            val a = JSONArray(get("/search?" + q("track_name" to t, "artist_name" to artist), open) ?: continue)
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .filter { secs == 0 || abs(it.optDouble("duration", 0.0) - secs) <= 6 }
                .sortedWith(compareBy({ it.isNull("syncedLyrics") }, { abs(it.optDouble("duration", 0.0) - secs) }))
                .firstNotNullOfOrNull { found(it) }?.let { if (it.lines.isNotEmpty()) return it; if (plain == null) plain = it }
        }
        return plain
    }

    /** Titolo senza le aggiunte dei dischi: "(feat. X)", "- 2011 Remaster". */
    fun plainTitle(t: String) = t.replace(Regex("\\s*[\\(\\[][^\\)\\]]*[\\)\\]]"), "").replace(Regex("\\s+-\\s+.*$"), "").trim().ifEmpty { t }

    private fun q(vararg p: Pair<String, String>) = p.filter { it.second.isNotBlank() }.joinToString("&") { it.first + "=" + URLEncoder.encode(it.second, "UTF-8") }

    private fun get(path: String, open: (URL) -> HttpURLConnection): String? {
        val c = open(URL(BASE + path)); c.connectTimeout = 8000; c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "MPD casa-android (https://github.com/dmd79/casa-android)")
        try {
            val code = c.responseCode
            if (code == 404) return null
            if (code != 200) throw IOException("errore $code")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    private fun found(j: JSONObject): Found? {
        if (j.optBoolean("instrumental")) return Found(emptyList(), "brano strumentale", "lrclib.net")
        val l = lrc(if (j.isNull("syncedLyrics")) "" else j.optString("syncedLyrics"))
        val p = if (j.isNull("plainLyrics")) "" else j.optString("plainLyrics")
        return if (l.isEmpty() && p.isBlank()) null else Found(l, p.ifBlank { l.joinToString("\n") { it.text } }, "lrclib.net")
    }

    private val TIME = Regex("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]")
    /** Formato LRC: "[01:23.45] verso", anche con piu' tempi per lo stesso verso. */
    fun lrc(t: String): List<Line> = t.lines().flatMap { r ->
        val v = r.replace(TIME, "").trim()
        TIME.findAll(r).map { m -> val (a, b, c) = m.destructured; Line((a.toInt() * 60 + b.toInt()) * 1000 + c.padEnd(3, '0').take(3).toInt(), v) }.toList()
    }.sortedBy { it.ms }

    /** Testo senza tempi: a che riga si e' piu' o meno, secondo l'avanzamento del brano. */
    fun guess(rows: Int, secs: Double, duration: Double): Int = if (duration <= 0 || rows == 0) -1 else (rows * (secs / duration)).toInt().coerceIn(0, rows - 1)

    /** Verso in corso; -1 prima del primo. */
    fun at(l: List<Line>, secs: Double): Int { val ms = (secs * 1000).toInt() + 150; return l.indexOfLast { it.ms <= ms } }
}
