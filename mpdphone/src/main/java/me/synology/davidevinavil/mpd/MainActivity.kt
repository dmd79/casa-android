package me.synology.davidevinavil.mpd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Dove si e'. Ogni sezione in alto ha le sue pagine, una sopra l'altra, e si ritrova com'era;
 * "stage" e' il player a tutto schermo ("now" copertina e spettro, "lyrics" testo), sopra le sezioni.
 * Indietro torna sempre dove si era.
 */
class Nav {
    var tab by mutableStateOf("queue"); private set
    var stage by mutableStateOf<String?>(null); private set
    private val stacks = TABS.associate { it.id to mutableStateListOf(it.id) }
    private val past = mutableStateListOf<Pair<String, String?>>()
    private val here get() = stacks.getValue(tab)
    val top get() = stage ?: here.last()
    val pages get() = stacks.values.flatten().toSet() + listOfNotNull(stage)

    private fun family(r: String) = when { r in stacks -> r; r.startsWith("files:") -> "files:"; r.startsWith("dz") -> "dz"; r.startsWith("list:") -> "lists"; else -> "settings" }
    private fun leave() { val e = tab to stage; past.remove(e); past += e }

    fun go(r: String) {
        if (r == "now" || r == "lyrics") { if (stage == null) leave(); stage = r; return }
        if (r == "oled") { Section.now = "dis"; go("settings"); return }
        val f = family(r); val same = stage == null && f == tab
        if (!same) { leave(); stage = null; tab = f }
        if (r == f) { if (same || r == "settings") while (here.size > 1) here.removeAt(here.lastIndex) } else { here.remove(r); here += r }
    }
    /** Dal player agli elenchi. */
    fun close() { if (stage == null) return; stage = null; if (past.lastOrNull() == tab to null) past.removeAt(past.lastIndex) }
    fun back(): Boolean {
        if (stage == null && here.size > 1) { here.removeAt(here.lastIndex); return true }
        val p = past.lastOrNull()
        if (p != null) { past.removeAt(past.lastIndex); tab = p.first; stage = p.second; return true }
        if (stage != null) { stage = null; return true }
        if (tab != "queue") { tab = "queue"; return true }
        return false
    }
}

val LocalNav = androidx.compose.runtime.staticCompositionLocalOf { Nav() }

class MainActivity : ComponentActivity() {
    private val nav = Nav()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge()
        Player.init(this)
        setContent { MpdTheme { App(nav) { finish() } } }
        lifecycleScope.launch { Upd.auto(this@MainActivity) }
        // permesso per la notifica come player (Android 13+): chiesto una volta
        if (android.os.Build.VERSION.SDK_INT >= 33 && Conf.notify && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onStart() { super.onStart(); Player.shown(true) }
    override fun onStop() {
        super.onStop()
        // musica che suona: la notifica tiene il collegamento (si avvia ora, l'app e' appena stata a schermo)
        if (Player.status.going) Notify.start(this)
        Player.shown(false)
    }
    override fun onResume() {
        super.onResume(); Upd.resume(this)
        // l'orologio e' gia' passato di qui: una volta sola si chiede di poter lavorare a schermo spento
        val p = getSharedPreferences("tunnel", MODE_PRIVATE)
        if (!p.getBoolean("asked", false) && Tunnel.lines(this).isNotEmpty() && !Tunnel.free(this)) { p.edit().putBoolean("asked", true).apply(); askFree(this) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun App(nav: Nav, exit: () -> Unit) {
    BackHandler { if (!nav.back()) exit() }
    // ogni pagina aperta ritrova il punto dov'era; quelle chiuse si dimenticano
    val keep = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val old = androidx.compose.runtime.remember { mutableSetOf<String>() }
    val open = nav.pages
    androidx.compose.runtime.LaunchedEffect(open) { (old - open).forEach { keep.removeState(it) }; old.clear(); old += open }
    // ore e batteria leggibili: chiare sul player, che e' scuro, e col tema scuro
    val act = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    val view = androidx.compose.ui.platform.LocalView.current
    val dark = pal.dark; val night = nav.stage == "now"
    androidx.compose.runtime.LaunchedEffect(dark, night) { act?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view).apply { isAppearanceLightStatusBars = !dark && !night; isAppearanceLightNavigationBars = !dark } } }
    val typing = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    androidx.compose.runtime.CompositionLocalProvider(LocalNav provides nav) {
        Box(Modifier.fillMaxSize().background(pal.bg)) {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().imePadding()) {
                val warn = PureBit.ora?.warn.orEmpty().takeIf { PureBit.on }.orEmpty()
                if (warn.isNotEmpty()) DacBar(warn, PureBit.ora?.dac == "bloccato") { Section.now = "aud"; nav.go("settings") }
                androidx.compose.foundation.layout.Column(Modifier.weight(1f).then(if (warn.isNotEmpty()) Modifier.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.statusBars) else Modifier)) {
                    if (nav.stage == null) Tabs(nav)
                    Box(Modifier.weight(1f)) { keep.SaveableStateProvider(nav.top) { Screen(nav) } }
                    if (!typing) PlayBar(nav)
                }
            }
            Note(Modifier.align(Alignment.TopCenter))
        }
        if (DzAdd.what != null) DzAddSheet()
        Dia.now?.invoke()
    }
}

/** Il DAC non risponde: in alto finche' non si risolve; toccandola, le impostazioni. */
@Composable
private fun DacBar(t: String, stuck: Boolean, open: () -> Unit) =
    Text(t, color = if (stuck) Color.White else Color(0xFF241C00), fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().background(if (stuck) Color(0xFFC01C28) else Color(0xFFE5A50A)).clickable(onClick = open).statusBarsPadding().padding(horizontal = 14.dp, vertical = 11.dp).semantics { liveRegion = LiveRegionMode.Polite })

/** Com'e' andata l'ultima azione: su tutte le pagine, in alto per non coprire i comandi. */
@Composable
private fun Note(m: Modifier) {
    val t = Player.note ?: return
    Row(m.statusBarsPadding().padding(start = 24.dp, end = 24.dp, top = 72.dp).shadow(8.dp, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
        .background(if (Player.noteOk) Color(0xFF0F6E56) else Color(0xFF8A2F1B)).padding(horizontal = 18.dp, vertical = 12.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (Player.noteOk) Icons.Filled.Check else Icons.Filled.Info, null, Modifier.size(20.dp), tint = Color.White)
        Text(t, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun Screen(nav: Nav) {
    val r = nav.top
    when {
        r == "now" -> NowScreen(nav)
        r == "lyrics" -> LyricsScreen(nav)
        r.startsWith("files:") -> FilesScreen(r.removePrefix("files:"), nav)
        r == "lists" -> ListsScreen(nav)
        r.startsWith("list:") -> ListScreen(r.removePrefix("list:"), nav)
        r == "radio" -> RadioScreen(nav)
        r == "search" -> SearchScreen(nav)
        r == "dz" -> DeezerScreen(nav)
        r == "dzsearch" -> DzSearchScreen(nav)
        r.startsWith("dz:") -> DzListScreen(r.removePrefix("dz:"), nav)
        r == "settings" -> SettingsScreen(nav)
        r == "missing" -> MissingScreen(nav)
        r == "servers" -> ServersScreen(nav)
        r == "scan" -> ScanScreen(nav)
        r == "watchlog" -> WatchLogScreen(nav)
        r.startsWith("newserver:") -> ServerScreen("", nav, r.removePrefix("newserver:"))
        r.startsWith("server:") -> ServerScreen(r.removePrefix("server:"), nav)
        else -> QueueScreen(nav)
    }
}
