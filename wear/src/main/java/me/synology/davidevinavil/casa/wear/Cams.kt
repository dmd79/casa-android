package me.synology.davidevinavil.casa.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Telecamere: elenco e cache delle anteprime (dal relay, piccole). */
object Cams {
    val list = mutableStateOf<List<Pair<String, String>>>(emptyList())
    val ptz = mutableStateOf<Set<String>>(emptySet())
    val thumbs = mutableStateMapOf<String, Bitmap>()
    private var listT = 0L

    suspend fun load(ctx: Context) = withContext(Dispatchers.IO) {
        if (list.value.isEmpty()) list.value = Api.cachedCams(ctx)
        if (System.currentTimeMillis() - listT < 120_000 && list.value.isNotEmpty()) return@withContext
        Api.cams(ctx)?.let { list.value = it; listT = System.currentTimeMillis() }
        ptz.value = Api.ptzCams(ctx)
    }

    suspend fun thumb(ctx: Context, cam: String) = withContext(Dispatchers.IO) {
        Api.snap(ctx, cam, 180)?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { thumbs[cam] = it } }
    }
}

/** Gruppo Telecamere: anteprime che si rinnovano ogni pochi secondi; tocco = dal vivo. */
@Composable
fun CamGroupScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val l by Cams.list
    Poll(6000) {
        Cams.load(ctx)
        if (nav.currentDestination?.route == "cams") Cams.list.value.forEach { Cams.thumb(ctx, it.first) }
    }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 6) {
            Text("Telecamere", color = GREY, fontSize = 13.sp)
            if (l.isEmpty()) Text("…", color = GREY)
            l.forEach { (k, n) ->
                val b = Cams.thumbs[k]
                Box(Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(16.dp)).background(BG2)
                    .clickable { nav.navigate("cam/$k") }) {
                    if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Color(0x55000000)))
                    Text(n, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    if (k in Cams.ptz.value) Text("PTZ", Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 8.dp), color = CYAN, fontSize = 9.sp)
                }
            }
        }
    }
}

/**
 * Dal vivo: con il telefono collegato le immagini le prepara lui (piccole,
 * una dopo l'altra, dal Bluetooth); senza telefono si leggono dal relay,
 * piu' lente. Tocco = frecce PTZ per 4 secondi; corona = telecamera vicina.
 */
@Composable
fun CamLiveScreen(start: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val l by Cams.list
    var cam by remember { mutableStateOf(start) }
    var img by remember { mutableStateOf<Bitmap?>(Cams.thumbs[start]) }
    var fps by remember { mutableStateOf(0f) }
    var showPtz by remember { mutableStateOf(0L) }
    var msg by remember { mutableStateOf<String?>(null) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { Cams.load(ctx); fr.requestFocus() }
    val name = l.firstOrNull { it.first == cam }?.second ?: cam
    val fg by S.fg

    // sorgente delle immagini
    DisposableEffect(cam, fg) {
        if (!fg) return@DisposableEffect onDispose { }
        val mc = Wearable.getMessageClient(ctx)
        var times = ArrayDeque<Long>()
        var last = 0L
        fun got(b: Bitmap) {
            img = b
            val now = System.currentTimeMillis(); last = now
            times.addLast(now); while (times.size > 1 && now - times.first() > 3000) times.removeFirst()
            fps = if (times.size > 1) (times.size - 1) * 1000f / (now - times.first()).coerceAtLeast(1) else 0f
        }
        val lis = MessageClient.OnMessageReceivedListener { e ->
            if (e.path != "/casa/cam/f") return@OnMessageReceivedListener
            val d = e.data; val n = d[0].toInt()
            if (String(d, 1, n) != cam) return@OnMessageReceivedListener
            BitmapFactory.decodeByteArray(d, 1 + n, d.size - 1 - n)?.let { got(it) }
        }
        mc.addListener(lis)
        val job = scope.launch {
            // Wi-Fi dell'orologio: immagini dirette dal relay, grandi e veloci (niente giro dal telefono)
            val wf = Wifi.get(ctx, "telecamera", 5000)
            if (wf != null) {
                try {
                    var miss = 0
                    while (miss < 5) {
                        val t0 = System.currentTimeMillis()
                        val b = withContext(Dispatchers.IO) {
                            try { wf.open(ctx, "/frigate/api/" + Api.enc(cam) + "/latest.jpg?height=456", 3000, 4000).run { if (responseCode == 200) inputStream.use { it.readBytes() } else null } } catch (e: Exception) { null }
                        }
                        val bm = b?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
                        if (bm != null) { got(bm); miss = 0 } else miss++
                        // al massimo ~12 immagini al secondo
                        delay((83 - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
                    }
                } finally { wf.release() }
                // il Wi-Fi non porta piu' immagini: si passa al telefono, come prima
            }
            val node = try { Wearable.getNodeClient(ctx).connectedNodes.await().firstOrNull()?.id } catch (e: Exception) { null }
            if (node != null) try { mc.sendMessage(node, "/casa/cam/start", cam.toByteArray()).await() } catch (e: Exception) { }
            var k = 0
            while (true) {
                // telefono collegato: un "ci sono" ogni 3 s; se le immagini non arrivano, si legge dal relay
                if (node != null && k++ % 6 == 0) try { mc.sendMessage(node, "/casa/cam/keep", ByteArray(0)).await() } catch (e: Exception) { }
                if (System.currentTimeMillis() - last > 3000) {
                    withContext(Dispatchers.IO) { Api.snap(ctx, cam, 360) }?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { got(it) } }
                    delay(400)
                } else delay(500)
            }
        }
        onDispose {
            job.cancel(); mc.removeListener(lis)
            scope.launch {
                try { Wearable.getNodeClient(ctx).connectedNodes.await().forEach { mc.sendMessage(it.id, "/casa/cam/stop", ByteArray(0)) } } catch (e: Exception) { }
            }
        }
    }
    // frecce: spariscono da sole dopo 4 s senza tocchi
    LaunchedEffect(showPtz) { if (showPtz > 0) { delay(4000); if (System.currentTimeMillis() - showPtz >= 3900) showPtz = 0 } }
    LaunchedEffect(msg) { if (msg != null) { delay(2500); msg = null } }

    Scaffold(timeText = { TimeText() }) {
        Box(Modifier.fillMaxSize().background(Color.Black)
            .crown(fr) { n ->
                if (l.size > 1) {
                    val i = l.indexOfFirst { it.first == cam }.coerceAtLeast(0)
                    cam = l[(i + n).mod(l.size)].first; img = Cams.thumbs[cam]; fps = 0f
                }
            }
            .pointerInput(Unit) { detectTapGestures { showPtz = if (showPtz > 0) 0 else System.currentTimeMillis() } }) {
            img?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to Color(0x66000000), 0.2f to Color.Transparent, 0.8f to Color.Transparent, 1f to Color(0x88000000))))
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(msg ?: name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(if (img == null) "collegamento…" else "%.0f fps".format(fps), color = Color(0xFFBBBBBB), fontSize = 9.sp)
            }
            if (showPtz > 0 && cam in Cams.ptz.value) {
                listOf(Triple("up", 0f, -0.72f), Triple("down", 0f, 0.5f), Triple("left", -0.72f, 0f), Triple("right", 0.72f, 0f)).forEach { (d, x, y) ->
                    PtzKey(d, Modifier.align(androidx.compose.ui.BiasAlignment(x, y)),
                        onPress = { showPtz = System.currentTimeMillis() },
                        move = { withContext(Dispatchers.IO) { Api.ptz(ctx, cam, "move", d) }?.let { msg = "PTZ: $it" } },
                        stop = { scope.launch { withContext(Dispatchers.IO) { Api.ptz(ctx, cam, "stop") } } })
                }
            }
        }
    }
}

/** Freccia PTZ: tenuta premuta muove (un comando ogni mezzo secondo), lasciata ferma. */
@Composable
private fun PtzKey(d: String, mod: Modifier, onPress: () -> Unit, move: suspend () -> Unit, stop: () -> Unit) {
    val scope = rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    Box(mod.size(38.dp).clip(CircleShape).background(if (down) Color(0xAA2FC0FF) else Color(0x77000000))
        .border(1.5.dp, Color(0xDDFFFFFF), CircleShape)
        .pointerInput(d) {
            detectTapGestures(onPress = {
                down = true; onPress()
                val job = scope.launch { while (true) { move(); delay(500) } }
                tryAwaitRelease()
                job.cancel(); down = false; stop(); onPress()
            })
        }, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(16.dp)) {
            val w = size.minDimension
            val p = androidx.compose.ui.graphics.Path().apply {
                when (d) {
                    "up" -> { moveTo(w * .15f, w * .65f); lineTo(w * .5f, w * .3f); lineTo(w * .85f, w * .65f) }
                    "down" -> { moveTo(w * .15f, w * .35f); lineTo(w * .5f, w * .7f); lineTo(w * .85f, w * .35f) }
                    "left" -> { moveTo(w * .65f, w * .15f); lineTo(w * .3f, w * .5f); lineTo(w * .65f, w * .85f) }
                    else -> { moveTo(w * .35f, w * .15f); lineTo(w * .7f, w * .5f); lineTo(w * .35f, w * .85f) }
                }
            }
            drawPath(p, Color.White, style = Stroke(width = w * 0.14f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}
