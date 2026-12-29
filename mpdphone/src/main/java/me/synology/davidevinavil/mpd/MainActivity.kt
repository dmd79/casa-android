package me.synology.davidevinavil.mpd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.mutableStateListOf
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

/** Pagine aperte, una sopra l'altra: "home", "now", "queue", "files:<cartella>", ... */
class Nav {
    val stack = mutableStateListOf("home")
    val top get() = stack.last()
    val inSettings get() = top.substringBefore(':') in SETTINGS
    /** Una pagina gia' aperta passa in cima invece di raddoppiarsi: tornando indietro non si ripassa due volte dalla stessa. */
    fun go(r: String) {
        if (top == r) return
        if (r == "home") { home(); return }
        if (r == "settings") stack.removeAll { it.substringBefore(':') in SETTINGS } else stack.remove(r)
        stack += r
    }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun back(): Boolean { if (stack.size <= 1) return false; stack.removeAt(stack.lastIndex); return true }
}

private val SETTINGS = setOf("settings", "servers", "scan", "spectrum", "oled", "outputs", "watchlog", "newserver", "server")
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

@Composable
fun App(nav: Nav, exit: () -> Unit) {
    BackHandler { if (!nav.back()) exit() }
    if (DzAdd.what != null) DzAddSheet()
    // ogni pagina aperta ritrova il punto dov'era; quelle chiuse si dimenticano
    val keep = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val old = androidx.compose.runtime.remember { mutableSetOf<String>() }
    val open = nav.stack.toSet()
    androidx.compose.runtime.LaunchedEffect(open) { (old - open).forEach { keep.removeState(it) }; old.clear(); old += open }
    Box(Modifier.fillMaxSize()) {
        androidx.compose.runtime.CompositionLocalProvider(LocalNav provides nav) { keep.SaveableStateProvider(nav.top) { Screen(nav) } }
        Note(Modifier.align(Alignment.TopCenter))
    }
}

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
        r == "home" -> HomeScreen(nav)
        r == "now" -> NowScreen(nav)
        r == "lyrics" -> LyricsScreen(nav)
        r == "queue" -> QueueScreen(nav)
        r.startsWith("files:") -> FilesScreen(r.removePrefix("files:"), nav)
        r == "search" -> SearchScreen(nav)
        r == "dz" -> DeezerScreen(nav)
        r == "dzalbums" -> DzAlbumsScreen(nav)
        r == "dzsearch" -> DzSearchScreen(nav)
        r.startsWith("dz:") -> DzListScreen(r.removePrefix("dz:"), nav)
        r == "settings" -> SettingsScreen(nav)
        r == "servers" -> ServersScreen(nav)
        r == "scan" -> ScanScreen(nav)
        r == "spectrum" -> SpectrumScreen(nav)
        r == "oled" -> OledScreen(nav)
        r == "outputs" -> OutputsScreen(nav)
        r == "watchlog" -> WatchLogScreen(nav)
        r.startsWith("newserver:") -> ServerScreen("", nav, r.removePrefix("newserver:"))
        r.startsWith("server:") -> ServerScreen(r.removePrefix("server:"), nav)
        else -> HomeScreen(nav)
    }
}
