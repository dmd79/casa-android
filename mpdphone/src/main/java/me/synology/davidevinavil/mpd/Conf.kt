package me.synology.davidevinavil.mpd

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
    /** sezioni tolte dalla barra in alto */
    var hidden by mutableStateOf<Set<String>>(emptySet()); private set
    /** Deezer a icone o a elenco */
    var dzGrid by mutableStateOf(true); private set
    /** la coda segue il brano in corso */
    var center by mutableStateOf(true); private set
    /** stop anche tenendo premuto play/pausa */
    var stopHold by mutableStateOf(true); private set
    /** menu delle impostazioni in verticale (elenco, poi la pagina) invece che in alto */
    var menuList by mutableStateOf(false); private set
    /** scarica in anticipo tutte le copertine della libreria */
    var coverPre by mutableIntStateOf(0); private set  // 0 no, 1 solo piccole, 2 anche grandi
    /** notifica come player con l'app chiusa */
    var notify by mutableStateOf(true); private set

    /** in riproduzione: solo copertina, solo spettro, tutti e due, spettro sopra la copertina (si cambia toccandola) */
    var spMode by mutableStateOf(SpMode.BOTH); private set
    var spType by mutableStateOf(1); private set
    var spBars by mutableStateOf(32); private set
    var spColor by mutableStateOf(0); private set
    var spLook by mutableStateOf(0); private set
    /** quadrante delle lancette chiaro */
    var spLight by mutableStateOf(true); private set
    var spLamp by mutableStateOf(0); private set
    var spBase by mutableStateOf(0); private set
    /** testi: grandezza (0-3), al centro, spettro dietro */
    var lySize by mutableStateOf(1); private set
    var lyCenter by mutableStateOf(false); private set
    var lySpec by mutableStateOf(false); private set
    /** quanto coprono le barre sopra la copertina, per cento */
    var spAlpha by mutableStateOf(85); private set

    val server get() = servers.firstOrNull { it.id == active } ?: servers.firstOrNull()

    fun init(ctx: Context) {
        if (::p.isInitialized) return
        p = ctx.applicationContext.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        servers = parse(p.getString("servers", "[]"))
        active = p.getString("active", null)
        theme = Theme.entries.firstOrNull { it.name == p.getString("theme", null) } ?: Theme.SYSTEM
        cover = p.getBoolean("cover", true); seek = p.getInt("seek", 10)
        hidden = p.getStringSet("hidden", emptySet())!!.toSet(); dzGrid = p.getBoolean("dzGrid", true); center = p.getBoolean("center", true); stopHold = p.getBoolean("stopHold", true); menuList = p.getBoolean("menuList", false); coverPre = p.getInt("coverPre", if (p.getBoolean("coverAll", false)) 1 else 0); notify = p.getBoolean("notify", true)
        spMode = SpMode.entries.firstOrNull { it.name == p.getString("spMode", null) } ?: SpMode.BOTH
        spType = p.getInt("spType", 1).coerceIn(0, SP_STYLES.size - 1); spBars = p.getInt("spBars", 32).let { if (it in BARS) it else 32 }
        spColor = p.getInt("spTint", 0).coerceIn(0, SP_COLORS.size - 1); spAlpha = p.getInt("spAlpha", 85).coerceIn(20, 100)
        spLook = p.getInt("spLook", 0).coerceIn(0, 2); spLight = p.getBoolean("spLight", true); spLamp = p.getInt("spLamp", 0).coerceIn(0, 3); spBase = p.getInt("spBase", 0).coerceIn(0, 2)
        lySize = p.getInt("lySize", 1).coerceIn(0, 3); lyCenter = p.getBoolean("lyCenter", false); lySpec = p.getBoolean("lySpec", false)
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
    fun hidden(v: Set<String>) { hidden = v; p.edit().putStringSet("hidden", v).apply() }
    fun dzGrid(v: Boolean) { dzGrid = v; p.edit().putBoolean("dzGrid", v).apply() }
    fun center(v: Boolean) { center = v; p.edit().putBoolean("center", v).apply() }
    fun menuList(v: Boolean) { menuList = v; p.edit().putBoolean("menuList", v).apply() }
    fun coverPre(v: Int) { coverPre = v; p.edit().putInt("coverPre", v).apply() }
    fun stopHold(v: Boolean) { stopHold = v; p.edit().putBoolean("stopHold", v).apply() }
    fun spMode(v: SpMode) { spMode = v; p.edit().putString("spMode", v.name).apply() }
    fun spType(v: Int) { spType = v; p.edit().putInt("spType", v).apply() }
    fun spBars(v: Int) { spBars = v; p.edit().putInt("spBars", v).apply() }
    fun spColor(v: Int) { spColor = v; p.edit().putInt("spTint", v).apply() }
    fun spLook(v: Int) { spLook = v; p.edit().putInt("spLook", v).apply() }
    fun spLight(v: Boolean) { spLight = v; p.edit().putBoolean("spLight", v).apply() }
    fun spLamp(v: Int) { spLamp = v; p.edit().putInt("spLamp", v).apply() }
    fun spBase(v: Int) { spBase = v; p.edit().putInt("spBase", v).apply() }
    fun lySize(v: Int) { lySize = v; p.edit().putInt("lySize", v).apply() }
    fun lyCenter(v: Boolean) { lyCenter = v; p.edit().putBoolean("lyCenter", v).apply() }
    fun lySpec(v: Boolean) { lySpec = v; p.edit().putBoolean("lySpec", v).apply() }
    fun spAlpha(v: Int) { spAlpha = v; p.edit().putInt("spAlpha", v).apply() }
    fun notify(v: Boolean) { notify = v; p.edit().putBoolean("notify", v).apply() }
}
