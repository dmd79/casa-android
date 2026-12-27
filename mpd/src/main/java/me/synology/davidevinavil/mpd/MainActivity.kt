package me.synology.davidevinavil.mpd

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Player.init(this)
        setContent {
            MaterialTheme {
                LaunchedEffect(Conf.screenOn) {
                    if (Conf.screenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                val nav = rememberSwipeDismissableNavController()
                Noted {
                    SwipeDismissableNavHost(navController = nav, startDestination = "player") {
                        composable("player") { PlayerScreen(nav) }
                        composable("volume") { VolumeScreen() }
                        composable("lyrics") { LyricsScreen() }
                        composable("queue") { QueueScreen() }
                        composable("menu") { MenuScreen(nav) }
                        composable("playlists") { PlaylistsScreen(nav) }
                        composable("radio") { RadioScreen(nav) }
                        composable("how") { HowScreen(nav) }
                        composable("folder/{d}") { FolderScreen(it.arguments?.getString("d") ?: "/", nav) }
                        composable("dz") { DeezerScreen(nav) }
                        composable("dz/{t}/{i}") { DzListScreen((it.arguments?.getString("t") ?: "") + "/" + (it.arguments?.getString("i") ?: "0"), nav) }
                        composable("dzadd") { DzAddScreen(nav) }
                        composable("dzsong") { DzSongScreen(nav) }
                        composable("outputs") { OutputsScreen() }
                        composable("settings") { SettingsScreen(nav) }
                        composable("clearcovers") { ClearCoversScreen(nav) }
                        composable("servers") { ServersScreen(nav) }
                        composable("server") { ServerScreen(nav) }
                        composable("scan") { ScanScreen(nav) }
                        composable("net") { NetScreen() }
                        composable("pick/{k}") { PickScreen(it.arguments?.getString("k") ?: "", nav) }
                        composable("pad/{k}") { PadScreen(it.arguments?.getString("k") ?: "", nav) }
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); Player.start(); lifecycleScope.launch { Upd.auto(applicationContext) } }
    override fun onResume() { super.onResume(); Upd.resume(this) }
    override fun onStop() { Player.stop(); super.onStop() }
}
