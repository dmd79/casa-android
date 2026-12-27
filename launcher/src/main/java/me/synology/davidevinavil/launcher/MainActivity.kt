package me.synology.davidevinavil.launcher

import android.app.Activity
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TEAL = Color(0xFF5DCAA5)
private val TEAL_D = Color(0xFF085041)
private val BG = Color(0xFF2C2C2C)
private val GREY = Color(0xFFB3B3B3)

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Batt.schedule(this)
        setContent {
            MaterialTheme {
                val nav = rememberSwipeDismissableNavController()
                SwipeDismissableNavHost(navController = nav, startDestination = "home") {
                    composable("home") { Home { nav.navigate("pick/$it") } }
                    composable("pick/{i}") { Pick(it.arguments?.getString("i")?.toIntOrNull() ?: 0) { nav.popBackStack() } }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); lifecycleScope.launch { Upd.auto(applicationContext) } }
    override fun onResume() { super.onResume(); Upd.resume(this) }
}

/**
 * Tocco su un "+" della scheda: la scelta per quel posto, poi si torna alla scheda.
 * A parte, perche' MainActivity gia' aperta tornerebbe davanti senza dire quale posto.
 */
class PickActivity : ComponentActivity() {
    private var slot by mutableIntStateOf(0)
    private fun read(i: android.content.Intent) { slot = i.getIntExtra("slot", 0).coerceIn(0, SLOTS - 1) }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        read(intent)
        setContent { MaterialTheme { androidx.compose.runtime.key(slot) { Pick(slot) { finish() } } } }
    }
    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i); read(i) }
}

@Composable
private fun AppIcon(comp: ComponentName) {
    val ctx = LocalContext.current
    val b by produceState<Bitmap?>(null, comp) { value = withContext(Dispatchers.IO) { Apps.icon(ctx, comp, 72) } }
    val x = b
    if (x != null) Image(x.asImageBitmap(), null, Modifier.size(28.dp)) else Spacer(Modifier.size(28.dp))
}

@Composable
private fun Item(text: String, sub: String? = null, value: String? = null, on: Boolean = false, icon: (@Composable () -> Unit)? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(if (on) TEAL_D else BG).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { icon(); Spacer(Modifier.width(10.dp)) }
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 11.sp, color = GREY, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), fontSize = 12.sp, color = TEAL)
    }

@Composable
private fun Info(t: String) = Text(t, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), fontSize = 12.sp, color = GREY, textAlign = TextAlign.Center)

@Composable
private fun Page(title: String, content: ScalingLazyListScope.() -> Unit) {
    val st = rememberScalingLazyListState(initialCenterItemIndex = 2)
    Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = st) }) {
        ScalingLazyColumn(Modifier.fillMaxSize(), state = st) {
            item { Text(title, Modifier.padding(bottom = 4.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium) }
            content()
        }
    }
}

/** I sei posti, nell'ordine della scheda (dall'alto, da sinistra a destra). */
@Composable
private fun Home(pick: (Int) -> Unit) {
    val ctx = LocalContext.current
    var n by remember { mutableIntStateOf(0) }
    var slots by remember { mutableStateOf<List<App?>>(List(SLOTS) { null }) }
    LaunchedEffect(n) { slots = withContext(Dispatchers.IO) { Apps.slots(ctx) } }
    // anche tornando da un'altra app (una potrebbe essere stata disinstallata)
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { n++; onPauseOrDispose { } }
    Page("Le mie app") {
        items((0 until SLOTS).toList()) { i ->
            val a = slots[i]
            Item(a?.label ?: "Scegli app", value = "${i + 1}", icon = { if (a != null) AppIcon(a.comp) else Icon(painterResource(R.drawable.ic_add), null, Modifier.size(28.dp).padding(4.dp), tint = GREY) }) { pick(i) }
        }
        item { Info("Per aggiungere la scheda: scorri di lato dal quadrante, tieni premuto e tocca +") }
        item { Item("Aggiornamento app", Upd.msg.value ?: "tocca per controllare", on = Upd.avail.value) { (ctx as? Activity)?.let(Upd::start) } }
        item { Info("App Launcher ${BuildConfig.VERSION_NAME}") }
    }
}

@Composable
private fun Pick(slot: Int, done: () -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState<List<App>?>(null) { value = withContext(Dispatchers.IO) { Apps.installed(ctx) } }
    val used = remember { Apps.slots(ctx) }
    Page("Posto ${slot + 1}") {
        val l = apps
        if (l == null) item { Info("leggo…") }
        else {
            if (used[slot] != null) item { Item("Lascia vuoto", icon = { Icon(painterResource(R.drawable.ic_delete), null, Modifier.size(28.dp).padding(4.dp), tint = GREY) }) { Apps.set(ctx, slot, null); done() } }
            items(l) { a ->
                val at = used.indexOfFirst { it?.comp == a.comp }
                Item(a.label, value = if (at >= 0) "${at + 1}" else null, on = at == slot, icon = { AppIcon(a.comp) }) { Apps.set(ctx, slot, a.comp); done() }
            }
        }
    }
}
