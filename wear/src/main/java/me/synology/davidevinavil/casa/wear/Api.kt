package me.synology.davidevinavil.casa.wear

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Dispositivo del relay come lo riassume /_list. */
data class Dev(
    val id: String, val name: String, val type: String, val online: Boolean, val ok: Boolean,
    val cur: Double?, val tgt: Double?, val hum: Double?, val mode: String,
    val ch: Boolean?, val flame: Boolean?, val dhw: Boolean,
    /** relay 2.6.0: pompa, Giorno (Target mode), programma orario; null = relay piu' vecchio */
    val pump: Boolean? = null, val tm: Boolean? = null, val tmr: Boolean? = null,
)

/** Pulsante degli Accessi con lo stato ("aperto"/"chiuso"/null se senza sensore). */
data class Gate(val dev: String, val devName: String, val azione: String, val stato: String?, val online: Boolean) {
    val label get() = azione.replaceFirstChar { it.uppercase() }
    val key get() = "$dev|$azione"
}

/** Stato del termostato: dal riassunto del relay + gli interruttori. */
data class Thermo(val day: Boolean?, val ch: Boolean?, val timer: Boolean?)

/** Stato del climatizzatore (/data del dispositivo). */
data class Ac(
    val mode: String, val target: Double?, val current: Double?, val fan: String,
    val vs: String, val hs: String, val hasH: Boolean,
    /** timer di spegnimento: attivo, minuti rimasti, durata impostata (min) */
    val timer: Boolean = false, val left: Int = 0, val dur: Int = 60,
    /** ultimo modo usato, salvato dal condizionatore (haier.yaml con "last"); null = firmware vecchio */
    val last: String? = null,
)

/**
 * Richieste al relay con la sessione del telefono (cookie arrivato con il
 * Data Layer, vedi AuthListener). Da chiamare fuori dal thread principale.
 */
object Api {
    /** Indirizzi del relay: arrivano dal telefono (Altro → Indirizzi del relay). */
    @Volatile var BASE: String = BuildConfig.BASE_URL
    /** In casa il relay su Home Assistant (anche senza internet); se non risponde, il pubblico. Vuoto = solo il pubblico. */
    @Volatile var LOCAL = "http://192.168.188.5:8443"
    @Volatile private var addrLoaded = false

    fun setAddr(ctx: Context, pub: String?, loc: String?) {
        val p = prefs(ctx).edit()
        if (pub != null) p.putString("pub", pub)
        if (loc != null) p.putString("loc", loc)
        p.apply()
        addrLoaded = false
        apiBase = null; apiT = 0
    }

    private fun loadAddr(ctx: Context) {
        if (addrLoaded) return
        val p = prefs(ctx)
        BASE = p.getString("pub", null)?.ifBlank { null } ?: BuildConfig.BASE_URL
        LOCAL = p.getString("loc", null) ?: "http://192.168.188.5:8443"
        addrLoaded = true
    }
    @Volatile private var apiBase: String? = null
    @Volatile private var apiT = 0L

    /** Indirizzo da usare: si riprova ogni 20 s (in casa) o 60 s (fuori). Fuori dal thread principale. */
    fun base(ctx: Context): String {
        loadAddr(ctx)
        if (LOCAL.isBlank()) return BASE
        val now = System.currentTimeMillis()
        apiBase?.let { if (now - apiT < (if (it == LOCAL) 20_000 else 60_000)) return it }
        val ok = try {
            val c = URL("$LOCAL/_version").openConnection() as HttpURLConnection
            c.connectTimeout = 900; c.readTimeout = 1500
            val r = c.responseCode == 200 && c.inputStream.bufferedReader().use { it.readText() }.trim().matches(Regex("^\\d{4}-\\d\\d-\\d\\d.*"))
            r
        } catch (e: Exception) { false }
        val nb = if (ok) LOCAL else BASE
        if (nb != apiBase) Diag.log(ctx, "indirizzo relay: " + if (ok) "in casa" else "da fuori")
        apiBase = nb
        apiT = now
        return apiBase!!
    }
    fun baseFailed() { if (apiBase == LOCAL) apiT = 0 }
    /** Indirizzo in uso adesso (null = non ancora provato). */
    fun inUse(): String? = apiBase
    /** Riprova subito: in casa se raggiungibile, se no fuori. Fuori dal thread principale. */
    fun reprobe(ctx: Context): String { apiT = 0; apiBase = null; return base(ctx) }
    private const val P = "casa"

    fun prefs(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
    fun cookie(ctx: Context): String = prefs(ctx).getString("ck", "") ?: ""
    fun who(ctx: Context): String = prefs(ctx).getString("who", "") ?: ""
    fun hasLogin(ctx: Context) = cookie(ctx).isNotBlank()

    class Unauthorized : Exception()

    fun withDev(ck: String, dev: String): String =
        (ck.split(";").map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("bt_a=") } + "bt_a=$dev").joinToString("; ")

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun conn(ctx: Context, path: String, dev: String?, method: String, via: WifiLease? = null, byIp: Boolean = false): HttpURLConnection {
        val c = when {
            via != null -> via.open(ctx, path)
            byIp -> LastIp.open(ctx, base(ctx) + path) ?: throw java.net.UnknownHostException()
            else -> URL(base(ctx) + path).openConnection() as HttpURLConnection
        }
        c.requestMethod = method
        c.connectTimeout = 6000      // dall'orologio passa spesso dal Bluetooth del telefono
        c.readTimeout = 10000
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-store")
        // collegamento tenuto aperto e riusato: dall'orologio ogni nuova
        // connessione sicura costa quasi un secondo (passa dal telefono)
        var ck = cookie(ctx)
        // il dispositivo del comando: tolto quello aperto per ultimo sul
        // telefono (bt_a), altrimenti il relay userebbe quello (404)
        if (dev != null) ck = withDev(ck, dev)
        if (ck.isNotBlank()) c.setRequestProperty("Cookie", ck)
        return c
    }

    /** GET: testo della risposta, null se non raggiungibile o errore. */
    private fun get(ctx: Context, path: String, dev: String? = null): String? =
        // un secondo tentativo: il collegamento riusato puo' essere gia' chiuso
        get1(ctx, path, dev) ?: get1(ctx, path, dev)

    private fun get1(ctx: Context, path: String, dev: String?): String? = Alone.get()?.let { w ->
        // senza telefono e senza rete: dal Wi-Fi chiesto apposta
        try { get2(ctx, path, dev, false, w) } catch (e: Unauthorized) { throw e } catch (e: Exception) { Diag.log(ctx, "lettura $path dal Wi-Fi non riuscita: " + e.javaClass.simpleName); null }
    } ?: try {
        get2(ctx, path, dev, false)
    } catch (e: java.net.UnknownHostException) {
        // rete appena cambiata: il nome non si risolve, l'IP di prima di solito si'
        try { get2(ctx, path, dev, true) } catch (e: Unauthorized) { throw e } catch (x: Exception) { Diag.log(ctx, "lettura $path non riuscita: " + x.javaClass.simpleName); null }
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { Diag.log(ctx, "lettura $path non riuscita: " + e.javaClass.simpleName); null }

    private fun get2(ctx: Context, path: String, dev: String?, byIp: Boolean, via: WifiLease? = null): String? {
        val c = conn(ctx, path, dev, "GET", via, byIp)
        val code = c.responseCode
        if (code == 401) { c.errorStream?.close(); throw Unauthorized() }
        // letta tutta e chiusa (senza disconnect): il collegamento torna libero per la prossima
        val body = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else { c.errorStream?.use { it.readBytes() }; null }
        if (!byIp && via == null && body != null) LastIp.remember(ctx, base(ctx))
        return body
    }

    /**
     * Comando: null se riuscito, altrimenti il motivo. Se il collegamento
     * riusato era gia' chiuso si riprova una volta (i comandi sono tutti
     * "imposta a": mandarli due volte non cambia niente).
     */
    /**
     * Comando. Si riprova una volta solo se il relay non e' stato raggiunto
     * (collegamento non riuscito): se il comando e' partito ma la risposta non
     * arriva non si rimanda, perche' potrebbe essere gia' stato eseguito
     * (un cancello aperto due volte si richiude).
     */
    fun post(ctx: Context, path: String, dev: String? = null): String? {
        val t0 = System.currentTimeMillis()
        val net = Wifi.now(ctx)
        var how = net
        // senza telefono: il Wi-Fi chiesto apposta (se lo sta ancora cercando, al massimo 15 s:
        // un comando non deve partire molto dopo il tocco)
        if (Alone.searching && Alone.get() == null) { if (Alone.waitFor(15_000) == null) { Diag.log(ctx, "comando $path: Wi-Fi non ancora arrivato"); return "Wi-Fi non ancora arrivato" } }
        val alone = Alone.get()
        if (alone != null) {
            val r = post1(ctx, path, dev, via = alone)
            Diag.log(ctx, "comando $path via Wi-Fi (senza telefono): " + (if (r == null) "ok" else if (r == NOCONN || r == NOHOST) "relay non raggiungibile" else r) + " (" + (System.currentTimeMillis() - t0) + " ms)")
            return if (r == NOCONN || r == NOHOST) "relay non raggiungibile" else r
        }
        var r = post1(ctx, path, dev)
        // non partito perche' il nome non si risolve: stesso relay, IP ricordato
        if (r == NOHOST) { how = "$net, IP ricordato"; r = post1(ctx, path, dev, byIp = true) }
        // non partito: l'altra strada (Wi-Fi dell'orologio se si era sul telefono, e viceversa)
        if (r == NOCONN || r == NOHOST) {
            val other = if (net == "Wi-Fi") android.net.NetworkCapabilities.TRANSPORT_BLUETOOTH else android.net.NetworkCapabilities.TRANSPORT_WIFI
            val w = kotlinx.coroutines.runBlocking { Wifi.net(ctx, other, 6000, "comando $dev, 2° tentativo") }
            if (w != null) try { how = if (net == "Wi-Fi") "telefono (2° tentativo)" else "Wi-Fi (2° tentativo)"; r = post1(ctx, path, dev, via = w) } finally { w.release() }
            else { how = "$net (2° tentativo)"; r = post1(ctx, path, dev) }
        }
        Diag.log(ctx, "comando $path via $how: " + (if (r == null) "ok" else if (r == NOCONN || r == NOHOST) "relay non raggiungibile" else r) + " (" + (System.currentTimeMillis() - t0) + " ms)")
        return r?.let { if (it == NOCONN || it == NOHOST) "relay non raggiungibile" else it }
    }

    private const val NOHOST = "\u0000nohost"

    private const val NOCONN = "\u0000noconn"

    private fun post1(ctx: Context, path: String, dev: String?, via: WifiLease? = null, byIp: Boolean = false): String? = try {
        val c = conn(ctx, path, dev, "POST", via, byIp)
        c.doOutput = true
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        val code = c.responseCode
        val body = try { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } } catch (e: Exception) { null }
        when {
            code == 401 -> "apri Casa sul telefono"
            code == 403 -> "non hai il permesso"
            code !in 200..299 -> "non riuscito ($code)"
            else -> {
                val j = try { JSONObject(body ?: "") } catch (e: Exception) { null }
                if (j != null && j.has("ok") && !j.optBoolean("ok"))
                    j.optString("err").ifBlank { "non riuscito" }.let { if (it.startsWith("gia")) "già in corso" else it }
                else null
            }
        }
    } catch (e: java.net.SocketTimeoutException) {
        Diag.log(ctx, "comando senza risposta: " + (e.message ?: ""))
        baseFailed()
        // collegamento mai riuscito: si puo' riprovare; partito ma senza risposta: non si rimanda
        if (e.message?.contains("connect", ignoreCase = true) == true) NOCONN else "nessuna risposta (controlla lo stato)"
    } catch (e: Exception) {
        Diag.log(ctx, "comando non riuscito: " + e.javaClass.simpleName)
        baseFailed()
        if (e is java.net.UnknownHostException) NOHOST
        else if (e is java.net.ConnectException || e is java.net.NoRouteToHostException) NOCONN else "relay non raggiungibile"
    }

    // ── letture ──────────────────────────────────────────────

    fun list(ctx: Context): List<Dev>? {
        val raw = get(ctx, "/_list") ?: return null
        if (!raw.trimStart().startsWith("[")) return null
        // ultima lista: per i riquadri e per aprire subito l'app
        prefs(ctx).edit().putString("list", raw).putLong("list_t", System.currentTimeMillis()).putLong("data_t", System.currentTimeMillis()).apply()
        val l = parseList(raw)
        // ultimo modo di ogni clima acceso, letto dal clima stesso: per riaccenderlo come l'avevi lasciato
        l.filter { it.type == "ac" && !it.mode.isNullOrBlank() }.forEach { d ->
            val m = acModeOf(d)
            // acceso: il modo scelto da spento e' stato usato, non serve piu'
            if (m != "off") prefs(ctx).edit().putString("acl_" + d.id, m).remove("acc_" + d.id).apply()
        }
        return l
    }

    /** Ultima lista salvata (null se mai letta). */
    fun cachedList(ctx: Context): List<Dev>? = prefs(ctx).getString("list", null)?.let { try { parseList(it) } catch (e: Exception) { null } }

    fun parseList(raw: String): List<Dev> {
        val a = JSONArray(raw)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            val s = o.optJSONObject("sum") ?: JSONObject()
            fun num(k: String) = if (s.has(k) && !s.isNull(k)) s.optDouble(k).takeIf { !it.isNaN() } else null
            val id = o.optString("id")
            Dev(id, o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: id,
                o.optString("type").ifBlank { "other" }, o.optBoolean("online"), o.optBoolean("ok"),
                num("cur"), num("tgt"), num("hum"), s.optString("mode"),
                if (s.has("ch")) s.optBoolean("ch") else null, if (s.has("flame")) s.optBoolean("flame") else null,
                s.optBoolean("dhw"),
                if (s.has("pump")) s.optBoolean("pump") else null, if (s.has("tm")) s.optBoolean("tm") else null,
                if (s.has("tmr")) s.optBoolean("tmr") else null)
        }
    }

    /** Pulsanti degli Accessi di un cancello (vuoto se non risponde). */
    fun gates(ctx: Context, d: Dev): List<Gate> {
        val g = try { JSONObject(get(ctx, "/_gatedata?d=" + enc(d.id)) ?: return emptyList()) } catch (e: Unauthorized) { throw e } catch (e: Exception) { return emptyList() }
        val az = g.optJSONObject("log")?.optJSONArray("azioni") ?: return emptyList()
        val st = g.optJSONObject("stati")
        val name = g.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: d.name
        val on = g.optBoolean("online", d.online)
        return (0 until az.length()).map { k ->
            val a = az.getString(k)
            Gate(d.id, name, a, st?.optString(a)?.takeIf { it.isNotBlank() }, on)
        }
    }

    private fun switchOn(ctx: Context, dev: String, name: String): Boolean? = try {
        val j = JSONObject(get(ctx, "/switch/" + enc(name), dev) ?: "")
        if (j.has("value")) j.optBoolean("value") else if (j.has("state")) j.optString("state") == "ON" else null
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    /** I tre interruttori letti insieme (in parallelo). */
    suspend fun thermo(ctx: Context, dev: String): Thermo = coroutineScope {
        val a = async { switchOn(ctx, dev, "Target mode") }
        val b = async { switchOn(ctx, dev, "Boiler Central Heating enabled") }
        val c = async { switchOn(ctx, dev, "Timer enable") }
        Thermo(a.await(), b.await(), c.await())
    }

    /** Obiettivo e temperatura direttamente dal termostato (non dalla lista del relay). */
    fun thermoClimate(ctx: Context, dev: String): Pair<Double?, Double?>? = try {
        val j = JSONObject(get(ctx, "/climate/" + enc("Central heating"), dev) ?: "")
        fun n(k: String) = if (j.has(k) && !j.isNull(k)) j.optString(k).toDoubleOrNull() else null
        Pair(n("target_temperature"), n("current_temperature"))
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    /** Temperature di giorno e di notte del termostato (per Giorno / Notte / Manuale). */
    fun thermoDayNight(ctx: Context, dev: String): Pair<Double?, Double?> {
        fun n(name: String) = try {
            val j = JSONObject(get(ctx, "/number/" + enc(name), dev) ?: "")
            (if (j.has("value")) j.optString("value") else j.optString("state")).trim().split(" ")[0].toDoubleOrNull()
        } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }
        return Pair(n("Day temperature"), n("Night temperature"))
    }

    fun ac(ctx: Context, dev: String): Ac? = try {
        val j = JSONObject(get(ctx, "/data", dev) ?: "")
        fun n(k: String) = if (j.has(k) && !j.isNull(k)) j.optDouble(k).takeIf { !it.isNaN() } else null
        Ac(j.optString("mode", "off"), n("target"), n("current"), j.optString("fan", "auto"),
            j.optString("vswing", "Center"), j.optString("hswing", "Center"), j.optBoolean("has_hswing", true),
            j.optBoolean("timer"), j.optInt("timer_left"), j.optInt("timer_dur", 60),
            j.optString("last").takeIf { it.isNotBlank() && it != "off" })
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    /**
     * Temperatura e umidita' della stanza del condizionatore dal sensore scelto
     * nell'app del telefono (arriva con l'accesso): "<id>:own" = ext-sensor o
     * sensore del termostato (dalla lista), "<id>:u<impronta>" = sensore letto
     * dal termostato (/_sensdata). null = nessuna scelta: quello dello split.
     */
    fun acRoom(ctx: Context, acId: String, devs: List<Dev>?): Pair<Double?, Double?>? {
        val key = try { JSONObject(prefs(ctx).getString("acs", null) ?: "{}").optString(acId) } catch (e: Exception) { "" }
        if (key.isBlank()) return null
        val dev = key.substringBefore(":")
        val sub = key.substringAfter(":", "")
        if (sub == "own") devs?.firstOrNull { it.id == dev }?.let { return Pair(it.cur, it.hum) }
        val j = try { JSONObject(get(ctx, "/_sensdata?d=" + enc(dev)) ?: return null) } catch (e: Unauthorized) { throw e } catch (e: Exception) { return null }
        fun num(o: JSONObject?, k: String) = o?.optString(k)?.toDoubleOrNull()
        if (sub == "own") return j.optJSONObject("own").let { Pair(num(it, "t"), num(it, "h")) }
        val ss = j.optJSONArray("sensors") ?: return null
        for (i in 0 until ss.length()) {
            val o = ss.optJSONObject(i) ?: continue
            if ("u" + o.optString("u") == sub) return Pair(num(o, "t"), num(o, "h"))
        }
        return null
    }

    /**
     * Storico di un sensore dal relay (/_hist, come i grafici della Plancia):
     * [z] 3 = 1 h, 2 = 24 h, 1 = 7 giorni; temperatura e umidita' (null = buco).
     */
    fun hist(ctx: Context, dev: String, z: Int, n: Int): Pair<List<Double?>, List<Double?>?>? = try {
        val j = JSONObject(get(ctx, "/_hist?d=" + enc(dev) + "&z=$z&n=$n") ?: "")
        val ss = j.optJSONArray("s")
        fun arr(i: Int): List<Double?>? = ss?.optJSONObject(i)?.optJSONArray("v")?.let { a -> (0 until a.length()).map { k -> if (a.isNull(k)) null else a.optDouble(k).takeIf { !it.isNaN() } } }
        arr(0)?.let { Pair(it, arr(1)) }
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    // ── comandi ──────────────────────────────────────────────

    fun open(ctx: Context, g: Gate): String? =
        post(ctx, "/_gateopen?d=" + enc(g.dev) + "&azione=" + enc(g.azione) + "&utente=" + enc(who(ctx).ifBlank { "Orologio" }.take(15)))

    fun thermoTarget(ctx: Context, dev: String, v: Double) =
        post(ctx, "/number/" + enc("Target temperature proxy") + "/set?value=" + "%.2f".format(Locale.ROOT, v), dev)

    fun thermoSwitch(ctx: Context, dev: String, name: String, on: Boolean) =
        post(ctx, "/switch/" + enc(name) + if (on) "/turn_on" else "/turn_off", dev)

    fun acTimer(ctx: Context, dev: String, on: Boolean) =
        post(ctx, "/switch/" + enc("Timer spegnimento") + if (on) "/turn_on" else "/turn_off", dev)
    fun acTimerDur(ctx: Context, dev: String, min: Int) =
        post(ctx, "/number/" + enc("Timer spegnimento (min)") + "/set?value=$min", dev)

    private val CLIMATE = "/climate/" + enc("Haier hOn Climate") + "/set"
    fun acSet(ctx: Context, dev: String, q: String) = post(ctx, "$CLIMATE?$q", dev)

    /** Ultimo modo: quello salvato dal condizionatore, se no quello ricordato qui; null = sconosciuto. */
    fun acLast(ctx: Context, dev: String, a: Ac?): String? =
        // modo scelto a clima spento (⚙ Modo) prima di tutto, poi l'ultimo del condizionatore
        (prefs(ctx).getString("acc_$dev", null) ?: a?.last ?: prefs(ctx).getString("acl_$dev", null))?.also { prefs(ctx).edit().putString("acl_$dev", it).apply() }

    /**
     * Accensione nell'ultimo modo, chiesto al condizionatore subito prima.
     * Ritorna il modo usato, oppure null se non si sa (nessun comando: si sceglie dall'elenco).
     */
    fun acOn(ctx: Context, dev: String): String? {
        val m = acLast(ctx, dev, ac(ctx, dev)) ?: return null
        acSet(ctx, dev, "mode=" + (AC_SET[m] ?: return null))
        return m
    }

    // ── telecamere (Frigate attraverso il relay) ──

    /** Telecamere: chiave e nome, nell'ordine di Frigate. Salvate per i riquadri. */
    fun cams(ctx: Context): List<Pair<String, String>>? {
        val raw = get(ctx, "/frigate/api/config") ?: return null
        val c = try { JSONObject(raw).optJSONObject("cameras") } catch (e: Exception) { null } ?: return null
        val l = c.keys().asSequence().filter { c.optJSONObject(it)?.optBoolean("enabled", true) != false }.map { k ->
            k to (c.optJSONObject(k)?.optString("friendly_name")?.takeIf { it.isNotBlank() } ?: k.replace('_', ' ').replaceFirstChar { it.uppercase() })
        }.toList()
        prefs(ctx).edit().putString("cams", org.json.JSONArray(l.map { org.json.JSONArray(listOf(it.first, it.second)) }).toString()).apply()
        return l
    }

    fun cachedCams(ctx: Context): List<Pair<String, String>> = try {
        org.json.JSONArray(prefs(ctx).getString("cams", "[]")).let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> x.getString(0) to x.getString(1) } } }
    } catch (e: Exception) { emptyList() }

    /** Telecamere con il motore (PTZ) per questo utente. */
    fun ptzCams(ctx: Context): Set<String> = try {
        val j = JSONObject(get(ctx, "/frigate/_casa/ptz") ?: "{}")
        val f = j.optJSONObject("feat")
        val a = j.optJSONArray("cams")
        (0 until (a?.length() ?: 0)).map { a!!.getString(it) }.filter { f?.optJSONObject(it)?.optBoolean("ptz", true) != false }.toSet()
    } catch (e: Exception) { emptySet() }

    /** Ultima immagine piccola della telecamera, direttamente dal relay (senza il telefono). */
    fun snap(ctx: Context, cam: String, h: Int): ByteArray? = try {
        val c = conn(ctx, "/frigate/api/" + enc(cam) + "/latest.jpg?height=$h", null, "GET")
        if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else { c.errorStream?.use { it.readBytes() }; null }
    } catch (e: Exception) { null }

    /** Movimento PTZ: a = "move" con d = up/down/left/right, oppure "stop". */
    fun ptz(ctx: Context, cam: String, a: String, d: String? = null): String? = try {
        val c = conn(ctx, "/frigate/_casa/ptz", null, "POST")
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        val body = JSONObject().put("c", cam).put("a", a).apply { if (d != null) put("d", d) }.toString().toByteArray()
        c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { it.write(body) }
        val code = c.responseCode
        val txt = try { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } } catch (e: Exception) { null }
        if (code !in 200..299) "non riuscito ($code)" else JSONObject(txt ?: "{}").let { if (it.optBoolean("ok")) null else it.optString("err").ifBlank { "non riuscito" } }
    } catch (e: Exception) { "relay non raggiungibile" }
    fun acVane(ctx: Context, dev: String, vertical: Boolean, opt: String) =
        post(ctx, "/select/" + enc("Haier hOn Climate airflow " + if (vertical) "vertical" else "horizontal") + "/set?option=" + enc(opt), dev)
}

/** Numeri all'italiana: 20,62 */
fun d2(v: Double?) = if (v == null) "—" else "%.2f".format(Locale.ITALY, v)
/** obiettivo del termostato: sempre un decimale (18,5) */
fun f1(v: Double?) = if (v == null) "—" else "%.1f".format(Locale.ITALY, v)
fun d1(v: Double?) = if (v == null) "—" else "%.1f".format(Locale.ITALY, v).removeSuffix(",0")
