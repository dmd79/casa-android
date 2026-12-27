package me.synology.davidevinavil.casa.wear

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.compose.material.MaterialTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Stato condiviso delle schermate. */
object S {
    val devs = mutableStateOf<List<Dev>?>(null)
    val gates = mutableStateOf<List<Gate>>(emptyList())
    val err = mutableStateOf<String?>(null)
    val login = mutableStateOf(true)
    /** app in primo piano: solo allora si rileggono i valori */
    val fg = mutableStateOf(false)
    /** cresce a ogni notifica push: le pagine aperte rileggono subito */
    val tick = mutableStateOf(0)

    /** Rilegge dispositivi e (se richiesto) Accessi e riquadro. */
    suspend fun load(ctx: Context, withGates: Boolean = true) = withContext(Dispatchers.IO) {
        if (!Api.hasLogin(ctx) && !AuthSync.pull(ctx)) { login.value = false; AuthSync.ask(ctx); return@withContext }
        try {
            val l = Api.list(ctx)
            if (l == null) { err.value = "relay non raggiungibile"; return@withContext }
            login.value = true
            err.value = null
            devs.value = l
            if (!withGates) return@withContext
            // un cancello per volta sarebbe lento: tutti insieme
            val g = coroutineScope { l.filter { it.type == "gate" && it.ok }.map { d -> async { Api.gates(ctx, d) } }.awaitAll() }.flatten()
            gates.value = g
            GateTile.store(ctx, g)
        } catch (e: Api.Unauthorized) {
            // sessione scaduta: si chiede quella nuova al telefono
            login.value = false
            AuthSync.ask(ctx)
        }
    }

    fun gatesJson(l: List<Gate>) = JSONArray().apply {
        l.forEach { put(JSONObject().put("d", it.dev).put("n", it.devName).put("a", it.azione).put("s", it.stato ?: "").put("o", it.online)) }
    }.toString()

    fun parseGates(raw: String?): List<Gate> = try {
        val a = JSONArray(raw ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Gate(it.getString("d"), it.optString("n"), it.getString("a"), it.optString("s").ifBlank { null }, it.optBoolean("o", true)) } }
    } catch (e: Exception) { emptyList() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // all'avvio subito l'ultimo elenco degli Accessi (poi si rilegge)
        if (S.gates.value.isEmpty()) S.gates.value = S.parseGates(Api.prefs(this).getString("gates", null))
        if (S.devs.value == null) S.devs.value = Api.cachedList(this)
        // aperta da un riquadro: direttamente la pagina del dispositivo ("thermo/<id>", "ac/<id>")
        val open = intent.getStringExtra("open")
        setContent {
            MaterialTheme {
                val nav = rememberSwipeDismissableNavController()
                androidx.compose.runtime.LaunchedEffect(Unit) {
                    // fuori dall'elenco l'elenco non rilegge: valori freschi per la pagina aperta
                    if (open != null) S.load(applicationContext, withGates = open.startsWith("gate/"))
                }
                // aperta da un riquadro o da una complicazione: la pagina e' la prima della pila,
                // cosi' lo scorrimento indietro chiude l'app e torna subito al riquadro
                SwipeDismissableNavHost(navController = nav, startDestination = if (open != null) "open" else "home") {
                    composable("open") {
                        val r = open ?: ""
                        val a = r.substringAfter("/")
                        when (r.substringBefore("/")) {
                            "gate" -> GateScreen(a)
                            "thermo" -> ThermoScreen(a)
                            "ac" -> AcScreen(a, nav)
                            "sens" -> SensScreen(a)
                            "cam" -> CamLiveScreen(a)
                            "acmode" -> AcModeScreen(a, nav)
                            "gates" -> GatesScreen(nav)
                            "group" -> GroupScreen(a, nav)
                            else -> Home(nav)
                        }
                    }
                    composable("home") { Home(nav) }
                    composable("gate/{k}") { GateScreen(it.arguments?.getString("k") ?: "") }
                    composable("thermo/{id}") { ThermoScreen(it.arguments?.getString("id") ?: "") }
                    composable("ac/{id}") { AcScreen(it.arguments?.getString("id") ?: "", nav) }
                    composable("homelist") { HomeListScreen() }
                    composable("cams") { CamGroupScreen(nav) }
                    composable("gates") { GatesScreen(nav) }
                    composable("cam/{k}") { CamLiveScreen(it.arguments?.getString("k") ?: "") }
                    composable("settings") { SettingsScreen(nav) }
                    composable("diag") { DiagScreen() }
                    composable("homecfg") { HomeCfgScreen(nav) }
                    composable("hcitem/{k}") { HomeItemScreen(it.arguments?.getString("k") ?: "", nav) }
                    composable("hcadd/{g}") { HomeAddScreen(it.arguments?.getString("g")?.takeIf { g -> g != "-" }, nav) }
                    composable("hcgroup/{id}") { HomeGroupScreen(it.arguments?.getString("id") ?: "", nav) }
                    composable("ugroup/{id}") { UGroupScreen(it.arguments?.getString("id") ?: "", nav) }
                    composable("sens/{id}") { SensScreen(it.arguments?.getString("id") ?: "") }
                    composable("group/{k}") { GroupScreen(it.arguments?.getString("k") ?: "", nav) }
                    composable("actimer/{id}") { AcTimerScreen(it.arguments?.getString("id") ?: "", nav) }
                    composable("acmode/{id}") { AcModeScreen(it.arguments?.getString("id") ?: "", nav) }
                    composable("acfan/{id}") { AcFanScreen(it.arguments?.getString("id") ?: "", nav) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        S.fg.value = true
        Alone.start(this)
        PhoneFg.tell(this, true)
        // a ogni apertura: ultimi dati mandati dal telefono (accesso, sensori dei condizionatori)
        lifecycleScope.launch { AuthSync.pull(applicationContext) }
    }
    override fun onResume() { super.onResume(); Upd.resume(this) }
    override fun onStop() { S.fg.value = false; Alone.stop(); PhoneFg.tell(this, false); super.onStop() }
}

/**
 * Al telefono: app aperta e visibile, o chiusa. Il telefono gira le notifiche
 * push all'orologio solo mentre e' aperta (ad app chiusa l'orologio non si sveglia;
 * all'apertura si rilegge tutto).
 */
object PhoneFg {
    fun tell(ctx: android.content.Context, on: Boolean) {
        val c = ctx.applicationContext
        try {
            com.google.android.gms.wearable.Wearable.getNodeClient(c).connectedNodes.addOnSuccessListener { l ->
                l.forEach { n -> com.google.android.gms.wearable.Wearable.getMessageClient(c).sendMessage(n.id, "/casa/fg", (if (on) "1" else "0").toByteArray()) }
            }
        } catch (e: Exception) { }
    }
}
