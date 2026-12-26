package me.synology.davidevinavil.mpd

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** Risposta "ACK" di MPD: il comando e' arrivato ma e' stato rifiutato (il collegamento resta buono). */
class MpdError(val code: Int, message: String) : Exception(message)

typealias Pairs = List<Pair<String, String>>

/**
 * Un collegamento a MPD (protocollo testuale su TCP). Nessuna dipendenza da
 * Android: si prova anche sul PC. Una richiesta per volta (synchronized).
 */
class Mpd private constructor(private val sock: Socket) {
    private val ins = BufferedInputStream(sock.getInputStream(), 16 * 1024)
    private val out = sock.getOutputStream()
    var version = ""; private set

    companion object {
        /**
         * Apre il collegamento. Il tempo massimo vale anche per il saluto "OK MPD":
         * passando dal telefono (Bluetooth) la connessione puo' risultare aperta
         * anche se il player non e' raggiungibile.
         */
        fun open(sock: Socket, addr: InetSocketAddress, password: String, connectMs: Int, readMs: Int): Mpd {
            try {
                sock.tcpNoDelay = true
                sock.connect(addr, connectMs)
                sock.soTimeout = connectMs
                val m = Mpd(sock)
                val hi = m.line()
                if (!hi.startsWith("OK MPD")) throw IOException("non è un MPD")
                m.version = hi.removePrefix("OK MPD").trim()
                if (password.isNotEmpty()) m.cmd("password", password)
                sock.soTimeout = readMs
                return m
            } catch (e: Throwable) {
                try { sock.close() } catch (_: Exception) { }
                throw e
            }
        }

        fun quote(cmd: List<String>): String {
            require(cmd.none { a -> a.any { it == '\n' || it == '\r' } }) { "a capo non ammesso" }
            return cmd.first() + cmd.drop(1).joinToString("") { " \"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        }

        // le parentesi di chiusura vanno protette: Android (a differenza del PC) altrimenti rifiuta l'espressione
        private val ACK = Regex("""ACK \[(\d+)@\d+\] \{[^\}]*\} ?(.*)""")
    }

    fun close() { try { sock.close() } catch (_: Exception) { } }

    /** 0 = aspetta senza limite (per idle). */
    fun readTimeout(ms: Int) { sock.soTimeout = ms }

    private fun line(): String {
        val b = ByteArrayOutputStream(80)
        while (true) {
            val c = ins.read()
            if (c < 0) throw EOFException("collegamento chiuso")
            if (c == '\n'.code) return b.toString("UTF-8")
            b.write(c)
            if (b.size() > 64 * 1024) throw IOException("risposta non valida")
        }
    }

    private fun send(s: String) { out.write((s + "\n").toByteArray(Charsets.UTF_8)); out.flush() }

    private fun fail(l: String): Nothing {
        val m = ACK.find(l)
        throw MpdError(m?.groupValues?.get(1)?.toIntOrNull() ?: -1, m?.groupValues?.get(2)?.ifBlank { null } ?: l)
    }

    private fun pair(l: String): Pair<String, String> {
        val i = l.indexOf(": ")
        return if (i < 0) l.trimEnd(':') to "" else l.substring(0, i) to l.substring(i + 2)
    }

    @Synchronized fun cmd(vararg c: String): Pairs {
        send(quote(c.toList()))
        val r = ArrayList<Pair<String, String>>()
        while (true) {
            val l = line()
            if (l == "OK") return r
            if (l.startsWith("ACK ")) fail(l)
            r += pair(l)
        }
    }

    /** Piu' comandi in un colpo solo; una lista di risposte per ciascuno. */
    @Synchronized fun batch(cmds: List<List<String>>): List<Pairs> {
        if (cmds.isEmpty()) return emptyList()
        send("command_list_ok_begin\n" + cmds.joinToString("\n") { quote(it) } + "\ncommand_list_end")
        val all = ArrayList<Pairs>()
        var r = ArrayList<Pair<String, String>>()
        while (true) {
            val l = line()
            when {
                l == "OK" -> return all
                l == "list_OK" -> { all += r; r = ArrayList() }
                l.startsWith("ACK ") -> fail(l)
                else -> r += pair(l)
            }
        }
    }

    /** Solo i dati che servono negli elenchi: una coda lunga pesa molto meno. MPD vecchi: si resta con tutti. */
    fun light() { try { cmd("tagtypes", "clear"); cmd("tagtypes", "enable", "Title", "Name", "Artist", "AlbumArtist", "Album") } catch (e: MpdError) { } }

    /** Immagine a pezzi ("readpicture" = dentro il brano, "albumart" = file nella cartella). Null: non c'e'. */
    @Synchronized fun picture(kind: String, uri: String, max: Int = 6 * 1024 * 1024): ByteArray? {
        val o = ByteArrayOutputStream()
        while (true) {
            send(quote(listOf(kind, uri, o.size().toString())))
            var size = 0; var n = 0
            while (true) {
                val l = line()
                if (l == "OK") return null            // nessuna immagine
                if (l.startsWith("ACK ")) { if (l.startsWith("ACK [50@") || l.startsWith("ACK [5@")) return null; fail(l) }
                val (k, v) = pair(l)
                if (k == "size") size = v.toIntOrNull() ?: 0
                if (k == "binary") { n = v.toIntOrNull() ?: 0; break }
            }
            if (size > max || n > max) throw IOException("immagine troppo grande")
            val b = ByteArray(n); var got = 0
            while (got < n) { val x = ins.read(b, got, n - got); if (x < 0) throw EOFException(); got += x }
            o.write(b)
            line()                                      // a capo dopo i dati
            val end = line(); if (end != "OK") fail(end)
            if (n == 0 || o.size() >= size) return if (o.size() == 0) null else o.toByteArray()
        }
    }
}

// ── dati ───────────────────────────────────────────────────

data class Status(
    val state: String = "stop", val volume: Int? = null, val elapsed: Double = 0.0, val duration: Double = 0.0,
    val random: Boolean = false, val repeat: Boolean = false, val single: Boolean = false,
    val pos: Int = -1, val songId: String? = null, val len: Int = 0, val error: String? = null,
) {
    val playing get() = state == "play"
    /** suona, o sta per farlo (Deezer sta caricando il brano) */
    val going get() = playing || state == "load"
}

data class Song(val file: String, val title: String, val sub: String, val id: String? = null, val pos: Int = -1, val secs: Int = 0,
                val artist: String = "", val album: String = "") {
    val stream get() = file.contains("://")
}

/** Voce di un elenco di playlist o radio: nome da mostrare e percorso per "load". */
data class Entry(val name: String, val path: String)

object Parse {
    fun status(p: Pairs): Status {
        val m = p.toMap()
        return Status(
            state = m["state"] ?: "stop",
            volume = m["volume"]?.toIntOrNull()?.takeIf { it >= 0 },
            elapsed = m["elapsed"]?.toDoubleOrNull() ?: m["time"]?.substringBefore(':')?.toDoubleOrNull() ?: 0.0,
            duration = m["duration"]?.toDoubleOrNull() ?: m["time"]?.substringAfter(':', "")?.toDoubleOrNull() ?: 0.0,
            random = m["random"] == "1", repeat = m["repeat"] == "1", single = (m["single"] ?: "0") != "0",
            pos = m["song"]?.toIntOrNull() ?: -1, songId = m["songid"], len = m["playlistlength"]?.toIntOrNull() ?: 0,
            error = m["error"],
        )
    }

    /** Elenco di brani: ognuno comincia con "file". */
    fun songs(p: Pairs): List<Song> {
        val r = ArrayList<Song>(); var cur = HashMap<String, String>()
        fun flush() { if (cur["file"] != null) r += song(cur); cur = HashMap() }
        for ((k, v) in p) { if (k == "file") flush(); cur.merge(k, v) { a, b -> if (k == "Artist" || k == "AlbumArtist") "$a, $b" else a } }
        flush()
        return r
    }

    private fun song(m: Map<String, String>): Song {
        val f = m["file"] ?: ""
        val name = m["Name"]
        val title = m["Title"]?.ifBlank { null } ?: name ?: (if (f.contains("://")) f.substringAfter("://") else f.substringAfterLast('/').substringBeforeLast('.'))
        val artist = m["Artist"] ?: m["AlbumArtist"]
        val sub = listOfNotNull(artist, m["Album"] ?: name?.takeIf { it != title }).filter { it.isNotBlank() }.joinToString(" · ")
        return Song(f, title, sub, m["Id"], m["Pos"]?.toIntOrNull() ?: -1, (m["duration"]?.toDoubleOrNull() ?: m["Time"]?.toDoubleOrNull() ?: 0.0).toInt(), artist ?: "", m["Album"] ?: "")
    }

    fun playlists(p: Pairs) = p.filter { it.first == "playlist" }.map { Entry(it.second.substringAfterLast('/').removeSuffix(".pls").removeSuffix(".m3u").removeSuffix(".m3u8"), it.second) }
        .sortedBy { it.name.lowercase() }

    /** Sottocartelle (radio divise per gruppo). */
    fun dirs(p: Pairs) = p.filter { it.first == "directory" }.map { Entry(it.second.substringAfterLast('/'), it.second) }.sortedBy { it.name.lowercase() }

    data class Output(val id: String, val name: String, val on: Boolean)
    fun outputs(p: Pairs): List<Output> {
        val r = ArrayList<Output>(); var id = ""; var name = ""
        for ((k, v) in p) when (k) { "outputid" -> { id = v; name = "Uscita $v" }; "outputname" -> name = v; "outputenabled" -> r += Output(id, name, v == "1") }
        return r
    }
}

/** Dove va la musica scelta. */
enum class How(val label: String) { REPLACE("Sostituisci"), END("Aggiungi in coda"), START("Aggiungi all'inizio") }

/** Sequenze di comandi (qui per provarle insieme al protocollo). */
object Cmd {
    fun toggle(s: Status, stream: Boolean): List<List<String>> = when {
        !s.playing -> if (s.state == "pause") listOf(listOf("pause", "0")) else listOf(listOf("play"))
        // una radio in pausa riprenderebbe da vecchi dati: si ferma e poi si ricollega
        stream -> listOf(listOf("stop"))
        else -> listOf(listOf("pause", "1"))
    }

    /** Ripetizione: no → coda → brano → no. */
    fun repeat(s: Status): List<List<String>> = when {
        !s.repeat -> listOf(listOf("repeat", "1"), listOf("single", "0"))
        !s.single -> listOf(listOf("single", "1"))
        else -> listOf(listOf("repeat", "0"), listOf("single", "0"))
    }

    /**
     * Mette musica nella coda e torna quante voci sono entrate.
     *  - REPLACE: prende il posto della coda e suona dalla voce "start";
     *  - END / START: in fondo o all'inizio, senza toccare quello che sta suonando.
     * Si aggiunge sempre prima in fondo: se qualcosa non riesce, la coda resta com'era.
     */
    private fun put(m: Mpd, how: How, start: Int = 0, add: () -> Unit): Int {
        val old = Parse.status(m.cmd("status")).len
        try { add() } catch (e: MpdError) {
            val n = Parse.status(m.cmd("status")).len
            if (n > old) m.cmd("delete", "$old:$n")
            throw e
        }
        val now = Parse.status(m.cmd("status")).len
        if (now <= old) throw MpdError(0, "elenco vuoto")
        when (how) {
            How.REPLACE -> m.batch((if (old > 0) listOf(listOf("delete", "0:$old")) else emptyList()) + listOf(listOf("play", "${start.coerceIn(0, now - old - 1)}")))
            How.START -> if (old > 0) m.cmd("move", "$old:$now", "0")
            How.END -> { }
        }
        return now - old
    }

    fun playlist(m: Mpd, path: String, how: How) = put(m, how) { m.cmd("load", path) }

    /** Radio: parte sempre subito, al posto della coda o in fondo. */
    fun radio(m: Mpd, path: String, replace: Boolean) {
        val old = Parse.status(m.cmd("status")).len
        put(m, if (replace) How.REPLACE else How.END) { m.cmd("load", path) }
        if (!replace) m.cmd("play", "$old")
    }

    /** Cartella intera, sottocartelle comprese. */
    fun folder(m: Mpd, dir: String, how: How) = put(m, how) { m.cmd("add", dir) }

    /** Brani scelti; con REPLACE si parte da "start". */
    fun songs(m: Mpd, files: List<String>, start: Int, how: How) = put(m, how, start) { files.chunked(200).forEach { c -> m.batch(c.map { listOf("add", it) }) } }

    /** Posizione nuova nel brano, senza arrivare proprio alla fine (salterebbe al brano dopo). */
    fun seek(cur: Double, delta: Int, duration: Double): Double = (cur + delta).coerceIn(0.0, (duration - 2).coerceAtLeast(0.0))

    /** Volume nuovo dopo n scatti: mai oltre il massimo scelto, ma se e' gia' oltre non lo si abbassa di colpo. */
    fun volume(cur: Int, delta: Int, max: Int): Int =
        if (delta > 0) (cur + delta).coerceAtMost(maxOf(max, cur)).coerceIn(0, 100) else (cur + delta).coerceIn(0, 100)
}
