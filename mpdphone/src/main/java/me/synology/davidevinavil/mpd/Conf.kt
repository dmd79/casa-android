package me.synology.davidevinavil.mpd

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Un player MPD in rete. */
data class Server(val id: String, val name: String = "", val host: String = "", val port: Int = 6600, val pass: String = "",
                  val deezer: Boolean = true, val dzPort: Int = 6611) {
    val label get() = name.ifBlank { host.ifBlank { "Nuovo player" } }
}

enum class Theme(val label: String) { SYSTEM("Come il sistema"), LIGHT("Chiaro"), DARK("Scuro") }

/** Impostazioni salvate sul telefono. */
object Conf {
    private lateinit var p: SharedPreferences
    var servers by mutableStateOf<List<Server>>(emptyList()); private set
    var active by mutableStateOf<String?>(null); private set
    var theme by mutableStateOf(Theme.SYSTEM); private set
    var cover by mutableStateOf(true); private set
    /** passo dei tasti avanti/indietro veloce, in secondi */
    var seek by mutableStateOf(10); private set
    /** stop nella schermata in riproduzione: tasto in basso e/o tenendo premuto play/pausa */
    var stopKey by mutableStateOf(true); private set
    var stopHold by mutableStateOf(true); private set
    /** notifica come player con l'app chiusa */
    var notify by mutableStateOf(true); private set

    val server get() = servers.firstOrNull { it.id == active } ?: servers.firstOrNull()

    fun init(ctx: Context) {
        if (::p.isInitialized) return
        p = ctx.applicationContext.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        servers = parse(p.getString("servers", "[]"))
        active = p.getString("active", null)
        theme = Theme.entries.firstOrNull { it.name == p.getString("theme", null) } ?: Theme.SYSTEM
        cover = p.getBoolean("cover", true); seek = p.getInt("seek", 10)
        stopKey = p.getBoolean("stopKey", true); stopHold = p.getBoolean("stopHold", true); notify = p.getBoolean("notify", true)
    }

    fun parse(s: String?): List<Server> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Server(it.getString("id"), it.optString("name"), it.optString("host"), it.optInt("port", 6600), it.optString("pass"),
                it.optBoolean("deezer", true), it.optInt("dzPort", 6611)) } }
    } catch (e: Exception) { emptyList() }

    fun json(l: List<Server>) = JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("port", it.port).put("pass", it.pass).put("deezer", it.deezer).put("dzPort", it.dzPort) }).toString()

    private fun store(l: List<Server>) { servers = l; p.edit().putString("servers", json(l)).apply() }
    fun save(s: Server) { store(if (servers.any { it.id == s.id }) servers.map { if (it.id == s.id) s else it } else servers + s); use(s.id) }
    fun delete(id: String) { store(servers.filter { it.id != id }); if (active == id) use(servers.firstOrNull()?.id) }
    fun use(id: String?) { active = id; p.edit().putString("active", id).apply() }
    fun theme(v: Theme) { theme = v; p.edit().putString("theme", v.name).apply() }
    fun cover(v: Boolean) { cover = v; p.edit().putBoolean("cover", v).apply() }
    fun seek(v: Int) { seek = v; p.edit().putInt("seek", v).apply() }
    fun stopKey(v: Boolean) { stopKey = v; p.edit().putBoolean("stopKey", v).apply() }
    fun stopHold(v: Boolean) { stopHold = v; p.edit().putBoolean("stopHold", v).apply() }
    fun notify(v: Boolean) { notify = v; p.edit().putBoolean("notify", v).apply() }
}
