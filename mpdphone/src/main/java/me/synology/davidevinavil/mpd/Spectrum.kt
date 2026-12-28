package me.synology.davidevinavil.mpd

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
<<<<<<< HEAD
import androidx.compose.runtime.DisposableEffect
=======
>>>>>>> stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
<<<<<<< HEAD
import androidx.lifecycle.LifecycleEventObserver
=======
import androidx.lifecycle.repeatOnLifecycle
>>>>>>> stable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection

enum class SpMode(val label: String) {
    COVER("Solo copertina"), ONLY("Solo spettro"), BOTH("Copertina e spettro"), OVER("Sopra la copertina");
    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Gli stessi di mpd_oled, nello stesso ordine: da 5 in poi sono VU, un canale per lato. */
val SP_STYLES = listOf("Pieno", "Pieno con picchi", "Punti", "Invertito", "Invertito con picchi", "VU pieno", "VU con picchi", "VU punti", "VU invertito", "VU invertito con picchi")
val BARS = listOf(6, 16, 32)
val SP_COLORS = listOf("Automatico" to null, "Bianco" to Color.White, "Verde acqua" to Color(0xFF5DCAA5), "Azzurro" to Color(0xFF6CB4F5), "Ambra" to Color(0xFFF5B942), "Rosso" to Color(0xFFF0776B))

/** Altezze (0-255) e picchi, che restano su un momento e poi scendono come sul display. */
class Bars {
    var h = IntArray(0); private set
    var peak = IntArray(0); private set
    private var hold = IntArray(0)
    /** cresce a ogni quadro: chi disegna lo legge */
    var frame by mutableIntStateOf(0); private set
    /** perche' lo spettro non arriva */
    var error by mutableStateOf<String?>(null)

    fun put(b: ByteArray) {
        if (h.size != b.size) { h = IntArray(b.size); peak = IntArray(b.size); hold = IntArray(b.size) }
        for (i in b.indices) {
            val v = b[i].toInt() and 255
            h[i] = v
            if (v >= peak[i]) { peak[i] = v; hold[i] = 20 } else if (hold[i] > 0) hold[i]-- else peak[i] = maxOf(v, peak[i] - 4)
        }
        frame++
    }
}

private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Riceve lo spettro finche' non e' annullata (/api/spectrum di deezer-ponte 1.7: un byte per barra, circa 30 volte al secondo). */
private suspend fun receive(port: Int, n: Int, to: Bars) {
    while (true) {
        try {
            coroutineScope {
                val frames = Channel<ByteArray>(Channel.CONFLATED)   // se lo schermo e' indietro si salta al quadro piu' recente
                var c: HttpURLConnection? = null
                val job = launch(Dispatchers.IO) {
                    val k = Player.local(port, "/api/spectrum?bars=$n" + if (n == 2) "&stereo=1" else "")
                    c = k
                    k.connectTimeout = 4000; k.readTimeout = 8000; k.useCaches = false
                    k.setRequestProperty("Connection", "close")
                    try {
                        val code = k.responseCode
                        if (code != 200) {
                            val t = k.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
                            throw DzError(if (code == 404) "Per lo spettro serve deezer-ponte 1.7 sul player" else try { JSONObject(t).getString("error") } catch (e: Exception) { "errore $code" })
                        }
                        k.inputStream.use { s ->
                            while (isActive) {
                                val b = ByteArray(n); var i = 0
                                while (i < n) { val r = s.read(b, i, n - i); if (r < 0) throw IOException("finito"); i += r }
                                frames.trySend(b)
                            }
                        }
                    } finally { k.disconnect(); frames.close() }
                }
                // la lettura non si interrompe da sola: si chiude il collegamento, fuori dal filo dello schermo
                try { for (b in frames) { to.error = null; to.put(b) } } finally { if (job.isActive) { job.cancel(); io.launch { try { c?.disconnect() } catch (e: Exception) { } } } }
            }
        } catch (e: CancellationException) { throw e
        } catch (e: DzError) { to.error = e.message
        } catch (e: Exception) { to.error = "Lo spettro non risponde: sul player serve deezer-ponte 1.7" }
        delay(3000)
    }
}

/** Spettro con n barre (2 = VU), ricevuto solo finche' chi lo chiede e' a schermo. */
@Composable
fun rememberBars(n: Int): Bars {
    val b = remember { Bars() }
    val life = LocalLifecycleOwner.current.lifecycle
<<<<<<< HEAD
    var on by remember { mutableStateOf(life.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(life) {
        val o = LifecycleEventObserver { _, _ -> on = life.currentState.isAtLeast(Lifecycle.State.STARTED) }
        life.addObserver(o); onDispose { life.removeObserver(o) }
    }
    val s = Conf.server
    val ready = Player.info == null
    LaunchedEffect(n, on, ready, s?.id, s?.dzPort) { if (on && ready && s != null) receive(s.dzPort, n, b) }
=======
    val s = Conf.server
    val ready = Player.info == null
    // con l'app chiusa Compose si ferma e non annullerebbe niente: ci pensa il ciclo di vita
    LaunchedEffect(life, n, ready, s?.id, s?.dzPort) { if (ready && s != null) life.repeatOnLifecycle(Lifecycle.State.STARTED) { receive(s.dzPort, n, b) } }
>>>>>>> stable
    return b
}

fun DrawScope.spectrum(b: Bars, style: Int, color: Color, at: Offset = Offset.Zero, box: Size = size, space: Float? = null, thick: Float? = null) {
    val n = b.h.size
    b.frame   // si ridisegna a ogni quadro
    if (n == 0) return
    val kind = style % 5; val vu = style > 4
    val gap = space ?: if (vu) box.width * 0.06f else box.width / n * 0.22f
    val w = (box.width - gap * (n - 1)) / n; val l = thick ?: maxOf(2.dp.toPx(), box.height * 0.012f)
    for (i in 0 until n) {
        val v = b.h[i] / 255f * (box.height - l) + l; val p = b.peak[i] / 255f * (box.height - l) + l
        val x = at.x + i * (w + gap)
        fun bar(top: Float, high: Float) { if (high > 0) drawRect(color, Offset(x, at.y + top), Size(w, high)) }
        when {
            kind == 2 -> bar(box.height - v, l)
            kind < 2 -> { bar(box.height - v, v); if (kind == 1 && p > v + l) bar(box.height - p - l, l) }
            kind == 4 && p > v + l -> { bar(0f, box.height - p); bar(box.height - p + l, p - l - v) }   // il picco e' una riga vuota
            else -> bar(0f, box.height - v)
        }
    }
}

/** Il quadrato grande della schermata in riproduzione. */
@Composable
fun CoverOrSpectrum(img: Bitmap?) {
    val mode = Conf.spMode
    @Composable fun cover(m: Modifier) {
        if (img != null) Image(img.asImageBitmap(), null, m, contentScale = ContentScale.Crop)
        else Box(m, contentAlignment = Alignment.Center) { Icon(Icons.Filled.MusicNote, null, Modifier.size(96.dp), tint = Color(0x66FFFFFF)) }
    }
    if (mode == SpMode.COVER) { cover(Modifier.fillMaxSize()); return }
    val bars = rememberBars(if (Conf.spType > 4) 2 else Conf.spBars)
    val style = Conf.spType
    val color = SP_COLORS[Conf.spColor].second ?: if (mode == SpMode.OVER) Color.White else Color(0xFF5DCAA5)
    when (mode) {
        SpMode.ONLY -> Canvas(Modifier.fillMaxSize().background(Color(0xCC0B1012)).padding(14.dp)) { spectrum(bars, style, color) }
        SpMode.BOTH -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            cover(Modifier.fillMaxHeight(0.66f).aspectRatio(1f))
            Spacer(Modifier.height(14.dp))
            Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp).padding(bottom = 10.dp)) { spectrum(bars, style, color) }
        }
        else -> {
            cover(Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize().background(Color(0x47000000)).padding(12.dp)) {
                spectrum(bars, style, color.copy(alpha = Conf.spAlpha / 100f), Offset(0f, size.height * 0.4f), Size(size.width, size.height * 0.6f))
            }
        }
    }
    bars.error?.let { Text(it, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp).background(Color(0xCC000000)).padding(14.dp)) }
}

/** Scelta di una voce sola. */
@Composable
fun Choose(title: String, names: List<String>, now: Int, onDismiss: () -> Unit, pick: (Int) -> Unit) = AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        names.forEachIndexed { i, t ->
            Row(Modifier.fillMaxWidth().clickable { pick(i); onDismiss() }, verticalAlignment = Alignment.CenterVertically) { RadioButton(i == now, { pick(i); onDismiss() }); Text(t) }
        }
    }
}, confirmButton = {})

/** Riga che apre la scelta di una voce. */
@Composable
fun ChooseRow(title: String, names: List<String>, now: Int, sub: String? = null, pick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SetRow(title, names.getOrNull(now) ?: "", sub) { open = true }
    if (open) Choose(title, names, now, { open = false }, pick)
}

/** Riga con cursore: vale quando si alza il dito. */
@Composable
fun SlideRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, text: (Float) -> String, enabled: Boolean = true, set: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(value) }
    var drag by remember { mutableStateOf(false) }
    LaunchedEffect(value, drag) { if (!drag) v = value.coerceIn(range) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(title, color = pal.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            Text(text(v), color = pal.sub, fontSize = 15.sp)
        }
        Slider(v, { drag = true; v = it }, enabled = enabled, valueRange = range, onValueChangeFinished = { set(v); drag = false })
    }
}

@Composable
fun SpectrumScreen(nav: Nav) = Page({ Bar("Spettro", onBack = { nav.back() }) }, nav) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("In riproduzione, toccando la copertina passi da una disposizione all'altra. Lo spettro vale per MPD e per Deezer: lo calcola il player, solo mentre lo guardi.",
            color = pal.sub, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 19.dp, vertical = 12.dp))
        ChooseRow("Disposizione", SpMode.entries.map { it.label }, Conf.spMode.ordinal) { Conf.spMode(SpMode.entries[it]) }
        ChooseRow("Stile", SP_STYLES, Conf.spType, "gli stessi del display") { Conf.spType(it) }
        ChooseRow("Barre", BARS.map { "$it" }, BARS.indexOf(Conf.spBars), "non per gli stili VU") { Conf.spBars(BARS[it]) }
        ChooseRow("Colore", SP_COLORS.map { it.first }, Conf.spColor) { Conf.spColor(it) }
        SlideRow("Opacità sopra la copertina", Conf.spAlpha.toFloat(), 20f..100f, { "${it.toInt()}%" }) { Conf.spAlpha(it.toInt()) }
    }
}
