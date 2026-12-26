package me.synology.davidevinavil.mpd

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

data class Server(val id: String, val name: String = "", val host: String = "", val port: Int = 6600, val pass: String = "",
                  val deezer: Boolean = true, val dzPort: Int = 6611) {
    val label get() = name.ifBlank { host.ifBlank { "Nuovo player" } }
}

enum class Mode(val label: String) { AUTO("Automatica"), WIFI("Solo Wi-Fi orologio"), PHONE("Solo telefono") }
/** Dove si vede l'app "in funzione" mentre la musica suona. */
enum class Show(val label: String) { BOTH("Elenco e quadrante"), LIST("Solo elenco notifiche"), FACE("Solo nota sul quadrante"), NONE("No") }
enum class Crown(val label: String) { VOLUME("Volume"), SEEK("Avanzamento"), TRACK("Cambia brano"), NONE("Niente") }

/** Impostazioni, tutte modificabili dall'orologio. Ogni modifica si salva subito. */
object Conf {
    private lateinit var p: SharedPreferences
    var servers by mutableStateOf<List<Server>>(emptyList()); private set
    var active by mutableStateOf<String?>(null); private set
    var mode by mutableStateOf(Mode.AUTO); private set
    var crown by mutableStateOf(Crown.VOLUME); private set
    var step by mutableStateOf(2); private set
    var seek by mutableStateOf(10); private set
    var max by mutableStateOf(100); private set
    var vibra by mutableStateOf(true); private set
    var cover by mutableStateOf(true); private set
    /** copertine: false = all'apertura (si salvano quelle viste), true = tutte in cache (in sottofondo sul Wi-Fi) */
    var coverAll by mutableStateOf(false); private set
    var screenOn by mutableStateOf(false); private set
    var replace by mutableStateOf(true); private set
    var live by mutableStateOf(Show.BOTH); private set
    /** permesso delle notifiche gia' chiesto una volta */
    var asked by mutableStateOf(false); private set
    var radioDir by mutableStateOf("RADIO"); private set

    val server get() = servers.firstOrNull { it.id == active } ?: servers.firstOrNull()

    private inline fun <reified E : Enum<E>> en(k: String, d: E) = enumValues<E>().firstOrNull { it.name == p.getString(k, null) } ?: d

    fun init(ctx: Context) {
        if (::p.isInitialized) return
        p = ctx.applicationContext.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        servers = try {
            val a = JSONArray(p.getString("servers", "[]"))
            (0 until a.length()).map { i -> a.getJSONObject(i).let { Server(it.getString("id"), it.optString("name"), it.optString("host"), it.optInt("port", 6600), it.optString("pass"),
                it.optBoolean("deezer", true), it.optInt("dzPort", 6611)) } }
        } catch (e: Exception) { emptyList() }
        active = p.getString("active", null)
        mode = en("mode", Mode.AUTO); crown = en("crown", Crown.VOLUME)
        step = p.getInt("step", 2); seek = p.getInt("seek", 10); max = p.getInt("max", 100)
        vibra = p.getBoolean("vibra", true); cover = p.getBoolean("cover", true); coverAll = p.getBoolean("coverAll", false)
        screenOn = p.getBoolean("screenOn", false); replace = p.getBoolean("replace", true)
        live = en("live", Show.BOTH); asked = p.getBoolean("asked", false)
        radioDir = p.getString("radioDir", "RADIO") ?: "RADIO"
    }

    private fun store(l: List<Server>) {
        servers = l
        p.edit().putString("servers", JSONArray().apply {
            l.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("port", it.port).put("pass", it.pass).put("deezer", it.deezer).put("dzPort", it.dzPort)) }
        }.toString()).apply()
    }
    fun save(s: Server) { store(if (servers.any { it.id == s.id }) servers.map { if (it.id == s.id) s else it } else servers + s); use(s.id) }
    fun delete(id: String) { store(servers.filter { it.id != id }); if (active == id) use(servers.firstOrNull()?.id) }
    fun use(id: String?) { active = id; p.edit().putString("active", id).apply() }

    fun mode(v: Mode) { mode = v; p.edit().putString("mode", v.name).apply() }
    fun crown(v: Crown) { crown = v; p.edit().putString("crown", v.name).apply() }
    fun step(v: Int) { step = v; p.edit().putInt("step", v).apply() }
    fun seek(v: Int) { seek = v; p.edit().putInt("seek", v).apply() }
    fun max(v: Int) { max = v; p.edit().putInt("max", v).apply() }
    fun vibra(v: Boolean) { vibra = v; p.edit().putBoolean("vibra", v).apply() }
    fun cover(v: Boolean) { cover = v; p.edit().putBoolean("cover", v).apply() }
    fun coverAll(v: Boolean) { coverAll = v; p.edit().putBoolean("coverAll", v).apply() }
    fun screenOn(v: Boolean) { screenOn = v; p.edit().putBoolean("screenOn", v).apply() }
    fun replace(v: Boolean) { replace = v; p.edit().putBoolean("replace", v).apply() }
    fun live(v: Show) { live = v; p.edit().putString("live", v.name).apply() }
    fun asked() { asked = true; p.edit().putBoolean("asked", true).apply() }
    fun radioDir(v: String) { radioDir = v.trim().trim('/'); p.edit().putString("radioDir", radioDir).apply() }
}
