package me.synology.davidevinavil.mpd

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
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
    val top = if (key == "sens_vu") 1000f else 500f
    val v = s.j.getInt(key)
    var asked by remember(key) { mutableStateOf<Int?>(null) }   // chiesto e non ancora confermato dal display
    LaunchedEffect(v) { if (v == asked) asked = null }
    LaunchedEffect(asked) { if (asked != null) { delay(4000); asked = null } }
    // corsa quadratica: i valori bassi, che sono i piu' usati, si scelgono con precisione
    fun value(p: Float) = Math.round(top * p * p).coerceAtLeast(1)
    SlideRow("Sensibilità, anche del display", kotlin.math.sqrt((asked ?: v) / top), 0f..1f, { "${value(it)}" }) { asked = value(it); o.ask(key, value(it)) }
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
        if (s.type > 9) needles(b, s.type, Offset.Zero, Size((if (s.screen == 0) 64 else 128) * z, high * z), 0f, 1f, true)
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

@Composable
fun OledScreen(nav: Nav) = Page({ Bar("Display OLED", onBack = { nav.back() }) }, nav) {
    val o = remember { Oled() }
    val ready = Player.info == null
    val life = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(life, ready) { if (ready) life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { o.loop() } }
    val s = o.state
    Column(Modifier.verticalScroll(rememberScrollState())) {
        val note = if (!ready) "Il player non è collegato" else o.error ?: if (s == null) "Cerco il display…" else null
        if (s != null) OledView(s)
        if (note != null) Text(note, color = pal.sub, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 19.dp, vertical = 12.dp))
        if (s != null && note == null) {
            ChooseRow("Schermata", listOf("Normale", "Grande", "Tutto spettro"), s.screen) { o.ask("screen", it) }
            ChooseRow("Stile", SP_STYLES, s.type) { o.ask("type", it) }
            if (!s.vu) ChooseRow("Barre", s.presets.map { "$it" }, s.preset) { o.ask("bars", it) }
            SlideRow("Sensibilità " + if (s.vu) "del VU" else "· ${s.bars} barre", s.sens.toFloat(), 1f..(if (s.vu) 1000f else 500f), { "${it.toInt()}" }) { o.ask(s.sensKey, it.toInt()) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Salvaschermo", color = pal.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                OutlinedButton({ o.ask("saver", true) }) { Text("Accendi") }
                OutlinedButton({ o.ask("saver", false) }) { Text("Spegni") }
            }
            Text("Equalizzatore dello spettro", color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 19.dp, top = 14.dp))
            Text("cambia solo le barre del display, non il suono", color = pal.sub, fontSize = 13.sp, modifier = Modifier.padding(start = 19.dp, bottom = 4.dp))
            // le modifiche in corso si sommano: si manda sempre l'elenco intero
            var eq by remember { mutableStateOf(s.eq) }
            LaunchedEffect(s) { eq = s.eq }
            listOf("Bassi", "Medio-bassi", "Medi", "Medio-alti", "Alti").forEachIndexed { i, t ->
                SlideRow(t, eq[i].toFloat(), 1f..10f, { "%.1f".format(java.util.Locale.ITALY, it) }) { v ->
                    eq = eq.toMutableList().also { it[i] = Math.round(v * 10) / 10.0 }; o.ask("eq", eq)
                }
            }
            Box(Modifier.padding(horizontal = 19.dp, vertical = 8.dp)) { OutlinedButton({ eq = List(5) { 1.0 }; o.ask("eq", eq) }) { Text("Azzera equalizzatore") } }
        }
    }
}
