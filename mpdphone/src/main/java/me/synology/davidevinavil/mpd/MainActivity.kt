package me.synology.davidevinavil.mpd

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Pagine aperte, una sopra l'altra: "home", "now", "queue", "files:<cartella>", ... */
class Nav {
    val stack = mutableStateListOf("home")
    val top get() = stack.last()
    fun go(r: String) { if (top != r) stack += r }
    fun back(): Boolean { if (stack.size <= 1) return false; stack.removeAt(stack.lastIndex); return true }
}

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
