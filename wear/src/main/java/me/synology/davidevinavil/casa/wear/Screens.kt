package me.synology.davidevinavil.casa.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ── colori (come l'app del telefono) ─────────────────────────
val BG2 = Color(0xFF1C2226)
val GREY = Color(0xFF8A9599)
val CYAN = Color(0xFF2FC0FF)
val ORANGE = Color(0xFFFF8C00)
val RED = Color(0xFFFF281E)
val BLUE = Color(0xFF2F96FF)
val YELLOW = Color(0xFFFFC93C)
val GREEN = Color(0xFF4CD07D)

private val chipCol @Composable get() = ChipDefaults.chipColors(backgroundColor = BG2)

/** Stato del termostato: testo e colore (come il quadrante della sua pagina). */
fun thermoState(d: Dev): Pair<String, Color> = when {
    d.flame == true && d.dhw -> "acqua calda" to RED
    d.ch == false -> "spento" to BLUE
    d.flame == true -> "riscalda" to RED
    else -> "in attesa" to ORANGE
}

val AC_MODES = listOf("auto" to "↻ Auto", "cool" to "❄ Freddo", "heat" to "☀ Caldo", "dry" to "💧 Deumidifica", "fan" to "༄ Ventola")
val AC_SET = mapOf("auto" to "HEAT_COOL", "cool" to "COOL", "heat" to "HEAT", "dry" to "DRY", "fan" to "FAN_ONLY", "off" to "OFF")
fun acModeLabel(m: String) = AC_MODES.firstOrNull { it.first == m }?.second ?: "Spento"
val AC_FANS = listOf("auto" to "Auto", "low" to "Bassa", "medium" to "Media", "high" to "Alta")
val VANE_V = listOf("Health Up" to "Salute su", "Max Up" to "Max su", "Up" to "Su", "Center" to "Centro",
    "Down" to "Giù", "Max Down" to "Max giù", "Health Down" to "Salute giù", "Auto" to "Auto")
val VANE_H = listOf("Max Left" to "Max sx", "Left" to "Sinistra", "Center" to "Centro", "Right" to "Destra", "Max Right" to "Max dx", "Auto" to "Auto")

/** Rilettura periodica mentre la schermata e' aperta e l'app in primo piano. */
@Composable
fun Poll(ms: Long, block: suspend () -> Unit) {
    val fg by S.fg
    LaunchedEffect(fg) { while (fg) { block(); delay(ms) } }
}

/** Corona: un passo ogni ~scatto (con vibrazione). */
@Composable
fun Modifier.crown(fr: FocusRequester, step: (Int) -> Unit): Modifier {
    val hap = LocalHapticFeedback.current
    var acc by remember { mutableStateOf(0f) }
    return this.onRotaryScrollEvent { e ->
        acc += e.verticalScrollPixels
        val n = (acc / 48f).toInt()
        if (n != 0) { acc -= n * 48f; step(n); hap.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        true
    }.focusRequester(fr).focusable()
}

// ── elenco ─────────────────────────────────────────────────

@Composable
fun Home(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val gates by S.gates
    val err by S.err
    val login by S.login
    // solo con l'elenco davanti (resta sotto le altre schermate)
    Poll(15000) { if (nav.currentDestination?.route == "home") S.load(ctx) }
    val st = rememberScalingLazyListState()
    Scaffold(timeText = { TimeText() }) {
        ScalingLazyColumn(Modifier.fillMaxSize(), state = st) {
            if (!login) {
                item { Text("Apri Casa sul telefono per entrare", textAlign = TextAlign.Center, color = GREY, fontSize = 13.sp) }
                item { Chip(onClick = { scope.launch { AuthSync.ask(ctx); delay(2500); S.load(ctx) } }, label = { Text("Riprova") }, colors = chipCol) }
                return@ScalingLazyColumn
            }
            err?.let { m -> item { Text(m, color = ORANGE, fontSize = 12.sp, textAlign = TextAlign.Center) } }
            if (devs == null && gates.isEmpty()) item { Text("…", color = GREY) }
            if (gates.isNotEmpty()) {
                item { ListHeader { Text("Accessi") } }
                items(gates) { g ->
                    val open = g.stato == "aperto"
                    Chip(onClick = { nav.navigate("gate/" + g.key) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(g.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(if (!g.online) "non in linea" else g.stato ?: g.devName, color = if (open) YELLOW else GREY, maxLines = 1) },
                        icon = { Box(Modifier.size(10.dp).clip(CircleShape).background(if (open) YELLOW else if (g.online) GREEN else GREY)) },
                        colors = chipCol)
                }
            }
            val l = devs.orEmpty().filter { it.ok }
            val th = l.filter { it.type == "thermostat" }
            if (th.isNotEmpty()) {
                item { ListHeader { Text("Termostati") } }
                items(th) { d ->
                    val (s, c) = thermoState(d)
                    Chip(onClick = { nav.navigate("thermo/" + d.id) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(if (!d.online) "non in linea" else d2(d.cur) + "° → " + d2(d.tgt) + "° · " + s, color = if (d.online) c else GREY, maxLines = 1) },
                        colors = chipCol)
                }
            }
            val ac = l.filter { it.type == "ac" }
            if (ac.isNotEmpty()) {
                item { ListHeader { Text("Clima") } }
                items(ac) { d ->
                    val off = d.mode.isBlank() || d.mode.equals("off", true)
                    Chip(onClick = { nav.navigate("ac/" + d.id) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(if (!d.online) "non in linea" else d1(d.cur) + "° · " + if (off) "spento" else d.mode.lowercase() + " " + d1(d.tgt) + "°", color = if (off || !d.online) GREY else CYAN, maxLines = 1) },
                        colors = chipCol)
                }
            }
            val se = l.filter { it.type == "sensor" }
            if (se.isNotEmpty()) {
                item { ListHeader { Text("Sensori") } }
                items(se) { d ->
                    Chip(onClick = { scope.launch { S.load(ctx) } }, modifier = Modifier.fillMaxWidth(),
                        label = { Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(if (!d.online) "non in linea" else listOfNotNull(d.cur?.let { d2(it) + "°" }, d.hum?.let { d2(it) + "%" }).joinToString(" · "), color = GREY, maxLines = 1) },
                        colors = chipCol)
                }
            }
        }
    }
}

// ── accesso ────────────────────────────────────────────────

@Composable
fun GateScreen(key: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val gates by S.gates
    val g = gates.firstOrNull { it.key == key } ?: return
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val open = g.stato == "aperto"
    Scaffold(timeText = { TimeText() }) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(g.devName, color = GREY, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp))
            Button(onClick = {
                if (busy) return@Button
                busy = true; msg = "invio…"
                scope.launch {
                    val e = withContext(Dispatchers.IO) { Api.open(ctx, g) }
                    msg = e ?: "inviato ✓"
                    busy = false
                    // stato del cancello: si rilegge mentre si muove
                    for (t in listOf(3000L, 5000L, 7000L, 15000L)) { delay(t); S.load(ctx) }
                }
            }, modifier = Modifier.size(96.dp), colors = ButtonDefaults.buttonColors(backgroundColor = if (open) YELLOW else CYAN)) {
                Text(g.label, color = Color(0xFF111111), fontWeight = FontWeight.Medium, fontSize = 16.sp, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(8.dp))
            Text(msg ?: if (!g.online) "non in linea" else g.stato ?: "", color = if (msg == null && open) YELLOW else GREY, fontSize = 12.sp)
        }
    }
}

// ── termostato ─────────────────────────────────────────────

@Composable
fun ThermoScreen(id: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val d = devs?.firstOrNull { it.id == id } ?: return
    var th by remember { mutableStateOf<Thermo?>(null) }
    var tgt by remember { mutableStateOf<Double?>(null) }
    var touched by remember { mutableStateOf(0L) }
    var msg by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    Poll(5000) {
        if (System.currentTimeMillis() - touched < 4000) return@Poll
        S.load(ctx, withGates = false)
        th = withContext(Dispatchers.IO) { try { Api.thermo(ctx, id) } catch (e: Exception) { null } } ?: th
        if (System.currentTimeMillis() - touched >= 4000) tgt = null
    }
    val shown = tgt ?: d.tgt
    fun change(n: Int, st: Double) {
        val v = (((shown ?: 20.0) + n * st) * 100).roundToInt() / 100.0
        tgt = v.coerceIn(5.0, 30.0)
        touched = System.currentTimeMillis()
        job?.cancel()
        job = scope.launch {
            delay(800)   // un solo comando dopo l'ultimo scatto
            msg = withContext(Dispatchers.IO) { Api.thermoTarget(ctx, id, tgt!!) }
            touched = System.currentTimeMillis()
        }
    }
    fun sw(name: String, on: Boolean, apply: (Thermo) -> Thermo) {
        th = apply(th ?: Thermo(null, null, null))
        touched = System.currentTimeMillis()
        scope.launch { msg = withContext(Dispatchers.IO) { Api.thermoSwitch(ctx, id, name, on) }; delay(1500); touched = 0; S.load(ctx, withGates = false) }
    }
    val pager = rememberPagerState(pageCount = { 2 })
    val fr0 = remember { FocusRequester() }
    val fr1 = remember { FocusRequester() }
    LaunchedEffect(pager.currentPage) { try { (if (pager.currentPage == 0) fr0 else fr1).requestFocus() } catch (e: Exception) { } }
    val (stato, col) = thermoState(d)
    Scaffold(timeText = { if (pager.currentPage == 0) TimeText() }) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (page == 0) Box(Modifier.fillMaxSize().crown(fr0) { change(it, 0.1) }, contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = (((shown ?: 5.0) - 5.0) / 25.0).toFloat().coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxSize().padding(3.dp), startAngle = 135f, endAngle = 45f,
                    indicatorColor = col, trackColor = BG2, strokeWidth = 5.dp)
                // distribuita su tutto il quadrante (sotto l'ora, sopra il bordo)
                Column(Modifier.fillMaxSize().padding(top = 30.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(d.name, color = GREY, fontSize = 12.sp, maxLines = 1)
                        Text("● " + stato, color = col, fontSize = 12.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(d2(d.cur) + "°", fontSize = 44.sp, fontWeight = FontWeight.Medium)
                        Text("obiettivo " + d2(shown) + "°" + (d.hum?.let { " · " + d2(it) + "%" } ?: ""), color = GREY, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(44.dp)) {
                        RoundKey("−", size = 46) { change(-1, 0.1) }
                        RoundKey("+", size = 46) { change(1, 0.1) }
                    }
                    Text(msg ?: "", color = ORANGE, fontSize = 11.sp)
                }
            } else {
                val sc = rememberScrollState()
                Column(Modifier.fillMaxSize().crown(fr1) { scope.launch { sc.scrollBy(it * 48f) } }.verticalScroll(sc)
                    .padding(horizontal = 14.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Comandi", color = GREY, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Seg("☀ Giorno", th?.day == true, Modifier.weight(1f)) { sw("Target mode", true) { it.copy(day = true) } }
                        Seg("☾ Notte", th?.day == false, Modifier.weight(1f)) { sw("Target mode", false) { it.copy(day = false) } }
                    }
                    Toggle("Riscaldamento", th?.ch ?: d.ch ?: false) { v -> sw("Boiler Central Heating enabled", v) { it.copy(ch = v) } }
                    Toggle("Programma orario", th?.timer ?: false) { v -> sw("Timer enable", v) { it.copy(timer = v) } }
                    Chip(onClick = {}, modifier = Modifier.fillMaxWidth(), colors = chipCol,
                        label = { Text("Caldaia") },
                        secondaryLabel = { Text(when { d.flame == true && d.dhw -> "fiamma · acqua calda"; d.flame == true -> "fiamma accesa"; d.ch == false -> "riscaldamento spento"; else -> "fiamma spenta" }, color = col) })
                    msg?.let { Text(it, color = ORANGE, fontSize = 10.sp) }
                }
            }
        }
    }
}

@Composable
fun RoundKey(t: String, bg: Color = BG2, fg: Color = Color.White, size: Int = 36, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.size(size.dp), colors = ButtonDefaults.buttonColors(backgroundColor = bg)) {
        Text(t, fontSize = (size / 2).sp, color = fg)
    }
}

@Composable
fun Seg(t: String, on: Boolean, m: Modifier, onClick: () -> Unit) {
    Box(m.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (on) CYAN else BG2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, color = if (on) Color(0xFF111111) else Color.White, fontSize = 12.sp)
    }
}

@Composable
fun Toggle(t: String, on: Boolean, set: (Boolean) -> Unit) {
    ToggleChip(checked = on, onCheckedChange = set, modifier = Modifier.fillMaxWidth(),
        label = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        toggleControl = { Switch(checked = on) })
}

// ── climatizzatore ─────────────────────────────────────────

@Composable
fun AcScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val d = devs?.firstOrNull { it.id == id } ?: return
    var ac by remember { mutableStateOf<Ac?>(null) }
    var touched by remember { mutableStateOf(0L) }
    var msg by remember { mutableStateOf<String?>(null) }
    var tJob by remember { mutableStateOf<Job?>(null) }
    var vJob by remember { mutableStateOf<Job?>(null) }
    var hJob by remember { mutableStateOf<Job?>(null) }
    val p = Api.prefs(ctx)
    Poll(5000) {
        if (System.currentTimeMillis() - touched < 4000) return@Poll
        val a = withContext(Dispatchers.IO) { try { Api.ac(ctx, id) } catch (e: Exception) { null } }
        if (a != null && System.currentTimeMillis() - touched >= 4000) {
            ac = a
            if (a.mode != "off") p.edit().putString("acl_$id", a.mode).apply()   // per riaccendere
        }
    }
    val a = ac
    fun now() { touched = System.currentTimeMillis() }
    fun send(q: String) { now(); scope.launch { msg = withContext(Dispatchers.IO) { Api.acSet(ctx, id, q) }; now() } }
    fun temp(n: Int) {
        val c = a ?: return
        val v = ((c.target ?: 24.0) + n).coerceIn(16.0, 30.0)
        ac = c.copy(target = v); now()
        tJob?.cancel()
        tJob = scope.launch { delay(800); msg = withContext(Dispatchers.IO) { Api.acSet(ctx, id, "target_temperature=" + "%.1f".format(java.util.Locale.ROOT, v)) }; now() }
    }
    // alette: ogni tocco passa alla posizione dopo; parte solo l'ultima scelta
    fun vane(vert: Boolean) {
        val c = a ?: return
        val l = if (vert) VANE_V else VANE_H
        val cur = l.indexOfFirst { it.first == if (vert) c.vs else c.hs }
        val nx = l[(cur + 1).mod(l.size)].first
        ac = if (vert) c.copy(vs = nx) else c.copy(hs = nx); now()
        val run = suspend { delay(700); msg = withContext(Dispatchers.IO) { Api.acVane(ctx, id, vert, nx) }; now() }
        if (vert) { vJob?.cancel(); vJob = scope.launch { run() } } else { hJob?.cancel(); hJob = scope.launch { run() } }
    }
    val pager = rememberPagerState(pageCount = { 2 })
    val fr0 = remember { FocusRequester() }
    val fr1 = remember { FocusRequester() }
    LaunchedEffect(pager.currentPage) { try { (if (pager.currentPage == 0) fr0 else fr1).requestFocus() } catch (e: Exception) { } }
    val off = a == null || a.mode == "off"
    Scaffold(timeText = { if (pager.currentPage == 0) TimeText() }) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (page == 0) Box(Modifier.fillMaxSize().crown(fr0) { temp(it) }, contentAlignment = Alignment.Center) {
                if (a == null) { Text(if (!d.online) "non in linea" else "…", color = GREY); return@Box }
                Column(Modifier.fillMaxSize().padding(top = 30.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly) {
                    Text(d.name + " · stanza " + d1(a.current) + "°", color = GREY, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 34.dp))
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(BG2).clickable { nav.navigate("acmode/$id") }.padding(horizontal = 16.dp, vertical = 7.dp)) {
                        Text(acModeLabel(a.mode) + "  ›", color = if (off) GREY else CYAN, fontSize = 14.sp)
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                        RoundKey("−", size = 44) { temp(-1) }
                        Text(d1(a.target) + "°", fontSize = 44.sp, fontWeight = FontWeight.Medium, color = if (off) GREY else Color.White,
                            textAlign = TextAlign.Center)
                        RoundKey("+", size = 44) { temp(1) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Vane("↕", VANE_V.firstOrNull { it.first == a.vs }?.second ?: a.vs) { vane(true) }
                        Button(onClick = {
                            val m = if (off) (p.getString("acl_$id", null) ?: "cool") else "off"
                            ac = a.copy(mode = m)
                            send("mode=" + AC_SET.getValue(m))
                        }, modifier = Modifier.size(44.dp), colors = ButtonDefaults.buttonColors(backgroundColor = if (off) BG2 else CYAN)) {
                            PowerIcon(if (off) Color.White else Color(0xFF111111))
                        }
                        if (a.hasH) Vane("↔", VANE_H.firstOrNull { it.first == a.hs }?.second ?: a.hs) { vane(false) }
                        else Spacer(Modifier.width(76.dp))
                    }
                    Text(msg ?: "", color = ORANGE, fontSize = 11.sp)
                }
            } else {
                val sc = rememberScrollState()
                Column(Modifier.fillMaxSize().crown(fr1) { scope.launch { sc.scrollBy(it * 48f) } }.verticalScroll(sc)
                    .padding(horizontal = 14.dp, vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Ventola", color = GREY, fontSize = 12.sp)
                    AC_FANS.forEach { (k, t) ->
                        val on = a?.fan == k
                        Chip(onClick = { a?.let { ac = it.copy(fan = k) }; send("fan_mode=" + k.uppercase()) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text(t) }, icon = { if (on) Text("✓", color = Color(0xFF111111)) },
                            colors = ChipDefaults.chipColors(backgroundColor = if (on) CYAN else BG2, contentColor = if (on) Color(0xFF111111) else Color.White))
                    }
                    msg?.let { Text(it, color = ORANGE, fontSize = 10.sp) }
                }
            }
        }
    }
}

/** Simbolo di accensione disegnato (il carattere ⏻ manca nel font dell'orologio). */
@Composable
fun PowerIcon(c: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.minDimension
        val st = Stroke(width = w * 0.13f, cap = StrokeCap.Round)
        drawArc(c, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(w * 0.1f, w * 0.14f), size = Size(w * 0.8f, w * 0.8f), style = st)
        drawLine(c, Offset(w / 2, w * 0.02f), Offset(w / 2, w * 0.5f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
    }
}

@Composable
fun Vane(ic: String, t: String, onClick: () -> Unit) {
    Box(Modifier.width(76.dp).height(36.dp).clip(RoundedCornerShape(18.dp)).background(BG2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text("$ic $t", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
fun AcModeScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cur by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { cur = withContext(Dispatchers.IO) { try { Api.ac(ctx, id)?.mode } catch (e: Exception) { null } } }
    Scaffold(timeText = { TimeText() }) {
        ScalingLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 24.dp, bottom = 24.dp)) {
            item { ListHeader { Text("Modo") } }
            items(AC_MODES) { (k, t) ->
                val on = cur == k
                Chip(onClick = {
                    cur = k
                    Api.prefs(ctx).edit().putString("acl_$id", k).apply()
                    scope.launch { withContext(Dispatchers.IO) { Api.acSet(ctx, id, "mode=" + AC_SET.getValue(k)) }; nav.popBackStack() }
                }, modifier = Modifier.fillMaxWidth(), label = { Text(t) }, icon = { if (on) Text("✓", color = Color(0xFF111111)) },
                    colors = ChipDefaults.chipColors(backgroundColor = if (on) CYAN else BG2, contentColor = if (on) Color(0xFF111111) else Color.White))
            }
        }
    }
}


