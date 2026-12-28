@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.FilterChip
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.lifecycle.repeatOnLifecycle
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
    COVER("Solo copertina"), BOTH("Spettro sotto la copertina"), OVER("Spettro sopra la copertina"), ONLY("Solo spettro")
}

/** Gli stessi di mpd_oled, nello stesso ordine: 0-4 barre, 5-9 VU a colonne, 10-14 VU a lancetta (sinistra e destra). */
val SP_STYLES = listOf("Pieno", "Pieno con picchi", "Punti", "Invertito", "Invertito con picchi", "VU pieno", "VU con picchi", "VU punti", "VU invertito", "VU invertito con picchi",
    "Lancette in piedi", "Lancette capovolte", "Lancette coricate a sinistra", "Lancette coricate a destra", "Lancette a specchio")
private val TURNS = listOf(0f to 0f, 180f to 180f, -90f to -90f, 90f to 90f, -90f to 90f)
val SP_LOOKS = listOf("LED", "LED tondi", "Fluorescente")
val BARS = listOf(6, 16, 32)
private const val EFFECTS = 6
/** prima gli effetti, poi le tinte */
val SP_COLORS = listOf("Automatico" to null, "Verde, giallo, rosso" to null, "Arcobaleno" to null, "Arcobaleno che scorre" to null, "Casuale a ogni brano" to null, "Casuale per ogni barra" to null,
    "Bianco" to Color.White, "Verde acqua" to Color(0xFF5DCAA5), "Verde" to Color(0xFF4FD15A), "Lime" to Color(0xFFB8E04A), "Giallo" to Color(0xFFF7DD4C), "Ambra" to Color(0xFFF5B942),
    "Arancio" to Color(0xFFF58A3C), "Rosso" to Color(0xFFF0564B), "Rosa" to Color(0xFFF277B0), "Viola" to Color(0xFFA884F3), "Blu" to Color(0xFF5B7CF5), "Azzurro" to Color(0xFF6CB4F5))
private val GREEN = Color(0xFF4AD45C); private val YELLOW = Color(0xFFF7D445); private val RED = Color(0xFFF24D45); private val TEAL = Color(0xFF5CEDCC)

/** Colori a caso: cambiano quando cambia il brano. */
object Luck {
    private var song: String? = null
    var color = Color(0xFFF277B0); private set
    var each = List(32) { hue(Math.random().toFloat()) }; private set
    fun turn(s: String?) {
        if (s == song) return
        song = s
        color = SP_COLORS.mapNotNull { it.second }.filter { it != color }.random(); each = List(32) { hue(Math.random().toFloat()) }
    }
}
private fun hue(h: Float) = Color.hsl(((h % 1f) + 1f) % 1f * 360f, 0.88f, 0.6f)

/** Colore di un segmento: barra i di n, altezza da 0 a 1. */
private fun tint(i: Int, n: Int, high: Float, phase: Float): Color = when (val k = Conf.spColor) {
    0, 1 -> if (k == 0 && Conf.spLook == 2) (if (high > 0.82f) Color(0xFFFF5C42) else TEAL) else if (high > 0.82f) RED else if (high > 0.6f) YELLOW else GREEN
    2 -> hue(i / n.toFloat() * 0.83f)
    3 -> hue(i / n.toFloat() * 0.83f + phase)
    4 -> Luck.color
    5 -> Luck.each[i % 32]
    else -> SP_COLORS[k].second ?: TEAL
}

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
            if (v >= peak[i]) { peak[i] = v; hold[i] = 20 } else if (hold[i] > 0) hold[i]-- else peak[i] = maxOf(v, peak[i] - 2)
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
    val s = Conf.server
    val ready = Player.info == null
    // con l'app chiusa Compose si ferma e non annullerebbe niente: ci pensa il ciclo di vita
    LaunchedEffect(life, n, ready, s?.id, s?.dzPort) { if (ready && s != null) life.repeatOnLifecycle(Lifecycle.State.STARTED) { receive(s.dzPort, n, b) } }
    return b
}

/** Barre piene di un colore solo: servono alla riproduzione del display. */
fun DrawScope.plain(b: Bars, style: Int, color: Color, box: Size, gap: Float, l: Float) {
    b.frame
    val n = b.h.size; if (n == 0) return
    val kind = style % 5; val w = (box.width - gap * (n - 1)) / n
    for (i in 0 until n) {
        val v = b.h[i] / 255f * (box.height - l) + l; val p = b.peak[i] / 255f * (box.height - l) + l; val x = i * (w + gap)
        fun bar(top: Float, high: Float) { if (high > 0) drawRect(color, Offset(x, top), Size(w, high)) }
        when {
            kind == 2 -> bar(box.height - v, l)
            kind < 2 -> { bar(box.height - v, v); if (kind == 1 && p > v + l) bar(box.height - p - l, l) }
            kind == 4 && p > v + l -> { bar(0f, box.height - p); bar(box.height - p + l, p - l - v) }   // il picco e' una riga vuota
            else -> bar(0f, box.height - v)
        }
    }
}

/** Lo spettro in un riquadro: segmenti a LED, LED tondi o fluorescente, oppure lancette. over = sopra la copertina, senza pannello nero. */
fun DrawScope.spectrum(b: Bars, over: Boolean = false, at: Offset = Offset.Zero, box: Size = size) {
    b.frame   // si ridisegna a ogni quadro
    val n = b.h.size; val style = Conf.spType
    if (n == 0 || box.width < 10 || box.height < 10) return
    val phase = (android.os.SystemClock.uptimeMillis() % 9000) / 9000f
    val alpha = if (over) Conf.spAlpha / 100f else 1f
    if (style > 9) { needles(b, style, at, box, phase, alpha, false); return }
    val look = Conf.spLook; val kind = style % 5; val vu = style > 4
    var x0 = at.x; var y0 = at.y; var w = box.width; var h = box.height
    if (!over) {   // il vetro nero del pannello
        drawRoundRect(if (look == 2) Color(0xFF040E0D) else Color(0xFF0B0D0F), at, box, CornerRadius(h * 0.035f))
        val m = h * 0.045f; x0 += m; y0 += m; w -= 2 * m; h -= 2 * m
    }
    val gap = if (vu) w * 0.05f else w / n * 0.2f
    val bw = (w - gap * (n - 1)) / n
    val rows = when (look) { 2 -> 28; 0 -> 20; else -> Math.round(h / (minOf(bw, h / 14) * 1.12f)).coerceIn(12, 24) }
    val sh = h / rows; val th = sh * (if (look == 2) 0.62f else 0.72f)
    val d = minOf(sh * 0.84f, bw); val cols = maxOf(1, ((bw + 2) / (d * 1.12f)).toInt()); val st = bw / cols
    for (i in 0 until n) {
        val lit = Math.round(b.h[i] / 255f * rows); val pk = Math.round(b.peak[i] / 255f * rows)
        val x = x0 + i * (bw + gap); val peak = (kind == 1 || kind == 4) && pk > lit
        for (r in 0 until rows) {
            val on = when { peak && r == pk - 1 -> kind == 1; kind < 2 -> r < lit; kind == 2 -> r == maxOf(0, lit - 1); else -> r >= lit }
            if (!on && over) continue
            val c = tint(i, n, (r + 1f) / rows, phase).let { if (on) it.copy(alpha = alpha) else Color(it.red * 0.2f + 0.01f, it.green * 0.2f + 0.01f, it.blue * 0.2f + 0.01f) }
            val y = y0 + h - (r + 1) * sh
            if (look == 1) for (j in 0 until cols) drawCircle(c, d / 2, Offset(x + st * (j + 0.5f), y + sh / 2))
            else {
                val top = y + (sh - th) / 2
                if (on && look == 2) drawRect(c.copy(alpha = 0.16f * alpha), Offset(x - gap * 0.4f, y), Size(bw + gap * 0.8f, sh))   // alone
                drawRect(c, Offset(x, top), Size(bw, th))
                if (on && look == 0) drawRect(Color.White.copy(alpha = 0.22f * alpha), Offset(x + bw * 0.06f, top + th * 0.12f), Size(bw * 0.88f, th * 0.26f))
            }
        }
    }
    if (look == 2 && !over) { var x = x0; val step = 1.5.dp.toPx(); while (x < x0 + w) { drawRect(Color.Black.copy(alpha = 0.22f), Offset(x, y0), Size(step * 0.3f, h)); x += step } }   // griglia
}

/** Due VU a lancetta, sinistro e destro. mono = come sul display: bianco su nero. */
fun DrawScope.needles(b: Bars, style: Int, at: Offset, box: Size, phase: Float, alpha: Float, mono: Boolean) {
    b.frame
    val (tl, tr) = TURNS[style - 10]; val light = Conf.spLight && !mono
    val gap = if (mono) 0f else box.width * 0.03f
    val s = minOf((box.width - gap) / 2, box.height)
    val ink = (if (mono) Color.White else if (light) Color(0xFF3B3020) else Color(0xFFC9D3D3)).copy(alpha = alpha); val red = if (mono) ink else Color(0xFFE24B4A).copy(alpha = alpha)
    fun angle(v: Float) = (-Math.PI / 2 + (v.coerceIn(0f, 1f) - 0.5) * 1.5).toFloat()
    for (i in 0..1) {
        val v = (b.h.getOrNull(i) ?: 0) / 255f
        val c = Offset(at.x + (box.width - 2 * s - gap) / 2 + i * (s + gap) + s / 2, at.y + box.height / 2)
        val turn = if (i == 0) tl else tr
        if (!mono) drawRoundRect((if (light) Color(0xFFF3E6C4) else Color(0xFF161C1F)).copy(alpha = alpha), Offset(c.x - s / 2, c.y - s / 2), Size(s, s), CornerRadius(s * 0.05f))
        rotate(turn, c) {
            val p = Offset(c.x, c.y + s * 0.33f); val r = s * 0.62f
            fun on(a: Float, d: Float) = Offset(p.x + kotlin.math.cos(a) * d, p.y + kotlin.math.sin(a) * d)
            fun arc(k: Color, a0: Float, a1: Float, t: Float) = drawArc(k, Math.toDegrees(a0.toDouble()).toFloat(), Math.toDegrees((a1 - a0).toDouble()).toFloat(), false, Offset(p.x - r, p.y - r), Size(2 * r, 2 * r), style = Stroke(t))
            arc(ink, angle(0f), angle(0.75f), maxOf(1f, s * 0.009f)); arc(red, angle(0.75f), angle(1f), maxOf(1.5f, s * 0.021f))
            for (k in 0..10) { val a = angle(k / 10f); drawLine(if (k > 7) red else ink, on(a, r - s * 0.045f), on(a, r), maxOf(1f, s * (if (k % 5 == 0) 0.012f else 0.006f))) }
            val needle = if (mono || light && (Conf.spColor == 0 || Conf.spColor == 6)) ink else tint(i * 3, 6, v, phase).copy(alpha = alpha)
            drawLine(needle, p, on(angle(v), s * 0.6f), maxOf(1.5f, s * 0.016f), StrokeCap.Round)
            drawCircle(ink, s * 0.036f, p)
        }
        if (!mono) drawIntoCanvas {
            val t = Math.toRadians(turn.toDouble()); val y = s * 0.16f
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = ink.toArgb(); textSize = s * 0.08f; textAlign = android.graphics.Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
            it.nativeCanvas.drawText(if (i == 0) "L" else "R", (c.x - Math.sin(t) * y).toFloat(), (c.y + Math.cos(t) * y).toFloat() + s * 0.028f, paint)
        }
    }
}

/** Un tocco lo ingrandisce o li rimette insieme, tenendo premuto si aprono le sue impostazioni. */
@Composable
fun Modifier.press(label: String, tap: () -> Unit, hold: () -> Unit): Modifier {
    val h = androidx.compose.ui.platform.LocalHapticFeedback.current
    return this.combinedClickable(onClickLabel = label, onClick = tap, onLongClickLabel = "Impostazioni", onLongClick = { h.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); hold() })
}

enum class Sheet { COVER, SPECTRUM, LYRICS }

/** Copertina e spettro della schermata in riproduzione. Lo spettro e' sempre largo il doppio dell'altezza, come il display. */
@Composable
fun CoverOrSpectrum(img: Bitmap?, song: String?, open: (Sheet) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val mode = Conf.spMode
    @Composable fun cover(m: Modifier) = Box(m.background(Color(0x33000000)).press("Copertina", { Conf.spMode(if (mode == SpMode.COVER) SpMode.BOTH else SpMode.COVER) }, { open(Sheet.COVER) }), contentAlignment = Alignment.Center) {
        if (img != null) Image(img.asImageBitmap(), "Copertina", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.MusicNote, null, Modifier.size(96.dp), tint = Color(0x66FFFFFF))
    }
    if (mode == SpMode.COVER) { cover(Modifier.size(minOf(maxWidth, maxHeight))); return@BoxWithConstraints }
    val bars = rememberBars(if (Conf.spType > 4) 2 else Conf.spBars)
    Luck.turn(song)
    @Composable fun strip(m: Modifier, over: Boolean = false) = Canvas(m.semantics { contentDescription = "Spettro" }
        .press("Spettro", { Conf.spMode(if (mode == SpMode.ONLY) SpMode.BOTH else SpMode.ONLY) }, { open(Sheet.SPECTRUM) })) { spectrum(bars, over) }
    when (mode) {
        SpMode.ONLY -> { val w = minOf(maxWidth, maxHeight * 2); strip(Modifier.size(w, w / 2)) }
        SpMode.BOTH -> {
            val w = minOf(maxWidth, (maxHeight - 12.dp) / 1.5f)
            Column(horizontalAlignment = Alignment.CenterHorizontally) { cover(Modifier.size(w)); Spacer(Modifier.height(12.dp)); strip(Modifier.size(w, w / 2)) }
        }
        else -> {
            val w = minOf(maxWidth, maxHeight)
            Box(Modifier.size(w), contentAlignment = Alignment.BottomCenter) {
                cover(Modifier.fillMaxSize())
                strip(Modifier.size(w, w / 2).background(Color(0x47000000)).padding(8.dp), true)
            }
        }
    }
    bars.error?.let { Text(it, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp).background(Color(0xCC000000)).padding(14.dp)) }
}

/** Le viste, da scegliere direttamente. */
@Composable
fun ViewIcons(lyrics: Boolean, pick: (SpMode?) -> Unit) = Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.Center) {
    listOf(SpMode.COVER to Icons.Filled.Image, SpMode.BOTH to Icons.Filled.ViewAgenda, SpMode.OVER to Icons.Filled.Layers, SpMode.ONLY to Icons.Filled.Equalizer, null to Icons.Filled.Lyrics).forEach { (m, i) ->
        val on = if (lyrics) m == null else m == Conf.spMode
        Box(Modifier.padding(horizontal = 4.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Color(0x33FFFFFF) else Color.Transparent).clickable { pick(m) }.padding(horizontal = 13.dp, vertical = 8.dp)) {
            Icon(i, m?.label ?: "Testo", Modifier.size(22.dp), tint = if (on) Color.White else Color(0xFFB9B2B4))
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Chips(title: String, names: List<String>, now: Int, pick: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 6.dp)) {
    Text(title, color = pal.sub, fontSize = 13.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { names.forEachIndexed { i, t -> FilterChip(i == now, { pick(i) }, { Text(t) }) } }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Tints() = Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 6.dp)) {
    Text("Colore", color = pal.sub, fontSize = 13.sp)
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 6) {
        SP_COLORS.forEachIndexed { i, (t, c) ->
            if (c != null) Box(Modifier.size(40.dp).border(if (i == Conf.spColor) 3.dp else 0.dp, if (i == Conf.spColor) pal.accent else Color.Transparent, CircleShape).padding(5.dp).clip(CircleShape).background(c)
                .border(0.8.dp, pal.card, CircleShape).clickable(onClickLabel = t) { Conf.spColor(i) }.semantics { contentDescription = t })
        }
    }
}

/** Impostazioni dello spettro: nel popup della pressione lunga e in Impostazioni. */
@Composable
fun SpectrumOptions() {
    Chips("Aspetto", SP_LOOKS, Conf.spLook) { Conf.spLook(it) }
    ChooseRow("Stile", SP_STYLES, Conf.spType, "gli stessi del display") { Conf.spType(it) }
    if (Conf.spType > 9) Chips("Quadrante", listOf("Scuro", "Classico chiaro"), if (Conf.spLight) 1 else 0) { Conf.spLight(it == 1) }
    if (Conf.spType < 5) Chips("Barre", BARS.map { "$it" }, BARS.indexOf(Conf.spBars)) { Conf.spBars(BARS[it]) }
    Tints()
    Chips("Effetti di colore", SP_COLORS.take(EFFECTS).map { it.first }, Conf.spColor) { Conf.spColor(it) }
    if (Conf.spMode == SpMode.OVER) SlideRow("Opacità sopra la copertina", Conf.spAlpha.toFloat(), 20f..100f, { "${it.toInt()}%" }) { Conf.spAlpha(it.toInt()) }
}

@Composable
fun LyricsOptions() {
    Chips("Grandezza del testo", listOf("Piccolo", "Normale", "Grande", "Molto grande"), Conf.lySize) { Conf.lySize(it) }
    Chips("Allineamento", listOf("A sinistra", "Al centro"), if (Conf.lyCenter) 1 else 0) { Conf.lyCenter(it == 1) }
    Chips("Spettro dietro al testo", listOf("No", "Sì"), if (Conf.lySpec) 1 else 0) { Conf.lySpec(it == 1) }
}

/** Popup aperto tenendo premuto su un elemento. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun OptionsSheet(what: Sheet, onDismiss: () -> Unit) =
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = if (pal.dark) Color(0xFF1F2329) else Color(0xFFF3F5FA)) {
        // al massimo mezzo schermo: lo spettro si vede mentre si sceglie
        Column(Modifier.heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.42f).dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(when (what) { Sheet.COVER -> "Copertina"; Sheet.SPECTRUM -> "Spettro"; Sheet.LYRICS -> "Testo" }, color = pal.text, fontSize = 20.sp, modifier = Modifier.padding(horizontal = 19.dp).padding(bottom = 6.dp))
            if (what != Sheet.LYRICS) Chips("Vista", SpMode.entries.map { it.label }, Conf.spMode.ordinal) { Conf.spMode(SpMode.entries[it]) }
            when (what) {
                Sheet.COVER -> {
                    Chips("Mostra le copertine", listOf("No", "Sì"), if (Conf.cover) 1 else 0) { Conf.cover(it == 1); if (it == 0) Art.reset() }
                    if (Conf.spMode == SpMode.OVER) SlideRow("Opacità dello spettro", Conf.spAlpha.toFloat(), 20f..100f, { "${it.toInt()}%" }) { Conf.spAlpha(it.toInt()) }
                }
                Sheet.SPECTRUM -> SpectrumOptions()
                Sheet.LYRICS -> LyricsOptions()
            }
        }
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
        Text("In riproduzione tocca la copertina o lo spettro per ingrandirli, tocca di nuovo per rimetterli insieme, tieni premuto per queste impostazioni. Altezze uguali a quelle del display.",
            color = pal.sub, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 19.dp, vertical = 12.dp))
        ChooseRow("Vista", SpMode.entries.map { it.label }, Conf.spMode.ordinal) { Conf.spMode(SpMode.entries[it]) }
        SpectrumOptions()
        Text("Testi", color = pal.accent, fontSize = 15.sp, modifier = Modifier.padding(start = 19.dp, top = 14.dp))
        LyricsOptions()
        Spacer(Modifier.height(16.dp))
    }
}
