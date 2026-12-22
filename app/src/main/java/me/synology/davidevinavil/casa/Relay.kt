package me.synology.davidevinavil.casa

import android.webkit.CookieManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Pulsante degli Accessi: dispositivo del modulo gate + azione (garage, cancello...). */
data class GateBtn(val dev: String, val devName: String, val azione: String) {
    val label get() = azione.replaceFirstChar { it.uppercase() }
}

/** Cancello del relay con pulsanti e stato (/_gatedata). */
data class RelayGate(val id: String, val name: String, val online: Boolean, val azioni: List<String>, val stati: Map<String, String>,
                     /** false: accesso scaduto, si rientra con la password */
                     val auth: Boolean = true,
                     /** storico delle aperture visibile (l'amministratore lo concede agli altri utenti) */
                     val hist: Boolean = false,
                     val eventi: List<GateEv> = emptyList())

/** Apertura nello storico: ora (secondi, 0 = non nota), canale (1 web, 2 relay, 3 pulsante locale, 4 Home Assistant), by-pass, chi, pulsante. */
data class GateEv(val t: Long, val c: Int, val bypass: Boolean, val u: String, val azione: String)

/** Dispositivo del relay, come lo riassume /_list. */
data class RelayDev(
    val id: String, val name: String, val type: String, val online: Boolean,
    val cur: Double?, val tgt: Double?, val hum: Double?, val heat: Boolean, val mode: String,
    /** false: accesso scaduto (password cambiata sul dispositivo), si rientra con la password. */
    val auth: Boolean = true,
    /** Termostato: riscaldamento abilitato, fiamma accesa, fiamma per l'acqua calda (null = relay vecchio). */
    val ch: Boolean? = null, val flame: Boolean? = null, val dhw: Boolean = false,
) {
    companion object {
        fun parse(o: JSONObject): RelayDev {
            val s = o.optJSONObject("sum") ?: JSONObject()
            fun num(k: String) = if (s.has(k) && !s.isNull(k)) s.optDouble(k).takeIf { !it.isNaN() } else null
            val id = o.optString("id")
            return RelayDev(id, o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: id,
                o.optString("type").ifBlank { "other" }, o.optBoolean("online"),
                num("cur"), num("tgt"), num("hum"), s.optBoolean("heat"), s.optString("mode"), o.optBoolean("ok"),
                if (s.has("ch")) s.optBoolean("ch") else null, if (s.has("flame")) s.optBoolean("flame") else null,
                s.optBoolean("dhw"))
        }
    }
}

/**
 * Richieste al relay con la stessa sessione delle pagine (i cookie della
 * WebView): niente password nell'app. Da chiamare fuori dal thread principale;
 * il cookie si legge prima, sul thread principale, con [cookie].
 */
object Relay {
    /** Indirizzo pubblico (pagine, accesso, passkey): dalle impostazioni, all'avvio (CasaApp). */
    @Volatile var BASE: String = BuildConfig.BASE_URL

    /** Frigate collegato al relay (header X-Frigate di /_list); null = non ancora saputo. */
    @Volatile var frigate: Boolean? = null
    /** Robot aspirapolvere in Home Assistant (header X-Robot di /_list); null = non ancora saputo. */
    @Volatile var robot: Boolean? = null
    /** Nome dell'account del relay (header X-Account di /_list, relay 2.4.2): e' il nome negli Accessi. */
    @Volatile var account: String? = null

    fun cookie(): String? = try { CookieManager.getInstance().getCookie(BASE) } catch (e: Exception) { null }

    /**
     * Indirizzo per le richieste dell'app (non per le pagine): in casa il relay
     * su Home Assistant (LOCAL), cosi' funziona anche senza internet; se non
     * risponde, quello pubblico. Si riprova ogni 20 s (in casa) o 60 s (fuori).
     * Le pagine (WebView) restano sull'indirizzo pubblico: accesso e passkey
     * sono legati a quel nome.
     */
    /** Indirizzo in casa (vuoto = solo il pubblico): dalle impostazioni. */
    @Volatile var LOCAL = "http://192.168.188.5:8443"
    @Volatile private var apiBase: String? = null
    @Volatile private var apiT = 0L

    /** Da chiamare fuori dal thread principale (al massimo una prova breve). */
    fun setAddr(pub: String, loc: String) {
        BASE = pub.ifBlank { BuildConfig.BASE_URL }
        LOCAL = loc
        apiBase = null; apiT = 0
    }

    /** Prova di un indirizzo (impostazioni): risponde come un relay? */
    fun probe(base: String): Boolean = try {
        val c = URL("$base/_version").openConnection() as HttpURLConnection
        c.connectTimeout = 2500; c.readTimeout = 3000
        c.setRequestProperty("Connection", "close")
        val r = c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.trim().matches(Regex("^\\d{4}-\\d\\d-\\d\\d.*"))
        c.disconnect(); r
    } catch (e: Exception) { false }

    /** Indirizzo in uso adesso per le richieste dell'app (null = non ancora scelto). */
    fun inUse(): String? = apiBase

    fun api(): String {
        if (LOCAL.isBlank()) return BASE
        val now = System.currentTimeMillis()
        apiBase?.let { if (now - apiT < (if (it == LOCAL) 20_000 else 60_000)) return it }
        val ok = try {
            val c = URL("$LOCAL/_version").openConnection() as HttpURLConnection
            c.connectTimeout = 700; c.readTimeout = 1200
            c.setRequestProperty("Connection", "close")
            val r = c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.trim().matches(Regex("^\\d{4}-\\d\\d-\\d\\d.*"))
            c.disconnect(); r
        } catch (e: Exception) { false }
        apiBase = if (ok) LOCAL else BASE
        apiT = now
        return apiBase!!
    }

    /** Richiesta in casa non riuscita: alla prossima si riprova (e magari si passa al pubblico). */
    fun apiFailed() { if (apiBase == LOCAL) apiT = 0 }

    private fun conn(path: String, cookie: String?, method: String = "GET"): HttpURLConnection {
        val c = URL(api() + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 3000     // in casa e in rete mobile risponde molto prima: oltre, e' giu' davvero
        c.readTimeout = 8000
        c.setRequestProperty("Cache-Control", "no-store")
        // niente collegamenti tenuti aperti: riaprendo l'app quello vecchio era
        // gia' chiuso e la prima richiesta falliva ("relay non raggiungibile")
        c.setRequestProperty("Connection", "close")
        if (!cookie.isNullOrBlank()) c.setRequestProperty("Cookie", cookie)
        return c
    }

    private fun text(c: HttpURLConnection): Pair<Int, String> {
        val code = c.responseCode
        val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        return code to body
    }

    /** Dispositivi entrati nell'app (JSON grezzo di /_list, null se non raggiungibile). */
    fun listRaw(cookie: String?): String? = try {
        val c = conn("/_list", cookie)
        val fr = if (c.responseCode == 200) c.getHeaderField("X-Frigate") else null
        val rb = if (c.responseCode == 200) c.getHeaderField("X-Robot") else null
        val ac = if (c.responseCode == 200) c.getHeaderField("X-Account") else null
        val (code, body) = text(c)
        // relay con Frigate collegato: voce Telecamere nella barra
        if (code == 200 && fr != null) frigate = fr == "1"
        // robot in Home Assistant: voce Robot (relay vecchio senza header: niente voce)
        if (code == 200) robot = rb == "1"
        if (code == 200 && ac != null) account = try { java.net.URLDecoder.decode(ac, "UTF-8") } catch (e: Exception) { null }
        if (code == 200 && body.trimStart().startsWith("[")) body else null
    } catch (e: Exception) { null }

    fun parseList(raw: String?): List<RelayDev> = try {
        val a = JSONArray(raw ?: "[]")
        // anche quelli con l'accesso scaduto ("ok": false): restano, con "Accedi di nuovo"
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { RelayDev.parse(it) }
    } catch (e: Exception) { emptyList() }

    /** Tutti i pulsanti degli Accessi dei dispositivi entrati nell'app. */
    fun gates(cookie: String?): List<GateBtn> {
        val (code, body) = text(conn("/_list", cookie))
        if (code != 200) return emptyList()
        val list = try { JSONArray(body) } catch (e: Exception) { return emptyList() }
        val out = mutableListOf<GateBtn>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (!o.optBoolean("ok") || o.optString("type") != "gate") continue
            val id = o.getString("id")
            val g = try { JSONObject(text(conn("/_gatedata?d=$id", cookie)).second) } catch (e: Exception) { continue }
            val name = g.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("name").ifBlank { id }
            val az = g.optJSONObject("log")?.optJSONArray("azioni") ?: continue
            for (k in 0 until az.length()) out += GateBtn(id, name, az.getString(k))
        }
        return out
    }

    /** Cancelli con pulsanti e stato; null se il relay non risponde o non si e' entrati. */
    fun gateList(cookie: String?): List<RelayGate>? = try {
        val (code, body) = text(conn("/_list", cookie))
        if (code != 200 || !body.trimStart().startsWith("[")) null
        else {
            val list = JSONArray(body)
            val out = mutableListOf<RelayGate>()
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                if (o.optString("type") != "gate") continue
                val id = o.getString("id")
                if (!o.optBoolean("ok")) {
                    // accesso scaduto: resta, senza pulsanti, con "Accedi di nuovo"
                    out += RelayGate(id, o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: id, false, emptyList(), emptyMap(), auth = false)
                    continue
                }
                val g = try { JSONObject(text(conn("/_gatedata?d=$id", cookie)).second) } catch (e: Exception) { JSONObject() }
                val az = g.optJSONObject("log")?.optJSONArray("azioni")
                val st = g.optJSONObject("stati")
                // storico: c'e' se il relay non dice hist=false (amministratore, relay vecchio)
                val hist = g.optBoolean("hist", true) && az != null
                val evs = if (!hist) emptyList() else g.optJSONObject("log")?.optJSONArray("eventi")?.let { ea ->
                    (0 until ea.length()).mapNotNull { k -> ea.optJSONObject(k)?.let { x ->
                        val a = az!!.optString(x.optInt("a", -1)).ifBlank { null } ?: return@let null
                        GateEv(x.optLong("t"), x.optInt("c"), (x.optInt("f") and 1) != 0, x.optString("u").takeIf { it != "null" } ?: "", a)
                    } }
                } ?: emptyList()
                out += RelayGate(id,
                    g.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("name").ifBlank { id },
                    g.optBoolean("online", o.optBoolean("online")) && az != null,
                    if (az == null) emptyList() else (0 until az.length()).map { az.getString(it) },
                    buildMap { st?.let { o -> o.keys().forEach { k -> put(k, o.optString(k)) } } }, hist = hist, eventi = evs)
            }
            out
        }
    } catch (e: Exception) { null }

    /**
     * Elenco dei cancelli salvato, con collegamento e stato dell'ultima
     * lettura: riaprendo la scheda si riparte da li' (niente Bluetooth per
     * un attimo finche' il relay non risponde) e senza rete si vedono lo stesso.
     */
    fun gatesJson(l: List<RelayGate>): String = JSONArray().apply {
        l.forEach { g ->
            val s = JSONObject()
            g.stati.forEach { (k, v) -> s.put(k, v) }
            put(JSONObject().put("id", g.id).put("n", g.name).put("o", g.online).put("z", JSONArray(g.azioni)).put("s", s))
        }
    }.toString()

    fun parseGates(raw: String?): List<RelayGate> = try {
        val a = JSONArray(raw ?: "[]")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val z = o.optJSONArray("z")
            val s = o.optJSONObject("s")
            RelayGate(o.getString("id"), o.optString("n"), o.optBoolean("o"),
                if (z == null) emptyList() else (0 until z.length()).map { z.getString(it) },
                buildMap { s?.let { o -> o.keys().forEach { k -> put(k, o.optString(k)) } } })
        }
    } catch (e: Exception) { emptyList() }

    /** Messaggi di [open] per cui il comando di sicuro non e' arrivato al cancello. */
    val NOT_SENT = setOf("relay non raggiungibile", "apri Casa ed entra")

    /**
     * Apre; null se riuscito, altrimenti il motivo. "relay non raggiungibile"
     * solo se il collegamento non si e' nemmeno aperto: dopo, il comando
     * potrebbe essere partito (un secondo impulso richiuderebbe il cancello).
     */
    fun open(cookie: String?, b: GateBtn, who: String): String? {
        val q = "d=" + enc(b.dev) + "&azione=" + enc(b.azione) + "&utente=" + enc(who.ifBlank { "App" }.take(15))
        val c = try {
            conn("/_gateopen?$q", cookie, "POST").apply { doOutput = true; setFixedLengthStreamingMode(0); connect() }
        } catch (e: Exception) { return "relay non raggiungibile" }
        return try {
            c.outputStream.close()
            val (code, body) = text(c)
            val j = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
            when {
                code == 401 -> "apri Casa ed entra"
                j.optBoolean("ok") -> null
                j.optString("err").startsWith("gia") -> "già in corso"
                j.optString("err").isNotBlank() -> j.optString("err")
                else -> "non riuscito ($code)"
            }
        } catch (e: Exception) { "nessuna risposta dal relay" }
    }

    /**
     * "Abbina Bluetooth": il dispositivo apre l'abbinamento e risponde col
     * codice di 6 cifre. (codice, null) se arrivato; (null, motivo) altrimenti,
     * (null, null) se non risponde entro 10 s (3 per collegarsi, 7 per la risposta).
     */
    fun btPair(cookie: String?, dev: String): Pair<String?, String?> {
        val c = try {
            conn("/_btpair?d=" + enc(dev), cookie, "POST").apply { readTimeout = 7000; doOutput = true; setFixedLengthStreamingMode(0); connect() }
        } catch (e: Exception) { return null to "relay non raggiungibile" }
        return try {
            c.outputStream.close()
            val (code, body) = text(c)
            val j = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
            val k = j.optString("codice").filter { it.isDigit() }
            when {
                code == 401 -> null to "apri Casa ed entra di nuovo"
                j.optBoolean("ok") && k.length == 6 -> k to null
                j.optString("err").isNotBlank() -> null to j.optString("err")
                else -> null to "risposta senza codice ($code)"
            }
        } catch (e: java.net.SocketTimeoutException) { null to null }
        catch (e: Exception) { null to "nessuna risposta" }
    }

    /** Pagina Sensori di un dispositivo (termostato o ext-sensor): own {t,h} e sensors []. */
    fun sensData(cookie: String?, id: String): JSONObject? = try {
        val (code, body) = text(conn("/_sensdata?d=" + enc(id), cookie))
        if (code != 200) null else JSONObject(body).takeIf { it.optBoolean("ok") }
    } catch (e: Exception) { null }

    enum class Login { OK, WAIT, BAD, NET }

    /**
     * "Entra" come dalla pagina del relay, con codice e password: la sessione
     * finisce nei cookie della WebView (il dispositivo compare nella lista).
     * WAIT: il dispositivo non si e' ancora mai collegato (o troppi tentativi).
     */
    fun login(id: String, pw: String): Login {
        val c = try {
            (URL("$BASE/_login").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept-Language", "en")      // i messaggi d'errore si riconoscono in inglese
                setRequestProperty("Connection", "close")
                outputStream.use { it.write(("id=" + enc(id) + "&pw=" + enc(pw)).toByteArray()) }
            }
        } catch (e: Exception) { return Login.NET }
        return try {
            val code = c.responseCode
            if (code in 300..399) {
                val cm = CookieManager.getInstance()
                c.headerFields.filterKeys { it != null && it.equals("Set-Cookie", true) }.values.flatten()
                    .filter { it.startsWith("bt_d_") }.forEach { cm.setCookie(BASE, it) }
                cm.flush()
                Login.OK
            } else {
                val page = (c.errorStream ?: c.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
                when {
                    "never connected" in page || "No password has been set" in page || "Too many attempts" in page -> Login.WAIT
                    code == 401 || code == 200 -> Login.BAD
                    else -> Login.NET
                }
            }
        } catch (e: Exception) { Login.NET } finally { c.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
