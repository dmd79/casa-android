package me.synology.davidevinavil.casa.wear

import android.content.Context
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
)

/**
 * Richieste al relay con la sessione del telefono (cookie arrivato con il
 * Data Layer, vedi AuthListener). Da chiamare fuori dal thread principale.
 */
object Api {
    val BASE: String = BuildConfig.BASE_URL
    private const val P = "casa"

    fun prefs(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
    fun cookie(ctx: Context): String = prefs(ctx).getString("ck", "") ?: ""
    fun who(ctx: Context): String = prefs(ctx).getString("who", "") ?: ""
    fun hasLogin(ctx: Context) = cookie(ctx).isNotBlank()

    class Unauthorized : Exception()

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun conn(ctx: Context, path: String, dev: String?, method: String): HttpURLConnection {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 6000      // dall'orologio passa spesso dal Bluetooth del telefono
        c.readTimeout = 10000
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-store")
        c.setRequestProperty("Connection", "close")
        var ck = cookie(ctx)
        if (dev != null) ck = if (ck.isBlank()) "bt_a=$dev" else "$ck; bt_a=$dev"
        if (ck.isNotBlank()) c.setRequestProperty("Cookie", ck)
        return c
    }

    /** GET: testo della risposta, null se non raggiungibile o errore. */
    private fun get(ctx: Context, path: String, dev: String? = null): String? = try {
        val c = conn(ctx, path, dev, "GET")
        val code = c.responseCode
        if (code == 401) { c.disconnect(); throw Unauthorized() }
        val body = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
        c.disconnect()
        body
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    /** Comando: null se riuscito, altrimenti il motivo. */
    fun post(ctx: Context, path: String, dev: String? = null): String? = try {
        val c = conn(ctx, path, dev, "POST")
        c.doOutput = true
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        val code = c.responseCode
        val body = try { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } } catch (e: Exception) { null }
        c.disconnect()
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
    } catch (e: Exception) { "relay non raggiungibile" }

    // ── letture ──────────────────────────────────────────────

    fun list(ctx: Context): List<Dev>? {
        val raw = get(ctx, "/_list") ?: return null
        if (!raw.trimStart().startsWith("[")) return null
        val a = JSONArray(raw)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            val s = o.optJSONObject("sum") ?: JSONObject()
            fun num(k: String) = if (s.has(k) && !s.isNull(k)) s.optDouble(k).takeIf { !it.isNaN() } else null
            val id = o.optString("id")
            Dev(id, o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: id,
                o.optString("type").ifBlank { "other" }, o.optBoolean("online"), o.optBoolean("ok"),
                num("cur"), num("tgt"), num("hum"), s.optString("mode"),
                if (s.has("ch")) s.optBoolean("ch") else null, if (s.has("flame")) s.optBoolean("flame") else null,
                s.optBoolean("dhw"))
        }
    }

    /** Pulsanti degli Accessi dei cancelli in elenco. */
    fun gates(ctx: Context, devs: List<Dev>): List<Gate> {
        val out = mutableListOf<Gate>()
        for (d in devs.filter { it.type == "gate" && it.ok }) {
            val g = try { JSONObject(get(ctx, "/_gatedata?d=" + enc(d.id)) ?: continue) } catch (e: Exception) { continue }
            val az = g.optJSONObject("log")?.optJSONArray("azioni") ?: continue
            val st = g.optJSONObject("stati")
            val name = g.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: d.name
            val on = g.optBoolean("online", d.online)
            for (k in 0 until az.length()) {
                val a = az.getString(k)
                out += Gate(d.id, name, a, st?.optString(a)?.takeIf { it.isNotBlank() }, on)
            }
        }
        return out
    }

    private fun switchOn(ctx: Context, dev: String, name: String): Boolean? = try {
        val j = JSONObject(get(ctx, "/switch/" + enc(name), dev) ?: "")
        if (j.has("value")) j.optBoolean("value") else if (j.has("state")) j.optString("state") == "ON" else null
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    fun thermo(ctx: Context, dev: String) = Thermo(
        switchOn(ctx, dev, "Target mode"),
        switchOn(ctx, dev, "Boiler Central Heating enabled"),
        switchOn(ctx, dev, "Timer enable"))

    fun ac(ctx: Context, dev: String): Ac? = try {
        val j = JSONObject(get(ctx, "/data", dev) ?: "")
        fun n(k: String) = if (j.has(k) && !j.isNull(k)) j.optDouble(k).takeIf { !it.isNaN() } else null
        Ac(j.optString("mode", "off"), n("target"), n("current"), j.optString("fan", "auto"),
            j.optString("vswing", "Center"), j.optString("hswing", "Center"), j.optBoolean("has_hswing", true))
    } catch (e: Unauthorized) { throw e } catch (e: Exception) { null }

    // ── comandi ──────────────────────────────────────────────

    fun open(ctx: Context, g: Gate): String? =
        post(ctx, "/_gateopen?d=" + enc(g.dev) + "&azione=" + enc(g.azione) + "&utente=" + enc(who(ctx).ifBlank { "Orologio" }.take(15)))

    fun thermoTarget(ctx: Context, dev: String, v: Double) =
        post(ctx, "/number/" + enc("Target temperature proxy") + "/set?value=" + "%.2f".format(Locale.ROOT, v), dev)

    fun thermoSwitch(ctx: Context, dev: String, name: String, on: Boolean) =
        post(ctx, "/switch/" + enc(name) + if (on) "/turn_on" else "/turn_off", dev)

    private val CLIMATE = "/climate/" + enc("Haier hOn Climate") + "/set"
    fun acSet(ctx: Context, dev: String, q: String) = post(ctx, "$CLIMATE?$q", dev)
    fun acVane(ctx: Context, dev: String, vertical: Boolean, opt: String) =
        post(ctx, "/select/" + enc("Haier hOn Climate airflow " + if (vertical) "vertical" else "horizontal") + "/set?option=" + enc(opt), dev)
}

/** Numeri all'italiana: 20,62 */
fun d2(v: Double?) = if (v == null) "—" else "%.2f".format(Locale.ITALY, v)
fun d1(v: Double?) = if (v == null) "—" else "%.1f".format(Locale.ITALY, v).removeSuffix(",0")
