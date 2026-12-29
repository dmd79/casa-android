package me.synology.davidevinavil.mpd

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Stato di mpd_oled, come lo da' mpd_oled_ctrl_server.py (porta 8080 del player). */
class OledState(val j: JSONObject) {
    val type = j.getInt("spectrum_type"); val screen = j.getInt("full_spectrum"); val vu = type > 4
    /** numeri di barre possibili in questa schermata, e quello in uso */
    val presets = if (screen == 0) listOf(6, 16, 21) else listOf(6, 16, 32)
    val preset = j.getInt(if (screen == 0) "bars_idx_64" else "bars_idx_128").coerceIn(0, 2)
    val bars = if (vu) 2 else presets[preset]
    val sensKey = if (vu) "sens_vu" else (if (screen == 0) "sens_64_" else "sens_128_") + preset
    val sens = j.getInt(sensKey)
    val eq = (1..5).map { j.getDouble("eq$it") }
}

/** Sensibilita' dello spettro dell'app: e' la stessa del display, quindi si muovono insieme. */
@Composable
fun Sensitivity() {
    val o = remember { Oled() }
    val ready = Player.info == null
    val life = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, ready) { if (ready) life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { o.loop() } }
    val s = o.state
    if (s == null) { Text("Sensibilità: " + (o.error ?: "cerco il display…"), color = pal.sub, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 19.dp, vertical = 8.dp)); return }
    // la stessa scelta che fa deezer-ponte
    val key = if (Conf.spType > 4) "sens_vu" else "sens_" + (if (Conf.spBars != 32 && s.screen == 0) "64_" else "128_") + BARS.indexOf(Conf.spBars)
    val top = if (key == "sens_vu") 1000 else 500
    val v = s.j.getInt(key)
    NumberRow("Sensibilità, anche del display", v, top, key) { o.ask(key, it) }
}

/** Comandi al display, uno alla volta: mpd_oled ne perde uno se ne arrivano due insieme. */
class Oled {
    var state by mutableStateOf<OledState?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    private val todo = LinkedHashMap<String, Any>()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Vale l'ultima richiesta di ogni genere. */
    fun ask(what: String, v: Any) { todo.remove(what); todo[what] = v; wake.trySend(Unit) }

    private fun call(path: String, body: JSONObject? = null): JSONObject {
        if (PureBit.on) try { return PureBit.call("/api/display", body, 12_000) } catch (e: PbError) { throw DzError(PureBit.text(e)) }
        val c = Player.local(8080, path)
        try {
            c.connectTimeout = 4000; c.readTimeout = 5000; c.useCaches = false; c.setRequestProperty("Connection", "close")
            if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val r = try { JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) } catch (e: org.json.JSONException) { throw IOException("risposta non valida") }
            if (body != null && !r.optBoolean("ok")) throw DzError("Il display non ha preso il comando: mpd_oled è fermo?")
            return r
        } finally { c.disconnect() }
    }
    private fun read() = try { OledState(call("/state")) } catch (e: org.json.JSONException) { throw IOException("risposta non valida") }
    private suspend fun pipe(vararg l: String) { for (c in l) { call("/cmd", JSONObject().put("action", "pipe").put("command", c)); delay(if (c.startsWith("screensaver")) 300 else 1000) } }

    private suspend fun run(what: String, v: Any) = when {
        what == "type" -> pipe("set_type:$v")
        what == "screen" -> when (Math.floorMod(v as Int - read().screen, 3)) { 1 -> pipe("next_screen"); 2 -> pipe("prev_screen"); else -> {} }
        what == "bars" -> (v as Int - read().preset).let { d -> pipe(*Array(Math.abs(d)) { if (d > 0) "bars_up" else "bars_down" }) }
        what == "saver" -> if (v == true) pipe("screensaver_off", "screensaver") else pipe("screensaver_off")
        what == "eq" -> { call("/cmd", JSONObject().put("action", "eq").also { j -> (v as List<*>).forEachIndexed { i, x -> j.put("eq${i + 1}", x) } }); delay(1000) }
        else -> { call("/cmd", JSONObject().put("action", if (what == "sens_vu") "sens_vu" else "save_sens").put(what, v)); delay(1000) }
    }

    /** Da tenere in funzione mentre la pagina e' aperta. */
    suspend fun loop() {
        while (true) {
            val job = todo.entries.firstOrNull()?.let { it.key to it.value }
            if (job != null) todo.remove(job.first)
            try {
                val s = withContext(Dispatchers.IO) { if (job != null) run(job.first, job.second); read() }
                if (todo.isEmpty()) state = s   // con altre richieste in attesa e' gia' vecchio
                error = null
            } catch (e: DzError) { error = e.message
            } catch (e: IOException) { error = "Il display non risponde sulla porta 8080 del player" }
            if (todo.isEmpty()) withTimeoutOrNull(1500) { wake.receive() }
        }
    }
}

/** Sul display le lancette sono stilizzate: 10-14 a lama, 15-19 con l'arco a blocchi. */
val OLED_STYLES = SP_STYLES.take(10) + listOf("Lama in piedi", "Lama capovolta", "Lama coricata a sinistra", "Lama coricata a destra", "Lama a specchio",
    "Arco in piedi", "Arco capovolto", "Arco coricato a sinistra", "Arco coricato a destra", "Arco a specchio")
private val POINTS_TO = listOf(0 to 0, 1 to 1, 2 to 2, 3 to 3, 2 to 3)

/** Gli stessi punti di draw_needles in mpd_oled: due strumenti con cornice. kind 0-4 lama, 5-9 arco. row = punti accesi in fila. */
fun oledNeedles(w: Int, h: Int, kind: Int, values: List<Double>, row: (x: Int, y: Int, n: Int) -> Unit) {
    if (kind !in 0..9) return
    val arc = kind > 4; val big = h > 40; val half = w / 2; val bottom = h - 1
    val on = Array(h) { BooleanArray(w) }
    fun put(x: Int, y: Int) { if (y in 0 until h && x in 0 until w) on[y][x] = true }
    for (side in 0..1) {
        val to = POINTS_TO[kind % 5].let { if (side == 0) it.first else it.second }
        val v = values[side].coerceIn(0.0, 1.0)
        val left = side * half + (if (side == 1) 2 else 0); val right = left + half - 3
        for (x in left + 2..right - 2) { put(x, 0); put(x, bottom) }
        for (y in 2..bottom - 2) { put(left, y); put(right, y) }
        put(left + 1, 1); put(right - 1, 1); put(left + 1, bottom - 1); put(right - 1, bottom - 1)
        val px: Double; val py: Double; val r: Double; val a0: Double; val a1: Double
        if (to < 2) {
            r = minOf(h - 12.0, (half / 2.0 - (if (big) 8 else 5)) / sin(0.8))
            px = (left + right) / 2.0
            val y = floor((h + r) / 2 + 0.5) - (if (big) 1 else 0); val turn = if (to == 1) PI else 0.0
            py = if (to == 1) bottom - y else y
            a0 = -0.8 + turn; a1 = 0.8 + turn
        } else {
            r = minOf(half - (if (big) 19.0 else 14.0), (h / 2.0 - 5) / sin(0.72))
            val m = (half - r - (if (big) 6 else 3)) / 2 + (if (big) 3 else 0)
            px = if (to == 2) right - m else left + m
            py = bottom / 2.0
            a0 = if (to == 2) -PI / 2 - 0.72 else PI / 2 + 0.72; a1 = if (to == 2) -PI / 2 + 0.72 else PI / 2 - 0.72
        }
        val span = a1 - a0; val nx = sin(a0 + span * v); val ny = -cos(a0 + span * v)
        fun dot(u: Double, dist: Double, plus: Boolean) {
            val a = a0 + span * u; val x = floor(px + sin(a) * dist + 0.5).toInt(); val y = floor(py - cos(a) * dist + 0.5).toInt()
            put(x, y); if (plus) { put(x - 1, y); put(x + 1, y); put(x, y - 1); put(x, y + 1) }
        }
        val blocks = if (big) 14 else 9; val thick = if (big) 5 else 3; val lit = floor(v * blocks + 0.5).toInt()
        if (arc) for (i in lit until blocks) dot((i + 0.58) / blocks, r - thick / 2.0, false) else for (i in 0..8) dot(i / 8.0, r - 1, big && i > 5)
        val start = (if (big) (if (arc) 0.3 else 0.2) else 0.1) * r
        val end = r - (if (arc) thick + (if (big) 3 else 1) else if (big) 6 else 4)
        for (y in 1 until bottom) for (x in left + 1 until right) {
            val dx = x - px; val dy = y - py; val along = dx * nx + dy * ny; val across = abs(dy * nx - dx * ny)
            var lamp = along >= start && along <= end && across <= (if (arc) 0.72 else (if (big) 1.6 else 1.3) * (1.35 - 0.95 * along / r) + 0.12)
            if (!lamp && arc) {
                val dist = sqrt(dx * dx + dy * dy)
                if (dist <= r && dist > r - thick) {
                    val a = atan2(dx, -dy) - a0
                    val p = (a - 2 * PI * floor((a + PI) / (2 * PI))) / span * blocks
                    lamp = p >= 0 && p < lit && p - floor(p) > blocks * 1.15 / (r * abs(span))
                }
            }
            if (lamp) put(x, y)
        }
    }
    for (y in 0 until h) { var x = 0; while (x < w) { if (!on[y][x]) { x++; continue }; val from = x; while (x < w && on[y][x]) x++; row(from, y, x - from) } }
}

/** Riproduzione del display, 128x64 punti: schermata e stile sono quelli, le barre vengono dalla musica. */
@Composable
private fun OledView(s: OledState) {
    val b = rememberBars(s.bars)
    val tm = rememberTextMeasurer()
    val d = LocalDensity.current
    var clock by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { delay(500); clock++ } }
    val song = Player.song; val st = Player.status
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black).aspectRatio(2f)) {
        clock
        val z = size.width / 128
        fun text(x: Int, y: Int, px: Int, t: String, wide: Int = 128) {
            if (t.isEmpty()) return
            val l = tm.measure(t, TextStyle(Color.White, with(d) { (px * z).toSp() }, FontWeight.Bold, fontFamily = FontFamily.Monospace), TextOverflow.Ellipsis, false, 1, Constraints(maxWidth = (wide * z).toInt()))
            drawText(l, topLeft = Offset(x * z, y * z))
        }
        fun line(y: Int, w: Float, h: Int) = drawRect(Color.White, Offset(0f, y * z), Size(w * z, h * z))
        val high = listOf(32, 48, 64)[s.screen]
        val gap = if (s.vu) 10 else when (s.bars) { 6 -> if (s.screen == 0) 2 else 6; 16 -> 2; else -> 1 }
        val room = (if (s.screen == 0) 64 else 128) - gap * (s.bars - 1)
        val wide = s.bars * (room / s.bars) + gap * (s.bars - 1)   // come sul display: barre di punti interi
        if (s.type > 9) { b.frame; oledNeedles(if (s.screen == 0) 64 else 128, high, s.type - 10, List(2) { (b.h.getOrNull(it) ?: 0) / 255.0 }) { x, y, n -> drawRect(Color.White, Offset(x * z, y * z), Size(n * z, z)) } }
        else { line(high - 1, wide.toFloat(), 1); if (b.h.size == s.bars) plain(b, s.type, Color.White, Size(wide * z, high * z), gap * z, z) }
        val done = if (st.duration > 0) (Player.now() / st.duration).toFloat() else 0f
        when (s.screen) {
            0 -> {
                text(70, 9, 17, java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date()), 58)
                text(0, 34, 9, song?.sub ?: ""); text(0, 47, 9, song?.title ?: ""); line(62, 128 * done, 2)
            }
            1 -> { text(0, 50, 9, song?.title ?: "", 100); line(63, 128 * done, 1) }
        }
    }
}

/** Impostazioni del display collegato al player. */
@Composable
fun OledPanel() {
    val o = remember { Oled() }
    val ready = Player.info == null
    val life = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, ready) { if (ready) life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { o.loop() } }
    val s = o.state
    Column {
        val note = if (!ready) "Il player non è collegato" else o.error ?: if (s == null) "Cerco il display…" else null
        if (s != null) OledView(s)
        if (note != null) Text(note, color = pal.sub, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 19.dp, vertical = 12.dp))
        if (s != null && note == null) {
            Card { Column(Modifier.padding(bottom = 4.dp)) {
            ChooseRow("Schermata", listOf("Normale", "Grande", "Tutto spettro"), s.screen) { o.ask("screen", it) }
            ChooseRow("Stile", OLED_STYLES, s.type) { o.ask("type", it) }
            if (!s.vu) ChooseRow("Barre", s.presets.map { "$it" }, s.preset) { o.ask("bars", it) }
            NumberRow("Sensibilità " + if (s.vu) "del VU" else "· ${s.bars} barre", s.sens.toInt(), if (s.vu) 1000 else 500, s.sensKey) { o.ask(s.sensKey, it) }
            } }
            H("Equalizzatore dello spettro"); Hint("Cambia solo le barre, mai il suono.")
            // le modifiche in corso si sommano: si manda sempre l'elenco intero
            var eq by remember { mutableStateOf(s.eq) }
            LaunchedEffect(s) { eq = s.eq }
            Card { listOf("Bassi", "Medio-bassi", "Medi", "Medio-alti", "Alti").forEachIndexed { i, t ->
                SlideRow(t, eq[i].toFloat(), 1f..10f, { "%.1f".format(java.util.Locale.ITALY, it) }) { v ->
                    eq = eq.toMutableList().also { it[i] = Math.round(v * 10) / 10.0 }; o.ask("eq", eq)
                }
            } }
            Btns { Btn("Azzera equalizzatore") { eq = List(5) { 1.0 }; o.ask("eq", eq) } }
            H("Salvaschermo"); Hint("Punti casuali su tutto lo schermo, per rigenerare l'OLED.")
            Btns { Btn("Avvia") { o.ask("saver", true) }; Btn("Ferma") { o.ask("saver", false) } }
        }
    }
}
