package me.synology.davidevinavil.casa.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.layout.layoutId
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.widthIn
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
import androidx.wear.compose.material.ToggleChipDefaults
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
    val tick by S.tick
    // riparte subito a ogni notifica push (tick) e quando l'app torna in primo piano;
    // un errore di una lettura non ferma piu' il giro (prima il giro si fermava e lo stato restava vecchio)
    LaunchedEffect(fg, tick) {
        while (fg) {
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
            delay(ms)
        }
    }
}

/** Corona per le schermate di SwipeDismissableNavHost: il fuoco lo riprende da sola ogni volta che torna in primo piano (come nell'app MPD). */
@OptIn(androidx.wear.compose.foundation.ExperimentalWearFoundationApi::class)
@Composable
fun Modifier.crownActive(step: (Int) -> Unit): Modifier {
    val hap = LocalHapticFeedback.current
    val fr = androidx.wear.compose.foundation.rememberActiveFocusRequester()
    val f by androidx.compose.runtime.rememberUpdatedState(step)
    var acc by remember { mutableStateOf(0f) }
    return this.onRotaryScrollEvent { e ->
        acc += e.verticalScrollPixels
        val n = (acc / 48f).toInt()
        if (n != 0) { acc -= n * 48f; f(n); hap.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        true
    }.focusRequester(fr).focusable()
}

/** Valore in modifica nel popup (rotella): v = valore mostrato, t = ultimo scatto (per i 3 s). */
class EditVal(v0: Double) {
    var v by mutableStateOf(v0)
    var t by mutableStateOf(System.currentTimeMillis())
}

/**
 * Popup del valore: la pagina resta dietro, il valore in un cerchio piu' grande.
 * Rotella = scatti del dispositivo (li gestisce la pagina). Tocco o 3 s fermo:
 * accetta e invia; swipe (o indietro): scarta, non parte niente.
 */
@Composable
fun ValuePopup(e: EditVal, text: String, col: Color, step: (Int) -> Unit, onAccept: () -> Unit, onDiscard: () -> Unit) {
    val k = LocalConfiguration.current.screenWidthDp / 248f
    LaunchedEffect(e.t) { delay(3000); onAccept() }
    androidx.activity.compose.BackHandler { onDiscard() }
    var dx by remember { mutableStateOf(0f) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(30); try { fr.requestFocus() } catch (x: Exception) { } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)).crown(fr) { n -> step(n) }
        .pointerInput(Unit) {
            detectDragGestures(onDragStart = { dx = 0f }, onDragEnd = { if (kotlin.math.abs(dx) > 40f) onDiscard() }) { ch, d -> ch.consume(); dx += d.x }
        }
        .pointerInput(Unit) { detectTapGestures { onAccept() } }, contentAlignment = Alignment.Center) {
        Box(Modifier.size((128 * k).dp).clip(CircleShape).background(Color(0xFF14202A)).border((3 * k).dp, col, CircleShape), contentAlignment = Alignment.Center) {
            Text(text, color = Color.White, fontSize = (38 * k).sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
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

/** Elemento della schermata a icone (e del riquadro Casa). [key]: g:<dev>|<azione>, t:<id>, a:<id>, s:<id>. */
data class HomeItem(val key: String, val label: String, val route: String)

fun gateRes(az: String, open: Boolean = false) = when (az.lowercase()) {
    "garage" -> if (open) R.drawable.g_garage_o else R.drawable.g_garage
    "cancellino" -> if (open) R.drawable.g_cancellino_o else R.drawable.g_cancellino
    else -> if (open) R.drawable.g_cancello_o else R.drawable.g_cancello
}

/** Tutti gli elementi, in ordine: accessi, termostati, clima, sensori. */
fun homeItems(gates: List<Gate>, devs: List<Dev>?): List<HomeItem> {
    val l = devs.orEmpty().filter { it.ok }
    return gates.map { HomeItem("g:" + it.key, it.label, "gate/" + it.key) } +
        l.filter { it.type == "thermostat" }.map { HomeItem("t:" + it.id, it.name, "thermo/" + it.id) } +
        l.filter { it.type == "ac" }.map { HomeItem("a:" + it.id, it.name, "ac/" + it.id) } +
        l.filter { it.type == "sensor" }.map { HomeItem("s:" + it.id, it.name, "") }
}

/** Temperatura della stanza dei condizionatori (sensore scelto sul telefono), letta dall'elenco. */
object Rooms {
    val v = androidx.compose.runtime.mutableStateMapOf<String, Double?>()
    suspend fun load(ctx: android.content.Context, devs: List<Dev>?) = withContext(Dispatchers.IO) {
        devs.orEmpty().filter { it.type == "ac" && it.ok }.forEach { d ->
            val r = try { Api.acRoom(ctx, d.id, devs) } catch (e: Exception) { null }
            v[d.id] = r?.first
            Api.prefs(ctx).edit().putString("room_" + d.id, r?.let { "${it.first ?: ""}|${it.second ?: ""}" } ?: "").apply()
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Home(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val gates by S.gates
    val err by S.err
    val login by S.login
    // aggiornamento dell'app: una volta al giorno aprendo Casa
    LaunchedEffect(Unit) { Upd.auto(ctx) }
    val act = ctx as? android.app.Activity
    val updMsg by Upd.msg
    val updAvail by Upd.avail
    // solo con la home davanti (resta sotto le altre schermate)
    Poll(8000) { if (nav.currentDestination?.route == "home") { S.load(ctx); Rooms.load(ctx, S.devs.value) } }
    // esito del tocco su ciascun accesso ("invio…", "✓", errore)
    val gmsg = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    fun openGate(g: Gate) {
        if (gmsg[g.key] == "invio…") return
        gmsg[g.key] = "invio…"
        scope.launch {
            val e = withContext(Dispatchers.IO) { Api.open(ctx, g) }
            Haptic.result(ctx, e)
            gmsg[g.key] = e ?: "✓"
            // stato del cancello: si rilegge mentre si muove
            for (t in listOf(2500L, 3000L, 4000L, 6000L)) { delay(t); if (gmsg[g.key] != "invio…") gmsg.remove(g.key); S.load(ctx) }
        }
    }
    val l = devs.orEmpty().filter { it.ok }
    val th = l.filter { it.type == "thermostat" }
    val ac = l.filter { it.type == "ac" }
    // sensori: anche i termostati (temperatura e umidita' della stanza, con il loro grafico)
    val se = l.filter { it.type == "thermostat" || it.type == "sensor" }
    val cams by Cams.list
    LaunchedEffect(Unit) { Cams.load(ctx) }
    Scaffold(timeText = {
        // aggiornamento disponibile: l'avviso sta al posto dell'ora (non occupa spazio tra i pallini)
        if (updAvail) {
            val short = updMsg?.let { m -> Regex("\\d+%").find(m)?.value ?: if (m.contains("install")) "installo…" else if (m.contains("conferm")) "conferma" else null } ?: "Aggiorna"
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.TopCenter) {
                Text("⟳ $short", Modifier.widthIn(max = 110.dp).clip(RoundedCornerShape(12.dp)).background(CYAN)
                    .clickable { act?.let { Upd.start(it) } }.padding(horizontal = 10.dp, vertical = 3.dp),
                    color = Color(0xFF111111), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else TimeText()
    }) {
        // in fondo spazio in piu': scorrendo, Impostazioni arriva intera al centro dello schermo
        CenterScroll(gap = 4, bottom = 90, more = true) {
            if (!login) {
                run { Text("Apri Casa sul telefono per entrare", textAlign = TextAlign.Center, color = GREY, fontSize = 13.sp) }
                run { Chip(onClick = { scope.launch { AuthSync.ask(ctx); delay(2500); S.load(ctx) } }, label = { Text("Riprova", maxLines = 1, overflow = TextOverflow.Ellipsis) }, colors = chipCol) }
                return@CenterScroll
            }
            err?.let { m -> run { Text(m, color = ORANGE, fontSize = 12.sp, textAlign = TextAlign.Center) } }
            if (devs == null && gates.isEmpty()) run { Text("…", color = GREY) }
            @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
            // pagine scelte in ⚙ → Organizza home (o dal telefono): fino a 3, ognuna fino a 9 pallini
            LaunchedEffect(devs, gates, cams, hv) { HomeCfg.publish(ctx) }
            val cfg = HomeCfg.cur(ctx)
            val k = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 248f
            var first = true
            androidx.compose.runtime.CompositionLocalProvider(LocalCell provides (44 * k).dp) {
                cfg.pages.forEach { keys ->
                    val rows = cellRows(keys, nav)
                    if (rows.isEmpty()) return@forEach
                    if (!first) PageBreak()
                    first = false
                    rows.forEach { it() }
                }
            }
            run {
                // pulsante piu' piccolo, fuori dallo schermo all'apertura: si vede solo scorrendo (la freccina lo dice)
                // stessa misura delle voci dentro le impostazioni (Chip a tutta larghezza)
                PageBreak()
                // intestazione come quella del menu Impostazioni
                Head("Menu")
                Chip(onClick = { nav.navigate("settings") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD,
                    colors = ChipDefaults.chipColors(backgroundColor = BG2),
                    icon = { Image(painterResource(R.drawable.ic_settings), null, Modifier.size(18.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(GREY)) },
                    label = { Text("Impostazioni", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                // aggiornamento e versione: qui, sotto Impostazioni (non piu' dentro le impostazioni)
                Chip(onClick = { act?.let { Upd.start(it) } }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD,
                    colors = ChipDefaults.chipColors(backgroundColor = BG2),
                    label = { Text("Aggiornamento app", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(updMsg ?: "tocca per controllare", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                val ver = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "" } }
                PageFoot { Text("Casa $ver", color = GREY, fontSize = 11.sp) }
            }
        }
    }
}

/** Misura dei pallini (la pagina principale li vuole piu' piccoli: ci stanno tutti senza scorrere). */
val LocalCell = androidx.compose.runtime.compositionLocalOf { 50.dp }

/** Modo del condizionatore dalla lista ("off" se spento). */
fun acModeOf(d: Dev): String = d.mode.lowercase().let { if (it.isBlank()) "off" else if (it == "heat_cool") "auto" else if (it == "fan_only") "fan" else it }

val THERMO_IC = ImageVector.Builder(defaultWidth = 14.dp, defaultHeight = 14.dp, viewportWidth = 10f, viewportHeight = 18f)
    .addPath(addPathNodes("M4 2v9.5a3.2 3.2 0 1 0 2 0V2a1 1 0 0 0-2 0z"), stroke = SolidColor(Color.White), strokeLineWidth = 1.6f).build()

/** Elenco di un tipo (t termostati, a clima, s sensori): tocco = la sua pagina. */
@Composable
fun GroupScreen(k: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val devs by S.devs
    Poll(8000) { if (nav.currentDestination?.route == "group/{k}") { S.load(ctx, withGates = false); if (k == "a") Rooms.load(ctx, S.devs.value) } }
    val l = devs.orEmpty().filter { it.ok && when (k) { "t" -> it.type == "thermostat"; "a" -> it.type == "ac"; else -> it.type == "thermostat" || it.type == "sensor" } }
        .let { x -> if (k == "s") x.sortedBy { if (it.type == "thermostat") 0 else 1 } else x }
        // clima nell'ordine scelto, senza i nascosti
        .let { x -> if (k == "a") HomeList.sort(ctx, x.map { "a:" + it.id }).filter { it !in HomeList.hidden(ctx) }.mapNotNull { kk -> x.firstOrNull { "a:" + it.id == kk } } else x }
        .let { x -> if (k == "s") x else x.take(9) }   // termostati e clima: al massimo 9
    val scope = rememberCoroutineScope()
    // clima: modo appena comandato con ⏻ (si mostra subito, finche' il clima non lo conferma)
    val pend = remember { androidx.compose.runtime.mutableStateMapOf<String, Pair<String, Long>>() }
    fun power(d: Dev) {
        val m = pend[d.id]?.first ?: acModeOf(d)
        scope.launch {
            // accensione: l'ultimo modo lo dice il condizionatore (letto adesso); sconosciuto -> elenco dei modi
            val nm = if (m == "off") withContext(Dispatchers.IO) { Api.acLast(ctx, d.id, Api.ac(ctx, d.id)) } ?: run { nav.navigate("acmode/" + d.id); return@launch } else "off"
            pend[d.id] = nm to System.currentTimeMillis()
            val e = withContext(Dispatchers.IO) { Api.acSet(ctx, d.id, "mode=" + AC_SET.getValue(nm)) }
            Haptic.result(ctx, e)
            if (e != null) pend.remove(d.id)
            for (t in listOf(1500L, 3000L, 6000L)) { delay(t); S.load(ctx, withGates = false) }
            pend.remove(d.id)
        }
    }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll {
            run { Text(when (k) { "t" -> "Termostati"; "a" -> "Clima"; else -> "Sensori" }, color = GREY, fontSize = 13.sp) }
            (l).forEach { d ->
                val (sub, sc, dot) = when (k) {
                    "t" -> thermoState(d).let { (s, c) -> Triple(d2(d.cur) + "° → " + f1(d.tgt) + "° · " + s, c, c) }
                    "a" -> (pend[d.id]?.first ?: acModeOf(d)).let { m ->
                        val off = m == "off"
                        Triple(d1(Rooms.v[d.id] ?: d.cur) + "° · " + (if (off) "spento" else acModeLabel(m).substringAfter(" ").lowercase() + " " + d1(d.tgt) + "°"),
                            if (off) GREY else acColor(m), if (off) null else acColor(m))
                    }
                    else -> Triple(listOfNotNull(d.cur?.let { d2(it) + "°" }, d.hum?.let { d2(it) + "%" }).joinToString(" · "), CYAN, null)
                }
                Row(Modifier.fillMaxWidth().rowH().clip(RoundedCornerShape(50)).background(BG2)
                    .clickable { nav.navigate(when (k) { "t" -> "thermo/"; "a" -> "ac/"; else -> "sens/" } + d.id) }
                    .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (!d.online) "non in linea" else sub, color = if (d.online) sc else GREY, fontSize = 11.sp, maxLines = 1)
                    }
                    if (k == "a") {
                        // ⏻ come nel riquadro Clima: spento -> acceso nel modo scelto; acceso -> spento
                        val m = pend[d.id]?.first ?: acModeOf(d)
                        val off = m == "off"
                        Box(Modifier.size(32.dp).clip(CircleShape).background(if (off) Color(0xFF0D0D0D) else acColor(m))
                            .let { if (off) it.border(1.5.dp, Color(0xFF3A4247), CircleShape) else it }
                            .clickable { power(d) }, contentAlignment = Alignment.Center) {
                            PowerIcon(if (off) Color.White else Color(0xFF111111))
                        }
                    } else if (dot != null) Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                    // sensori: mini grafico delle 24 ore (temperatura arancio, umidita' azzurra)
                    if (k == "s") {
                        val h = Hist.get(d.id, 2)
                        LaunchedEffect(d.id) { Hist.load(ctx, d.id, 2, 48) }
                        if (h != null) Box(Modifier.width(56.dp).height(26.dp)) { Chart(h.first, h.second, mini = true) }
                    }
                }
            }
        }
    }
}

/** Storici dei sensori (5 minuti per intervallo, 1 minuto per l'ora). */
object Hist {
    private val v = androidx.compose.runtime.mutableStateMapOf<String, Pair<List<Double?>, List<Double?>?>>()
    private val t = HashMap<String, Long>()
    fun get(id: String, z: Int) = v["$id/$z"]
    suspend fun load(ctx: android.content.Context, id: String, z: Int, n: Int) {
        val k = "$id/$z"
        if (System.currentTimeMillis() - (t[k] ?: 0) < (if (z == 3) 60_000 else 300_000)) return
        t[k] = System.currentTimeMillis()
        withContext(Dispatchers.IO) { try { Api.hist(ctx, id, z, n) } catch (e: Exception) { null } }?.let { v[k] = it }
    }
}

/** Grafico: temperatura (arancio) e umidita' (azzurro, tratteggiata), ognuna con la sua scala. */
@Composable
fun Chart(t: List<Double?>, h: List<Double?>?, mini: Boolean = false) {
    Canvas(Modifier.fillMaxSize()) {
        fun line(vals: List<Double?>, c: Color, w: Float, dash: Boolean) {
            val ok = vals.filterNotNull()
            if (ok.size < 2) return
            val lo = ok.min(); val hi = ok.max(); val sp = (hi - lo).takeIf { it > 0.0001 } ?: 1.0
            val path = androidx.compose.ui.graphics.Path()
            var pen = false
            vals.forEachIndexed { i, x ->
                if (x == null) { pen = false; return@forEachIndexed }
                val px = i / (vals.size - 1f) * size.width
                val py = (1f - ((x - lo) / sp).toFloat()) * (size.height - w * 2) + w
                if (pen) path.lineTo(px, py) else path.moveTo(px, py)
                pen = true
            }
            drawPath(path, c, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = if (dash) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(w * 2.5f, w * 2.5f)) else null))
        }
        if (h != null) line(h, CYAN, if (mini) 1.2.dp.toPx() else 1.5.dp.toPx(), !mini)
        line(t, ORANGE, if (mini) 1.6.dp.toPx() else 2.dp.toPx(), false)
    }
}

/** Pagina del sensore: valori, grafico e intervallo (1 h, 24 h, 7 g; anche con la corona). */
@Composable
fun SensScreen(id: String) {
    val ctx = LocalContext.current
    val devs by S.devs
    val d = devs?.firstOrNull { it.id == id } ?: return
    var z by remember { mutableStateOf(2) }
    val zs = listOf(3 to "1 h", 2 to "24 h", 1 to "7 g")
    LaunchedEffect(z) { Hist.load(ctx, id, z, 96) }
    Poll(30000) { S.load(ctx, withGates = false) }
    val h = Hist.get(id, z)
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { fr.requestFocus() } catch (e: Exception) { } }
    val k = LocalConfiguration.current.screenWidthDp / 248f
    Scaffold(timeText = { TimeText() }) {
        Box(Modifier.fillMaxSize().crown(fr) { n -> val i = (zs.indexOfFirst { it.first == z } + n).coerceIn(0, zs.size - 1); z = zs[i].first }) {
            Text(d.name, color = GREY, fontSize = (13 * k).sp, maxLines = 1, modifier = Modifier.at(0.5f, 0.18f))
            Row(Modifier.at(0.5f, 0.32f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((6 * k).dp)) {
                Text(d2(d.cur) + "°", fontSize = (32 * k).sp, fontWeight = FontWeight.Medium)
                d.hum?.let { Text(d2(it) + "%", color = CYAN, fontSize = (14 * k).sp, modifier = Modifier.padding(bottom = (6 * k).dp)) }
            }
            val ok = h?.first?.filterNotNull().orEmpty()
            // massimo e minimo: temperatura in grigio a sinistra, umidita' in azzurro a destra
            if (ok.isNotEmpty()) {
                Text("max " + d1(ok.max()) + "°", color = GREY, fontSize = (9 * k).sp, modifier = Modifier.at(0.30f, 0.45f))
                Text("min " + d1(ok.min()) + "°", color = GREY, fontSize = (9 * k).sp, modifier = Modifier.at(0.30f, 0.70f))
            }
            val okh = h?.second?.filterNotNull().orEmpty()
            if (okh.isNotEmpty()) {
                Text("max " + d1(okh.max()) + "%", color = CYAN, fontSize = (9 * k).sp, modifier = Modifier.at(0.70f, 0.45f))
                Text("min " + d1(okh.min()) + "%", color = CYAN, fontSize = (9 * k).sp, modifier = Modifier.at(0.70f, 0.70f))
            }
            Box(Modifier.at(0.5f, 0.575f).width((188 * k).dp).height((52 * k).dp)) {
                if (h != null) Chart(h.first, h.second) else Text("…", color = GREY, modifier = Modifier.align(Alignment.Center))
            }
            Row(Modifier.at(0.5f, 0.81f), horizontalArrangement = Arrangement.spacedBy((6 * k).dp)) {
                zs.forEach { (zz, l) ->
                    val on = zz == z
                    Box(Modifier.width((40 * k).dp).height((24 * k).dp).clip(RoundedCornerShape(50)).background(if (on) CYAN else BG2).clickable { z = zz },
                        contentAlignment = Alignment.Center) {
                        Text(l, color = if (on) Color(0xFF111111) else GREY, fontSize = (11 * k).sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/**
 * Contenuto in cima al quadrante, centrato in orizzontale, e scorrevole con dito e
 * corona se non ci sta. ScalingLazyColumn metteva al centro il secondo
 * elemento: la schermata si apriva spostata in basso.
 */
@Composable
fun CenterScroll(gap: Int = 5, bottom: Int = 36, more: Boolean = false, show: Int? = null, onCrown: ((Int) -> Unit)? = null, content: @Composable () -> Unit) {
    // A pagine: lo scorrimento scatta di una schermata intera (dito verso l'alto = pagina sotto,
    // verso il basso = pagina sopra; corona a scatti). Ogni pagina ha solo elementi interi:
    // quello che non ci sta passa in cima alla pagina dopo. PageBreak() forza una pagina nuova.
    val sc = rememberScrollState()
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { try { fr.requestFocus() } catch (e: Exception) { } }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val hPx = constraints.maxHeight
        val hDp = maxHeight
        val pages = remember { androidx.compose.runtime.mutableIntStateOf(1) }
        // pagina in cui ci si trova, letta dallo scorrimento (che sopravvive al ritorno da un'altra schermata)
        val page by remember(hPx) { androidx.compose.runtime.derivedStateOf { if (hPx > 0) (sc.value + hPx / 2) / hPx else 0 } }
        var from by remember { mutableStateOf(0) }
        fun go(p: Int) { val t = p.coerceIn(0, pages.intValue - 1); scope.launch { sc.animateScrollTo(t * hPx) } }
        var drag by remember { mutableStateOf(0f) }
        // pagina di ogni elemento (scritta dal layout): serve a portare in vista l'elemento [show]
        val childPage = remember { IntArray(128) }
        LaunchedEffect(show, hPx, pages.intValue) {
            if (show != null && hPx > 0) { delay(30); val t = childPage[show.coerceIn(0, 127)].coerceIn(0, pages.intValue - 1); if (t != page) sc.animateScrollTo(t * hPx) }
        }
        Box(Modifier.fillMaxSize()
            .crownActive { n -> if (onCrown != null) onCrown(n) else go(page + (if (n > 0) 1 else -1)) }
            .pointerInput(hPx) {
                detectVerticalDragGestures(
                    onDragStart = { drag = 0f; from = page },
                    onDragEnd = { if (drag < -hPx * 0.1f) go(from + 1) else if (drag > hPx * 0.1f) go(from - 1) else go(from) },
                    onDragCancel = { go(from) },
                ) { ch: androidx.compose.ui.input.pointer.PointerInputChange, dy: Float -> ch.consume(); drag += dy; sc.dispatchRawDelta(-dy) }
            }
            .verticalScroll(sc, enabled = false)) {
            val topPx = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.roundToPx() }
            val botPx = with(androidx.compose.ui.platform.LocalDensity.current) { 22.dp.roundToPx() }
            // altezza delle voci: tre per pagina (sotto il titolo), senza scendere sotto i 38dp
            val rowH = ((hDp - 42.dp - 22.dp - 20.dp - (gap * 3).dp) / 3).coerceIn(38.dp, 52.dp)
            val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { gap.dp.roundToPx() }
            val footPx = with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.roundToPx() }
            // dalla seconda pagina in poi, sopra c'e' la freccina verso l'alto: il contenuto parte un po' piu' giu'
            val upPx = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.roundToPx() }
            androidx.compose.ui.layout.Layout({ androidx.compose.runtime.CompositionLocalProvider(LocalRowH provides rowH) { content() } }, Modifier.fillMaxWidth().padding(horizontal = 10.dp)) { ms, c ->
                fun top(p: Int) = topPx + if (p > 0) upPx else 0
                val w = c.maxWidth
                var pg = 0; var y = 0
                val pos = ArrayList<Triple<androidx.compose.ui.layout.Placeable, Int, Int>>()
                for ((ci, m) in ms.withIndex()) {
                    if (m.layoutId == "brk") { if (y > 0 || pos.isNotEmpty()) { pg++; y = 0 }; continue }
                    val pl = m.measure(androidx.compose.ui.unit.Constraints(maxWidth = w))
                    // piede: in fondo alla pagina in corso (nello spazio sotto gli elementi)
                    if (m.layoutId == "foot") { pos += Triple(pl, (w - pl.width) / 2, pg * hPx + hPx - pl.height - footPx); continue }
                    if (y > 0 && y + pl.height > hPx - top(pg) - botPx) { pg++; y = 0 }
                    pos += Triple(pl, (w - pl.width) / 2, pg * hPx + top(pg) + y)
                    if (ci < 128) childPage[ci] = pg
                    y += pl.height + gapPx
                }
                val n = pg + 1
                if (pages.intValue != n) pages.intValue = n
                layout(w, n * hPx) { pos.forEach { (pl, x, yy) -> pl.place(x, yy) } }
            }
        }
        // freccina in alto: c'e' una pagina sopra (sotto l'ora, nello spazio lasciato libero)
        if (page > 0) Box(Modifier.align(Alignment.TopCenter).padding(top = 29.dp).size(width = 22.dp, height = 10.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(size.width * .15f, size.height * .8f); lineTo(size.width * .5f, size.height * .2f); lineTo(size.width * .85f, size.height * .8f) }
                drawPath(p, GREY, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        // freccina in basso: c'e' una pagina sotto
        if (page < pages.intValue - 1) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).size(width = 22.dp, height = 12.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(size.width * .15f, size.height * .25f); lineTo(size.width * .5f, size.height * .8f); lineTo(size.width * .85f, size.height * .25f) }
                drawPath(p, GREY, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
    }
}

/** Titolo compatto di pagina: sta subito sotto l'ora (ListHeader lasciava troppo spazio sopra). */
@Composable
fun Head(t: String) { Text(t, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 2.dp)) }

/** Dentro CenterScroll: in fondo alla pagina in corso, fuori dal conteggio dello spazio. */
@Composable
fun PageFoot(content: @Composable () -> Unit) { Box(Modifier.layoutId("foot")) { content() } }

/** Dentro CenterScroll: quello che segue va in cima alla pagina dopo. */
@Composable
fun PageBreak() { Box(Modifier.layoutId("brk")) }

/** Icona tonda con il nome sotto. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Cell(label: String, onClick: () -> Unit, onLong: (() -> Unit)? = null, bg: Color = BG2, border: Color? = null, labelColor: Color = GREY,
         size: androidx.compose.ui.unit.Dp = LocalCell.current, content: @Composable () -> Unit) {
    Column(Modifier.width(size + 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size).clip(CircleShape).background(bg).let { m -> if (border != null) m.border(2.dp, border, CircleShape) else m }
            .combinedClickable(onLongClick = onLong, onClick = onClick), contentAlignment = Alignment.Center) { content() }
        Text(label, color = labelColor, fontSize = if (size < 50.dp) 9.sp else 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Ingranaggio: aggiornamento dell'app e scelta del riquadro Casa. */
@Composable
fun SettingsScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val act = ctx as? android.app.Activity
    Scaffold(timeText = { TimeText() }) {
        CenterScroll {
            run { Head("Impostazioni") }
            // relay in uso: in casa (verde), da fuori (giallo), non raggiungibile (rosso); tocco = riprova
            run {
                var st by remember { mutableStateOf(Api.inUse()) }
                var fail by remember { mutableStateOf(false) }
                var busy by remember { mutableStateOf(false) }
                fun probe() {
                    if (busy) return
                    busy = true
                    scope.launch {
                        st = withContext(Dispatchers.IO) { Api.reprobe(ctx) }
                        fail = withContext(Dispatchers.IO) { Api.list(ctx) == null }
                        busy = false
                    }
                }
                LaunchedEffect(Unit) { probe() }
                val home = st != null && st == Api.LOCAL
                val col = when { busy || st == null -> GREY; fail -> Color(0xFFFF4D3D); home -> GREEN; else -> YELLOW }
                Chip(onClick = { probe() }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = chipCol,
                    icon = { Box(Modifier.size(10.dp).clip(CircleShape).background(col)) },
                    label = { Text(when { busy -> "Relay: prova…"; fail -> "Relay: non raggiungibile"; home -> "Relay: in casa"; else -> "Relay: da fuori" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text((st ?: "").removePrefix("https://").removePrefix("http://").substringBefore(":"), color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            // ultimi dati e ultima notifica push
            run {
                val p = Api.prefs(ctx)
                fun hm(t: Long) = if (t == 0L) "—" else java.text.SimpleDateFormat(
                    if (System.currentTimeMillis() - t < 20 * 3600_000L) "HH:mm" else "d/M HH:mm", java.util.Locale.ITALY).format(java.util.Date(t))
                Chip(onClick = { }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = chipCol,
                    label = { Text("Connessione", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text("dati ${hm(p.getLong("data_t", 0))} · push ${hm(p.getLong("push_t", 0))}", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            run {
                Chip(onClick = { nav.navigate("diag") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = chipCol,
                    label = { Text("Registro comandi", maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("orari di tocchi, risposte e disegni", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            run {
                Chip(onClick = { nav.navigate("homecfg") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = chipCol,
                    label = { Text("Organizza home", maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("pagine, ordine e gruppi", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            run {
                var vib by remember { mutableStateOf(Haptic.on(ctx)) }
                ToggleChip(checked = vib, onCheckedChange = { vib = it; Api.prefs(ctx).edit().putBoolean("vib", it).apply(); if (it) Haptic.result(ctx, null) },
                    modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, label = { Text("Vibrazione", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text("a comando riuscito / fallito", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    toggleControl = { Switch(checked = vib) },
                    // tinta unita come le altre voci (niente sfumatura)
                    colors = ToggleChipDefaults.toggleChipColors(checkedStartBackgroundColor = BG2, checkedEndBackgroundColor = BG2,
                        uncheckedStartBackgroundColor = BG2, uncheckedEndBackgroundColor = BG2))
            }
        }
    }
}

/** Scelta degli elementi del riquadro Casa (al massimo 6, nell'ordine in cui si toccano). */
@Composable
fun TilePickScreen(slot: Int = 1) {
    val ctx = LocalContext.current
    val gates by S.gates
    val devs by S.devs
    val all = homeItems(gates, devs)
    var sel by remember { mutableStateOf(CasaTile.chosen(ctx, all, slot).map { it.key }) }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll {
            Text("Riquadro Casa $slot · ${sel.size}/6", color = GREY, fontSize = 13.sp)
            // prima gli scelti, nell'ordine del riquadro (▲▼ per spostarli), poi gli altri
            fun move(key: String, d: Int) {
                val i = sel.indexOf(key); val j = i + d
                if (i < 0 || j !in sel.indices) return
                sel = sel.toMutableList().also { it[i] = sel[j]; it[j] = key }
                CasaTile.save(ctx, sel, slot)
            }
            (sel.mapNotNull { k -> all.firstOrNull { it.key == k } } + all.filter { it.key !in sel }).forEach { h ->
                val n = sel.indexOf(h.key) + 1
                val on = n > 0
                Row(Modifier.fillMaxWidth().rowH().clip(RoundedCornerShape(50)).background(BG2)
                    .clickable {
                        sel = if (on) sel - h.key else if (sel.size < 6) sel + h.key else sel
                        CasaTile.save(ctx, sel, slot)
                    }.padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF0D0D0D)), contentAlignment = Alignment.Center) { PickIcon(h, gates, devs) }
                    Text(h.label, color = if (on) Color.White else GREY, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 10.dp))
                    if (on) {
                        Text("▲", Modifier.clickable(enabled = n > 1) { move(h.key, -1) }.padding(horizontal = 5.dp, vertical = 6.dp),
                            color = if (n > 1) GREY else Color(0xFF3A4247), fontSize = 13.sp)
                        Text("▼", Modifier.clickable(enabled = n < sel.size) { move(h.key, 1) }.padding(horizontal = 5.dp, vertical = 6.dp),
                            color = if (n < sel.size) GREY else Color(0xFF3A4247), fontSize = 13.sp)
                    }
                    Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) CYAN else Color.Transparent)
                        .let { if (on) it else it.border(2.dp, Color(0xFF5A6266), CircleShape) }, contentAlignment = Alignment.Center) {
                        if (on) Text("$n", color = Color(0xFF111111), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun PickIcon(h: HomeItem, gates: List<Gate>, devs: List<Dev>?) {
    val id = h.key.substring(2)
    when (h.key[0]) {
        'g' -> Image(painterResource(gateRes(gates.firstOrNull { it.key == id }?.azione ?: "", gates.firstOrNull { it.key == id }?.stato == "aperto")), null, Modifier.size(18.dp),
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
        else -> Text(f1(devs?.firstOrNull { it.id == id }?.cur) + "°", fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
                    Haptic.result(ctx, e)
                    msg = e ?: "inviato ✓"
                    busy = false
                    // cancellino (senza stato): il disegno resta aperto qualche secondo, poi si richiude
                    if (e == null && g.stato == null) launch { delay(4000); if (msg == "inviato ✓") msg = null }
                    // stato del cancello: si rilegge mentre si muove
                    for (t in listOf(3000L, 5000L, 7000L, 15000L)) { delay(t); S.load(ctx) }
                }
            }, modifier = Modifier.size(96.dp), colors = ButtonDefaults.buttonColors(backgroundColor = if (open || (g.stato == null && msg == "inviato ✓")) YELLOW else CYAN)) {
                // disegno animato: si apre con lo stato (il cancellino per qualche secondo dopo il comando)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    GateIcon(g.azione, open || (g.stato == null && msg == "inviato ✓"), Color(0xFF111111), 34.dp)
                    Text(g.label, color = Color(0xFF111111), fontWeight = FontWeight.Medium, fontSize = 13.sp, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(msg ?: if (!g.online) "non in linea" else g.stato ?: "", color = if (msg == null && open) YELLOW else GREY, fontSize = 12.sp)
        }
    }
}

// ── invio dei comandi con lo stato ("invio…" → "✓") ────────

/** Comandi di una schermata: quanti in corso, ultimo tocco, messaggio. */
class Cmds(private val scope: kotlinx.coroutines.CoroutineScope, private val ctx: android.content.Context? = null) {
    var sending by mutableStateOf(0)
    var touched by mutableStateOf(0L)
    var msg by mutableStateOf<String?>(null)
    private val jobs = HashMap<String, Job>()

    fun touch() { touched = System.currentTimeMillis() }
    /** niente letture mentre parte un comando e per qualche secondo dopo */
    fun quiet(ms: Long) = sending > 0 || System.currentTimeMillis() - touched < ms

    /**
     * Comando dopo [wait] ms dall'ultimo tocco con la stessa chiave (uno solo
     * per raffica). Con [verify]: si rilegge dal dispositivo se il valore e'
     * quello mandato; se no si rimanda una volta, poi "non preso".
     */
    fun send(key: String, wait: Long, verify: (suspend () -> Boolean?)? = null, block: () -> String?) {
        touch()
        jobs[key]?.cancel()
        jobs[key] = scope.launch {
            delay(wait)
            sending++
            msg = "invio…"
            try {
                var e = withContext(Dispatchers.IO) { block() }
                if (e == null && verify != null) {
                    delay(800)
                    if (verify() == false) {
                        e = withContext(Dispatchers.IO) { block() }
                        if (e == null && verify() == false) e = "non preso dal dispositivo"
                    }
                }
                touch()
                ctx?.let { Haptic.result(it, e) }
                msg = e ?: "✓"
                if (e == null) { delay(2500); if (msg == "✓") msg = null }
            } finally { sending-- }
        }
    }
}

@Composable
fun StatusLine(c: Cmds) {
    val m = c.msg
    Text(m ?: "", color = when { m == "✓" -> GREEN; m == "invio…" -> GREY; else -> ORANGE }, fontSize = 12.sp, maxLines = 1)
}

// ── termostato ─────────────────────────────────────────────

/** Temperature dell'arco del termostato: stessa scala del display (5-40 gradi). */
fun arcPct(t: Double?) = if (t == null) 0f else ((t - 5.0) / 35.0).toFloat().coerceIn(0f, 1f)

/**
 * Arco del termostato come sul display: aperto in basso (240 gradi), pista
 * grigia; arancio scuro fino al minore fra misura e obiettivo; arancio chiaro
 * fra misura e obiettivo (se l'obiettivo e' piu' alto); pallino grigio sulla
 * misura; pallino bianco bordato d'arancio sull'obiettivo.
 */
@Composable
fun ThermoArc(cur: Double?, tgt: Double?) = ValueArc(cur, tgt, 5.0, 40.0, Color(0xFFFF6600), Color(0xFFA84300))

/** Arco come quello del termostato, con scala e colori a scelta (clima: 16-30, colore del modo). */
@Composable
fun ValueArc(cur: Double?, tgt: Double?, lo: Double, hi: Double, bright: Color, dark: Color) {
    fun arcPct(t: Double?) = if (t == null) 0f else ((t - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize().padding(5.dp)) {
        val w = 5.dp.toPx()
        val r = size.minDimension / 2 - w
        val c = Offset(size.width / 2, size.height / 2)
        val tl = Offset(c.x - r, c.y - r); val sz = Size(r * 2, r * 2)
        val st = Stroke(width = w, cap = StrokeCap.Round)
        val a0 = 150f; val sweep = 240f
        drawArc(Color(0xFF2F2F2F), a0, sweep, false, tl, sz, style = st)
        val pc = arcPct(cur ?: tgt); val pt = arcPct(tgt)
        if (tgt != null) {
            if (pt > pc) drawArc(bright, a0 + pc * sweep, (pt - pc) * sweep, false, tl, sz, style = st)
            val m = minOf(pc, pt)
            if (m > 0f) drawArc(dark, a0, m * sweep, false, tl, sz, style = st)
            // clima in freddo: obiettivo sotto la misura, il tratto chiaro sta fra obiettivo e misura
            if (pc > pt && bright != dark && lo > 10.0) drawArc(bright, a0 + pt * sweep, (pc - pt) * sweep, false, tl, sz, style = st)
        }
        fun at(p: Float): Offset { val a = Math.toRadians((a0 + p * sweep).toDouble()); return Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat()) }
        if (cur != null) drawCircle(Color(0xFFB3AFA8), w * 0.6f, at(arcPct(cur)))
        if (tgt != null) {
            drawCircle(Color.White, w * 1.25f, at(pt))
            drawCircle(bright, w * 1.25f, at(pt), style = Stroke(width = w * 0.5f))
        }
    }
}

/** Ora (ore:minuti), aggiornata ogni 10 secondi. */
@Composable
fun Clock(m: Modifier, size: androidx.compose.ui.unit.TextUnit) {
    var now by remember { mutableStateOf(java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date())) }
    LaunchedEffect(Unit) { while (true) { now = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date()); delay(10000) } }
    Text(now, fontSize = size, fontWeight = FontWeight.Medium, modifier = m)
}

/** Arco a ferro di cavallo aperto in alto (lascia libera l'ora), pieno da sinistra. */
@Composable
fun Horseshoe(p: Float, col: Color) {
    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
        val w = 5.dp.toPx()
        val tl = Offset(w / 2, w / 2)
        val sz = Size(size.width - w, size.height - w)
        val st = Stroke(width = w, cap = StrokeCap.Round)
        drawArc(BG2, 305f, 290f, false, tl, sz, style = st)
        if (p > 0f) drawArc(col, 235f, -290f * p.coerceIn(0f, 1f), false, tl, sz, style = st)
    }
}

@Composable
fun ThermoScreen(id: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val d = devs?.firstOrNull { it.id == id } ?: return
    val cmd = remember { Cmds(scope, ctx) }
    var tgt by remember { mutableStateOf<Double?>(null) }       // scelto qui, non ancora confermato
    var tgtT by remember { mutableStateOf(0L) }
    var devTgt by remember { mutableStateOf<Double?>(null) }    // letto dal termostato
    var cur by remember { mutableStateOf<Double?>(null) }
    var th by remember { mutableStateOf(Thermo(d.tm, d.ch, d.tmr)) }
    var listT by remember { mutableStateOf(0L) }
    var dn by remember { mutableStateOf<Pair<Double?, Double?>>(null to null) }   // temperature di giorno e notte
    var dnT by remember { mutableStateOf(0L) }
    // come il clima: obiettivo e temperatura direttamente dal termostato (una
    // lettura); caldaia, Giorno/Notte e programma dalla lista ogni 15 s
    Poll(4000) {
        if (cmd.quiet(6000)) return@Poll
        val c = withContext(Dispatchers.IO) { try { Api.thermoClimate(ctx, id) } catch (e: Exception) { null } }
        if (c != null && !cmd.quiet(6000)) {
            devTgt = c.first ?: devTgt; cur = c.second ?: cur
            // il valore scelto resta finche' il termostato non lo conferma (al massimo 25 s):
            // prima tornava per un momento il valore vecchio se il termostato era lento
            val t0 = tgt
            if (t0 == null || (c.first != null && kotlin.math.abs(c.first!! - t0) < 0.05) || System.currentTimeMillis() - tgtT > 25000) tgt = null
        }
        // temperature di giorno e notte: all'apertura e ogni minuto
        if (System.currentTimeMillis() - dnT > 60000 && !cmd.quiet(6000)) {
            dnT = System.currentTimeMillis()
            dn = withContext(Dispatchers.IO) { try { Api.thermoDayNight(ctx, id) } catch (e: Exception) { null } } ?: dn
        }
        if (System.currentTimeMillis() - listT > 15000 && !cmd.quiet(6000)) {
            listT = System.currentTimeMillis()
            S.load(ctx, withGates = false)
            val n = S.devs.value?.firstOrNull { it.id == id } ?: return@Poll
            // relay prima della 2.6.0: Giorno/Notte e programma letti dal termostato
            val t = if (n.tm == null) withContext(Dispatchers.IO) { try { Api.thermo(ctx, id) } catch (e: Exception) { null } } else null
            if (!cmd.quiet(6000)) th = Thermo(n.tm ?: t?.day ?: th.day, n.ch ?: t?.ch ?: th.ch, n.tmr ?: t?.timer ?: th.timer)
        }
    }
    val shown = tgt ?: devTgt ?: d.tgt
    // cambio dal telefono o dal termostato (avviso -> lista nuova): si rileggono subito obiettivo e temperature di giorno/notte
    LaunchedEffect(d.tgt, d.tm) {
        if (cmd.quiet(6000)) return@LaunchedEffect
        withContext(Dispatchers.IO) { try { Api.thermoClimate(ctx, id) } catch (e: Exception) { null } }?.let { c -> if (!cmd.quiet(6000)) { devTgt = c.first ?: devTgt; cur = c.second ?: cur } }
        dn = withContext(Dispatchers.IO) { try { Api.thermoDayNight(ctx, id) } catch (e: Exception) { null } } ?: dn
        dnT = System.currentTimeMillis()
        d.tm?.let { v -> th = th.copy(day = v) }
    }
    fun setT(v0: Double) {
        val v = ((v0 * 100).roundToInt() / 100.0).coerceIn(5.0, 30.0)
        tgt = v
        tgtT = System.currentTimeMillis()
        cmd.send("t", 400, verify = {
            // il termostato puo' metterci qualche secondo: si guarda fino a ~8 s prima di rimandare
            var ok: Boolean? = null
            for (w in listOf(0L, 1500L, 2500L, 3000L)) {
                delay(w)
                val c = withContext(Dispatchers.IO) { try { Api.thermoClimate(ctx, id) } catch (e: Exception) { null } }
                ok = c?.first?.let { kotlin.math.abs(it - v) < 0.05 }
                if (ok == true) { devTgt = c?.first; break }
            }
            ok
        }) { Api.thermoTarget(ctx, id, v) }
    }
    fun change(n: Int, st: Double) = setT((shown ?: 20.0) + n * st)
    fun sw(name: String, on: Boolean, apply: (Thermo) -> Thermo) {
        th = apply(th)
        cmd.send(name, 0) { Api.thermoSwitch(ctx, id, name, on) }
    }
    val pager = rememberPagerState(pageCount = { 2 })
    val fr0 = remember { FocusRequester() }
    val fr1 = remember { FocusRequester() }
    LaunchedEffect(pager.currentPage) { try { (if (pager.currentPage == 0) fr0 else fr1).requestFocus() } catch (e: Exception) { } }
    // popup del set (tocco sul valore): rotella a passi di 0,1° come + e −
    var edit by remember { mutableStateOf<EditVal?>(null) }
    val hapT = LocalHapticFeedback.current
    val (stato, col) = thermoState(d)
    // niente ora in alto: l'arco e' aperto in basso come sul termostato, l'ora va li'
    Scaffold {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            // rotella solo col popup aperto: senza, una girata per sbaglio non cambia niente
            if (page == 0) Box(Modifier.fillMaxSize().crown(fr0) { }, contentAlignment = Alignment.Center) {
                ThermoArc(cur ?: d.cur, shown)
                // posizioni in proporzione al quadrante (anteprima: 248 dp, 45 mm):
                // − e + dentro il bordo dell'arco anche nella parte bassa, stretta
                val k = LocalConfiguration.current.screenWidthDp / 248f
                val m = cmd.msg
                // nome, o per 2 s l'esito del comando (in basso non c'e' spazio)
                Text(if (m == null) d.name else if (m == "✓") "✓ inviato" else m, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = when { m == null -> GREY; m == "✓" -> GREEN; m == "invio…" -> GREY; else -> ORANGE },
                    fontSize = (13 * k).sp, modifier = Modifier.at(0.5f, 0.21f).widthIn(max = (150 * k).dp))
                Row(Modifier.at(0.5f, 0.40f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((6 * k).dp)) {
                    Text(d2(cur ?: d.cur) + "°", fontSize = (43 * k).sp, fontWeight = FontWeight.Medium)
                    d.hum?.let { Text(d2(it) + "%", color = CYAN, fontSize = (16 * k).sp, modifier = Modifier.padding(bottom = (8 * k).dp)) }
                }
                // pompa, fiamma e acqua calda (accese se attive): in basso, distanziate
                Row(Modifier.at(0.5f, 0.84f), horizontalArrangement = Arrangement.spacedBy((4.5f * k).dp)) {
                    BoilerIcon(PUMP, d.pump == true, (24 * k).dp)
                    BoilerIcon(FLAME, d.flame == true, (24 * k).dp)
                    BoilerIcon(TAP, d.dhw, (24 * k).dp)
                }
                // ora in basso, nell'apertura dell'arco
                Clock(Modifier.at(0.5f, 0.935f), (12 * k).sp)
                Box(Modifier.at(0.228f, 0.62f)) { RepeatKey("−", size = (48 * k).toInt()) { change(-1, 0.1) } }
                Text(f1(shown) + "°", color = col, fontSize = (24 * k).sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.at(0.5f, 0.62f).clip(RoundedCornerShape(12.dp)).clickable { if (shown != null) edit = EditVal(shown!!) }.padding(horizontal = 6.dp))
                Box(Modifier.at(0.772f, 0.62f)) { RepeatKey("+", size = (48 * k).toInt()) { change(1, 0.1) } }
                edit?.let { e -> ValuePopup(e, f1(e.v) + "°", CYAN, step = { n ->
                    val v = (((e.v + n * 0.1) * 100).roundToInt() / 100.0)
                    if (v < 5.0 || v > 30.0) hapT.performHapticFeedback(HapticFeedbackType.LongPress)
                    e.v = v.coerceIn(5.0, 30.0); e.t = System.currentTimeMillis()
                }, onAccept = { edit = null; if (e.v != shown) setT(e.v) }, onDiscard = { edit = null }) }
            } else {
                // tutto in una schermata, dentro il bordo del quadrante (anteprima 45 mm)
                val k = LocalConfiguration.current.screenWidthDp / 248f
                val m = cmd.msg
                Box(Modifier.fillMaxSize().crown(fr1) { }) {
                    Text(if (m == null) "Comandi" else if (m == "✓") "✓ inviato" else m, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = when { m == null -> GREY; m == "✓" -> GREEN; m == "invio…" -> GREY; else -> ORANGE },
                        fontSize = (13 * k).sp, modifier = Modifier.at(0.5f, 0.185f).widthIn(max = (150 * k).dp))
                    // Giorno / Notte / Manuale: un pulsante solo, deciso solo dall'obiettivo
                    // (uguale a quello di giorno o di notte, altrimenti Manuale). Sotto: cosa fa il tocco.
                    val (dT, nT) = dn
                    fun near(a: Double?, b: Double?) = a != null && b != null && kotlin.math.abs(a - b) < 0.05
                    val band = when {
                        near(shown, dT) && near(shown, nT) -> if (th.day == false) "night" else "day"
                        near(shown, dT) -> "day"
                        near(shown, nT) -> "night"
                        dT == null && nT == null -> if (th.day == false) "night" else "day"
                        else -> "man"
                    }
                    val fasciaDay = th.day != false                 // fascia in cui si torna da Manuale
                    val (lab, lc) = when (band) {
                        "day" -> "☀ Giorno " + f1(dT ?: shown) + "°" to YELLOW
                        "night" -> "☾ Notte " + f1(nT ?: shown) + "°" to BLUE
                        else -> "✋ Manuale " + f1(shown) + "°" to ORANGE
                    }
                    val hint = when (band) {
                        "day" -> "tocca: ☾ Notte" + (nT?.let { " " + f1(it) + "°" } ?: "")
                        "night" -> "tocca: ☀ Giorno" + (dT?.let { " " + f1(it) + "°" } ?: "")
                        else -> "tocca: torna a " + (if (fasciaDay) "☀ Giorno" + (dT?.let { " " + f1(it) + "°" } ?: "") else "☾ Notte" + (nT?.let { " " + f1(it) + "°" } ?: ""))
                    }
                    Box(Modifier.at(0.5f, 0.345f).width((180 * k).dp).height((50 * k).dp).clip(RoundedCornerShape(50)).background(BG2)
                        .let { if (band == "man") it.border((1.5f * k).dp, ORANGE, RoundedCornerShape(50)) else it }
                        .clickable {
                            when (band) {
                                "man" -> {
                                    // torna alla temperatura della fascia in cui si e'
                                    val v = if (fasciaDay) dT else nT
                                    if (v != null) {
                                        tgt = v; tgtT = System.currentTimeMillis()
                                        cmd.send("t", 0) { Api.thermoTarget(ctx, id, v) }
                                    } else sw("Target mode", fasciaDay) { it.copy(day = fasciaDay) }
                                }
                                else -> {
                                    val toDay = band == "night"
                                    (if (toDay) dT else nT)?.let { tgt = it; tgtT = System.currentTimeMillis() }
                                    sw("Target mode", toDay) { it.copy(day = toDay) }
                                }
                            }
                        }, contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(lab, color = lc, fontSize = (15 * k).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(hint, color = GREY, fontSize = (10 * k).sp, maxLines = 1)
                        }
                    }
                    SwitchRow("Riscaldamento", th.ch ?: false, k, Modifier.at(0.5f, 0.556f)) { v -> sw("Boiler Central Heating enabled", v) { it.copy(ch = v) } }
                    SwitchRow("Scheduler", th.timer ?: false, k, Modifier.at(0.5f, 0.774f)) { v -> sw("Timer enable", v) { it.copy(timer = v) } }
                }
            }
        }
    }
}

// icone della caldaia, disegnate come sul display del termostato (boiler.js)
private fun vec(w: Float, h: Float, tx: Float, ty: Float, build: ImageVector.Builder.() -> Unit) =
    ImageVector.Builder(defaultWidth = 22.dp, defaultHeight = 22.dp, viewportWidth = w, viewportHeight = h)
        .addGroup(translationX = tx, translationY = ty).apply(build).clearGroup().build()

private fun ImageVector.Builder.fillP(d: String, c: Color) = addPath(addPathNodes(d), fill = SolidColor(c))
private fun ImageVector.Builder.strokeP(d: String, c: Color) = addPath(addPathNodes(d), stroke = SolidColor(c),
    strokeLineWidth = 1f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)

val FLAME: ImageVector = vec(16f, 17f, -42f, -61.8f) {
    fillP("M50 78C44.5 78 42.5 74.5 43 71.5C43.4 69 44.8 67.6 45.4 65.8C46.4 67.4 46.6 68.6 46.6 69.6C47.4 67.2 48.6 64.6 50.4 63C51 65.6 53 67.2 54.2 69.2C54.6 68.2 55 67.4 55.6 66.6C57 68.8 57.4 70.4 57.2 72C57 75.6 54.6 78 50 78Z", Color(0xFFFF6A00))
    fillP("M50 77.6C47.6 77.6 46.6 76 46.8 74.4C47 72.8 48.8 71.4 50 69.8C50.8 71.8 53.4 72.6 53.3 74.6C53.2 76.4 52.2 77.6 50 77.6Z", Color(0xFFFFC533))
}
val PUMP: ImageVector = vec(11f, 11f, -26f, -65.5f) {
    fillP("M29.9 71a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0 -3.2 0z", CYAN)
    strokeP("M27.18 69.43A4.6 4.6 0 0 1 35.48 68.7", CYAN)
    strokeP("M34.1 67.9L35.48 68.7L35.48 67.1", CYAN)
    strokeP("M35.82 72.57A4.6 4.6 0 0 1 27.52 73.3", CYAN)
    strokeP("M28.9 74.1L27.52 73.3L27.52 74.9", CYAN)
}
val TAP: ImageVector = vec(11f, 11f, -61.5f, -64.7f) {
    val w = Color(0xFFF2F0EB)
    strokeP("M62.5 67.5h3.6v2.8h-3.6z", w)
    strokeP("M66.1 68.9h2.4a1.8 1.8 0 0 1 1.8 1.8v.9", w)
    strokeP("M69 71.6h2.6", w)
    strokeP("M64.3 67.5v-2.2h1.8", w)
    strokeP("M70.3 73.2c0 .7-.5.9-.5 1.4a.5.5 0 0 0 1 0c0-.5-.5-.7-.5-1.4z", CYAN)
}

@Composable
fun BoilerIcon(v: ImageVector, on: Boolean, size: androidx.compose.ui.unit.Dp = 22.dp) {
    Image(imageVector = v, contentDescription = null, modifier = Modifier.size(size), alpha = if (on) 1f else 0.28f)
}

/** Elemento centrato nel punto (fx, fy) del quadrante, in frazioni della larghezza/altezza. */
fun Modifier.at(fx: Float, fy: Float): Modifier = this.layout { mm, c ->
    val p = mm.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth * fx - p.width / 2f).toInt(), (c.maxHeight * fy - p.height / 2f).toInt()) }
}

/**
 * − e + che, tenuti premuti, continuano a cambiare il valore: un passo al
 * tocco, poi dopo mezzo secondo un passo ogni 160 ms (piu' veloce dopo un po'),
 * con una vibrazione leggera a ogni passo.
 */
@Composable
fun RepeatKey(t: String, size: Int = 36, onStep: () -> Unit) {
    val hap = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val step by androidx.compose.runtime.rememberUpdatedState(onStep)
    var down by remember { mutableStateOf(false) }
    Box(Modifier.size(size.dp).clip(CircleShape).background(if (down) Color(0xFF2E3840) else BG2)
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                down = true
                step()
                val job = scope.launch {
                    delay(500)
                    var n = 0
                    while (true) {
                        step(); hap.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        delay(if (n++ < 10) 160L else 80L)
                    }
                }
                tryAwaitRelease()
                job.cancel()
                down = false
            })
        }, contentAlignment = Alignment.Center) {
        Text(t, fontSize = (size / 2).sp, color = Color.White)
    }
}

@Composable
fun RoundKey(t: String, bg: Color = BG2, fg: Color = Color.White, size: Int = 36, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.size(size.dp), colors = ButtonDefaults.buttonColors(backgroundColor = bg)) {
        Text(t, fontSize = (size / 2).sp, color = fg)
    }
}

/** Riga con interruttore (scura, arancio quando acceso, come l'arco). */
@Composable
fun SwitchRow(t: String, on: Boolean, k: Float, m: Modifier, set: (Boolean) -> Unit) {
    Row(m.width((186 * k).dp).height((44 * k).dp).clip(RoundedCornerShape(50)).background(BG2).clickable { set(!on) }
        .padding(start = (20 * k).dp, end = (16 * k).dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, color = Color.White, fontSize = (15 * k).sp, maxLines = 1, modifier = Modifier.weight(1f))
        Box(Modifier.width((34 * k).dp).height((18 * k).dp).clip(RoundedCornerShape(50)).background(if (on) ORANGE.copy(alpha = 0.45f) else Color(0xFF3A4247)),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.padding(horizontal = (1 * k).dp).size((16 * k).dp).clip(CircleShape).background(if (on) ORANGE else Color(0xFF8A9599)))
        }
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
    ToggleChip(checked = on, onCheckedChange = set, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD,
        label = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        toggleControl = { Switch(checked = on) })
}

// ── climatizzatore ─────────────────────────────────────────

// icone dei modi (contorno, colorate dal pulsante)
private fun modeVec(build: ImageVector.Builder.() -> Unit) =
    ImageVector.Builder(defaultWidth = 20.dp, defaultHeight = 20.dp, viewportWidth = 20f, viewportHeight = 20f).apply(build).build()
private fun ImageVector.Builder.ln(d: String) = addPath(addPathNodes(d), stroke = SolidColor(Color.White),
    strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
val IC_COOL = modeVec { ln("M10 1v18M2.2 5.5l15.6 9M2.2 14.5l15.6-9M7.5 2.5L10 5l2.5-2.5M7.5 17.5L10 15l2.5 2.5") }
val IC_HEAT = modeVec { ln("M10 5.5a4.5 4.5 0 1 0 0.01 0z"); ln("M10 0v2.5M10 17.5V20M0 10h2.5M17.5 10H20M3 3l1.8 1.8M15.2 15.2L17 17M3 17l1.8-1.8M15.2 4.8L17 3") }
val IC_DRY = modeVec { ln("M10 1.5c3.5 4.5 6 7.5 6 10.5a6 6 0 0 1-12 0c0-3 2.5-6 6-10.5z") }
val IC_FAN = modeVec { ln("M10 8a2 2 0 1 0 0.01 0z"); ln("M10 8C9 3 12 0 15 2M12 11c5 0 7 3 5 6M8 11c-3 4-7 4-8 1") }
val IC_AUTO = modeVec { ln("M5 16L10 4l5 12M7 12h6") }
fun modeIcon(m: String) = when (m) { "cool" -> IC_COOL; "heat" -> IC_HEAT; "dry" -> IC_DRY; "fan" -> IC_FAN; else -> IC_AUTO }

/** Colore del modo del clima (arco, obiettivo, ⏻). */
fun acColor(m: String): Color = when (m) {
    "cool" -> CYAN; "heat" -> ORANGE; "dry" -> BLUE; "auto" -> GREEN; "fan" -> Color(0xFFD7DDE0); else -> Color(0xFF5A6266)
}

/** Durate del timer di spegnimento (minuti) e come si scrivono. */
val TIMER_OPTS = listOf(30, 60, 120, 180, 240, 360, 480)
fun durLabel(m: Int) = when { m < 60 -> "$m min"; m % 60 == 0 -> if (m == 60) "1 ora" else "${m / 60} ore"; else -> "${m / 60} h ${m % 60}" }
fun leftLabel(m: Int) = if (m >= 60) "${m / 60}:" + "%02d".format(m % 60) else "$m min"

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AcScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val devs by S.devs
    val d = devs?.firstOrNull { it.id == id } ?: return
    val cmd = remember { Cmds(scope, ctx) }
    var ac by remember { mutableStateOf<Ac?>(null) }
    var room by remember { mutableStateOf<Pair<Double?, Double?>?>(null) }
    var roomT by remember { mutableStateOf(0L) }
    val p = Api.prefs(ctx)
    Poll(5000) {
        if (cmd.quiet(4000)) return@Poll
        val a = withContext(Dispatchers.IO) { try { Api.ac(ctx, id) } catch (e: Exception) { null } }
        if (a != null && !cmd.quiet(4000)) {
            ac = a
            if (a.mode != "off") p.edit().putString("acl_$id", a.mode).apply()   // per riaccendere
        }
        // temperatura e umidita' dal sensore scelto nell'app (ogni 30 s)
        if (System.currentTimeMillis() - roomT > 30000) {
            roomT = System.currentTimeMillis()
            room = withContext(Dispatchers.IO) { try { Api.acRoom(ctx, id, S.devs.value) } catch (e: Exception) { null } }
        }
    }
    val a = ac
    fun setTemp(v0: Double) {
        val c = a ?: return
        val v = v0.coerceIn(16.0, 30.0)
        ac = c.copy(target = v)
        cmd.send("t", 500) { Api.acSet(ctx, id, "target_temperature=" + "%.1f".format(java.util.Locale.ROOT, v)) }
    }
    fun temp(n: Int) { a?.let { setTemp((it.target ?: 24.0) + n) } }
    // alette e ventola: ogni tocco passa al valore dopo; parte solo l'ultima scelta
    fun vane(vert: Boolean) {
        val c = a ?: return
        val l = if (vert) VANE_V else VANE_H
        val nx = l[(l.indexOfFirst { it.first == if (vert) c.vs else c.hs } + 1).mod(l.size)].first
        ac = if (vert) c.copy(vs = nx) else c.copy(hs = nx)
        cmd.send(if (vert) "v" else "h", 700) { Api.acVane(ctx, id, vert, nx) }
    }
    fun fan() {
        val c = a ?: return
        // Auto con il clima spento o in Ventilatore lo split la rifiuta: si salta
        val l = AC_FANS.filter { !(it.first == "auto" && (c.mode == "off" || c.mode == "fan")) }
        val nx = l[(l.indexOfFirst { it.first == c.fan } + 1).mod(l.size)].first
        ac = c.copy(fan = nx)
        cmd.send("f", 700) { Api.acSet(ctx, id, "fan_mode=" + nx.uppercase()) }
    }
    // timer: un tocco parte con la durata impostata, un altro lo ferma
    fun timer() {
        val c = a ?: return
        if (!c.timer && c.mode == "off") { cmd.msg = "accendi prima il clima"; return }
        val on = !c.timer
        ac = c.copy(timer = on, left = if (on) c.dur else 0)
        cmd.send("tm", 0) { Api.acTimer(ctx, id, on) }
    }
    val pager = rememberPagerState(pageCount = { 2 })
    val fr0 = remember { FocusRequester() }
    val fr1 = remember { FocusRequester() }
    LaunchedEffect(pager.currentPage) { try { (if (pager.currentPage == 0) fr0 else fr1).requestFocus() } catch (e: Exception) { } }
    // popup della temperatura (tocco sul valore): rotella a passi di 1° come + e −
    var edit by remember { mutableStateOf<EditVal?>(null) }
    val hapA = LocalHapticFeedback.current
    val off = a == null || a.mode == "off"
    // ultimo modo usato: se non si conosce non si accende mai "a caso", si sceglie dall'elenco dei modi
    val lastKnown = Api.acLast(ctx, id, a)
    val last = lastKnown ?: "cool"   // solo per l'icona: senza ultimo modo noto il tocco apre l'elenco
    val col = if (off) Color(0xFF5A6266) else acColor(a!!.mode)
    val k = LocalConfiguration.current.screenWidthDp / 248f
    // niente ora in alto: arco aperto in basso, l'ora va li'
    Scaffold {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            if (a == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(if (!d.online) "non in linea" else "…", color = GREY) }; return@VerticalPager }
            val m = cmd.msg
            val title = when {
                m == "✓" -> "✓ inviato"
                m != null -> m
                a.timer && a.left > 0 -> d.name + " · spegne tra " + leftLabel(a.left)
                else -> d.name
            }
            val tcol = when { m == null -> GREY; m == "✓" -> GREEN; m == "invio…" -> GREY; else -> ORANGE }
            // rotella solo col popup aperto: senza, una girata per sbaglio non cambia niente
            if (page == 0) Box(Modifier.fillMaxSize().crown(fr0) { }) {
                // arco come il termostato (16-30), colore del modo; misura = sensore scelto nell'app
                ValueArc(room?.first ?: a.current, a.target, 16.0, 30.0,
                    if (off) Color(0xFF5A6266) else col, if (off) Color(0xFF3A4247) else androidx.compose.ui.graphics.lerp(col, Color.Black, 0.45f))
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tcol, fontSize = (13 * k).sp,
                    modifier = Modifier.at(0.5f, 0.185f).widthIn(max = (160 * k).dp))
                // temperatura e umidita': sensore scelto nell'app, altrimenti lo split
                val rt = room?.first
                Row(Modifier.at(0.5f, 0.40f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy((6 * k).dp)) {
                    Text((if (rt != null) d2(rt) else d1(a.current)) + "°", fontSize = (43 * k).sp, fontWeight = FontWeight.Medium)
                    (room?.second ?: d.hum)?.let { Text(d2(it) + "%", color = CYAN, fontSize = (16 * k).sp, modifier = Modifier.padding(bottom = (8 * k).dp)) }
                }
                Box(Modifier.at(0.228f, 0.62f)) { RepeatKey("−", size = (48 * k).toInt()) { temp(-1) } }
                Text(d1(a.target) + "°", color = if (off) GREY else col, fontSize = (24 * k).sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.at(0.5f, 0.62f).clip(RoundedCornerShape(12.dp)).clickable { edit = EditVal(a.target ?: 24.0) }.padding(horizontal = 6.dp))
                Box(Modifier.at(0.772f, 0.62f)) { RepeatKey("+", size = (48 * k).toInt()) { temp(1) } }
                // modo e accensione: rettangoli arrotondati, nel colore del modo (scuri da spento)
                Row(Modifier.at(0.5f, 0.815f), horizontalArrangement = Arrangement.spacedBy((12 * k).dp)) {
                    // modo: tondo come ⏻, icona e bordo nel colore del modo.
                    // Tocco: accende nel modo scelto; pressione lunga: elenco dei modi
                    val mc = if (off) GREY else col
                    Box(Modifier.width((48 * k).dp).height((34 * k).dp).clip(RoundedCornerShape((11 * k).dp)).background(BG2).border((2 * k).dp, mc, RoundedCornerShape((11 * k).dp))
                        .combinedClickable(onLongClick = { nav.navigate("acmode/$id") }) {
                            if (off && lastKnown == null) nav.navigate("acmode/$id")
                            else if (off) {
                                ac = a.copy(mode = last)
                                cmd.send("p", 0) { Api.acSet(ctx, id, "mode=" + AC_SET.getValue(last)) }
                            }
                        }, contentAlignment = Alignment.Center) {
                        Image(imageVector = modeIcon(if (off) last else a.mode), contentDescription = acModeLabel(if (off) last else a.mode),
                            modifier = Modifier.size((20 * k).dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(mc))
                    }
                    Box(Modifier.width((48 * k).dp).height((34 * k).dp).clip(RoundedCornerShape((11 * k).dp)).background(if (off) BG2 else col).clickable {
                        if (off && lastKnown == null) { nav.navigate("acmode/$id"); return@clickable }
                        val nm = if (off) last else "off"
                        ac = a.copy(mode = nm, timer = if (nm == "off") false else a.timer)
                        cmd.send("p", 0) { Api.acSet(ctx, id, "mode=" + AC_SET.getValue(nm)) }
                    }, contentAlignment = Alignment.Center) { PowerIcon(if (off) Color.White else Color(0xFF111111)) }
                }
                // ora in basso, nell'apertura dell'arco
                Clock(Modifier.at(0.5f, 0.935f), (12 * k).sp)
                edit?.let { e -> ValuePopup(e, d1(e.v) + "°", if (off) GREY else col, step = { n ->
                    val v = e.v + n
                    if (v < 16.0 || v > 30.0) hapA.performHapticFeedback(HapticFeedbackType.LongPress)
                    e.v = v.coerceIn(16.0, 30.0); e.t = System.currentTimeMillis()
                }, onAccept = { edit = null; if (e.v != a.target) setTemp(e.v) }, onDiscard = { edit = null }) }
            } else Box(Modifier.fillMaxSize().crown(fr1) { }) {
                Text(if (m == null) "Aria e timer" else title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tcol, fontSize = (13 * k).sp,
                    modifier = Modifier.at(0.5f, 0.15f).widthIn(max = (150 * k).dp))
                // righe piu' strette in alto e in basso: seguono il bordo del quadrante
                val rows = buildList<@Composable (Modifier, Float) -> Unit> {
                    add { md, w -> ValueRow("↕ Alette", VANE_V.firstOrNull { it.first == a.vs }?.second ?: a.vs, CYAN, w, k, md) { vane(true) } }
                    if (a.hasH) add { md, w -> ValueRow("↔ Alette", VANE_H.firstOrNull { it.first == a.hs }?.second ?: a.hs, CYAN, w, k, md) { vane(false) } }
                    add { md, w -> ValueRow("༄ Ventola", AC_FANS.firstOrNull { it.first == a.fan }?.second ?: a.fan, CYAN, w, k, md) { nav.navigate("acfan/$id") } }
                    add { md, w ->
                        ValueRow("⏲ " + durLabel(a.dur), if (a.timer) leftLabel(a.left) else "off", if (a.timer) Color(0xFF111111) else GREY, w, k, md,
                            bg = if (a.timer) ORANGE else BG2, fg = if (a.timer) Color(0xFF111111) else Color.White,
                            onLong = { nav.navigate("actimer/$id") }) { timer() }
                    }
                }
                val ys = if (rows.size == 4) listOf(0.27f, 0.45f, 0.63f, 0.81f) else listOf(0.32f, 0.52f, 0.72f)
                val ws = if (rows.size == 4) listOf(170f, 186f, 186f, 150f) else listOf(180f, 186f, 168f)
                rows.forEachIndexed { i, r -> r(Modifier.at(0.5f, ys[i]), ws[i]) }
            }
        }
    }
}

/** Riga con nome a sinistra e valore a destra; tocco (e pressione lunga). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ValueRow(t: String, v: String, vc: Color, w: Float, k: Float, m: Modifier, bg: Color = BG2, fg: Color = Color.White,
             onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(m.width((w * k).dp).height((40 * k).dp).clip(RoundedCornerShape(50)).background(bg)
        .combinedClickable(onLongClick = onLong, onClick = onClick)
        .padding(horizontal = (18 * k).dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, color = fg, fontSize = (14 * k).sp, maxLines = 1, modifier = Modifier.weight(1f), fontWeight = if (bg != BG2) FontWeight.Medium else FontWeight.Normal)
        Text(v, color = vc, fontSize = (14 * k).sp, maxLines = 1, fontWeight = if (bg != BG2) FontWeight.Medium else FontWeight.Normal)
    }
}

/** Pressione lunga sul timer: durate; scelta = impostata e parte. */
@Composable
fun AcTimerScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var a by remember { mutableStateOf<Ac?>(null) }
    LaunchedEffect(Unit) { a = withContext(Dispatchers.IO) { try { Api.ac(ctx, id) } catch (e: Exception) { null } } }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll {
            run { Head("Timer") }
            (TIMER_OPTS).forEach { mn ->
                val on = a?.dur == mn
                Chip(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            Api.acTimerDur(ctx, id, mn)
                            // parte solo col clima acceso (lo blocca il firmware)
                            if (a?.mode != null && a?.mode != "off") Api.acTimer(ctx, id, true)
                        }
                    }
                    // indietro subito e una volta sola (niente uscita dall'app se si era gia' tornati a mano)
                    if (nav.currentDestination?.route == "actimer/{id}" && nav.previousBackStackEntry != null) nav.popBackStack()
                }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, label = { Text(durLabel(mn) + if (on) "  ✓" else "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = ChipDefaults.chipColors(backgroundColor = if (on) ORANGE else BG2, contentColor = if (on) Color(0xFF111111) else Color.White))
            }
        }
    }
}

@Composable
fun Pill(t: String, c: Color = Color.White, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(BG2).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(t, color = c, fontSize = 13.sp, maxLines = 1)
    }
}

/** Simbolo di accensione disegnato (il carattere ⏻ manca nel font dell'orologio). */
@Composable
fun PowerIcon(c: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.minDimension
        val st = Stroke(width = w * 0.13f, cap = StrokeCap.Round)
        drawArc(c, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(w * 0.12f, w * 0.15f), size = Size(w * 0.76f, w * 0.76f), style = st)   // dentro il riquadro anche lo spessore
        drawLine(c, Offset(w / 2, w * 0.07f), Offset(w / 2, w * 0.5f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
    }
}

@Composable
fun AcModeScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cur by remember { mutableStateOf<String?>(null) }
    // acceso o spento (null = non ancora letto: nessun comando finche' non si sa)
    var off by remember { mutableStateOf<Boolean?>(null) }
    // spento: si segna l'ultimo modo usato (dal condizionatore), cosi' si vede da dove si riparte
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { try { Api.ac(ctx, id)?.let { a -> off = a.mode == "off"; cur = if (a.mode == "off") Api.acLast(ctx, id, a) else a.mode } } catch (e: Exception) { } } }
    PickScreen("Modo", AC_MODES, cur) { k ->
        // solo il modo: spento resta spento (si usera' alla prossima accensione), acceso passa al modo scelto
        if (off == null) return@PickScreen
        cur = k
        Api.prefs(ctx).edit().putString("acl_$id", k).apply()
        if (off == true) Api.prefs(ctx).edit().putString("acc_$id", k).apply()
        else scope.launch { val e = withContext(Dispatchers.IO) { Api.acSet(ctx, id, "mode=" + AC_SET.getValue(k)) }; Haptic.result(ctx, e) }
        // indietro una volta sola (se si e' gia' tornati indietro a mano, niente: non si esce dall'app)
        if (nav.currentDestination?.route == "acmode/{id}" && nav.previousBackStackEntry != null) nav.popBackStack()
    }
}

/** Ventola: come il modo, elenco aperto sulla velocita' attuale. */
@Composable
fun AcFanScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var a by remember { mutableStateOf<Ac?>(null) }
    LaunchedEffect(Unit) { a = withContext(Dispatchers.IO) { try { Api.ac(ctx, id) } catch (e: Exception) { null } } }
    val c = a
    // Auto con il clima spento o in Ventilatore lo split la rifiuta: non si propone
    val l = AC_FANS.filter { c == null || !(it.first == "auto" && (c.mode == "off" || c.mode == "fan")) }
    PickScreen("Ventola", l, c?.fan) { k ->
        if (c == null) return@PickScreen
        a = c.copy(fan = k)
        scope.launch { val e = withContext(Dispatchers.IO) { Api.acSet(ctx, id, "fan_mode=" + k.uppercase()) }; Haptic.result(ctx, e) }
        if (nav.currentDestination?.route == "acfan/{id}" && nav.previousBackStackEntry != null) nav.popBackStack()
    }
}

/**
 * Elenco di scelta: si apre sulla voce attuale (✓), la rotella sposta la
 * selezione (bordo bianco) e la pagina la segue; il tocco sceglie la voce.
 */
@Composable
fun PickScreen(title: String, items: List<Pair<String, String>>, cur: String?, onPick: (String) -> Unit) {
    var sel by remember { mutableStateOf(-1) }
    LaunchedEffect(cur) { if (sel < 0 || cur != null) items.indexOfFirst { it.first == cur }.let { if (it >= 0) sel = it } }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(show = if (sel >= 0) sel + 1 else null, onCrown = { n -> sel = ((if (sel < 0) 0 else sel) + n).coerceIn(0, items.size - 1) }) {
            run { Head(title) }
            items.forEachIndexed { i, (k, t) ->
                val on = cur == k
                Chip(onClick = { sel = i; onPick(k) },
                    modifier = Modifier.fillMaxWidth().rowH().then(if (i == sel) Modifier.border(2.dp, Color.White, RoundedCornerShape(50)) else Modifier),
                    contentPadding = CPAD, label = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) }, icon = { if (on) Text("✓", color = Color(0xFF111111)) },
                    colors = ChipDefaults.chipColors(backgroundColor = if (on) CYAN else BG2, contentColor = if (on) Color(0xFF111111) else Color.White))
            }
        }
    }
}



/** Elementi della pagina principale: spunta = mostra, ▲▼ = sposta (accessi fra accessi, gruppi fra gruppi). */
@Composable
fun HomeListScreen() {
    val ctx = LocalContext.current
    val gates by S.gates
    val devs by S.devs
    val l = devs.orEmpty().filter { it.ok }
    // tre sezioni, come le tre file della pagina principale: accessi ("g:"), clima ("a:"), altri ("t", "s", "c")
    val names = LinkedHashMap<String, String>()
    gates.forEach { names["g:" + it.key] = it.label }
    l.filter { it.type == "ac" }.forEach { names["a:" + it.id] = it.name }
    if (l.any { it.type == "thermostat" }) names["t"] = if (l.count { it.type == "thermostat" } == 1) "Termostato" else "Termostati"
    if (l.any { it.type == "thermostat" || it.type == "sensor" }) names["s"] = "Sensori"
    if (Cams.list.value.isNotEmpty()) names["c"] = "Telecamere"
    fun sec(k: String) = if (k.length > 2 && k[1] == ':') k.substring(0, 1) else "x"
    var ord by remember { mutableStateOf(listOf("g", "a", "x").flatMap { sc -> HomeList.sort(ctx, names.keys.filter { sec(it) == sc }) }) }
    var hide by remember { mutableStateOf(HomeList.hidden(ctx)) }
    fun save() = HomeList.save(ctx, ord, hide)
    fun move(k: String, d: Int) {
        val grp = ord.filter { sec(it) == sec(k) }
        val i = grp.indexOf(k); val j = i + d
        if (j !in grp.indices) return
        val ng = grp.toMutableList().also { it[i] = grp[j]; it[j] = k }
        ord = listOf("g", "a", "x").flatMap { sc -> if (sc == sec(k)) ng else ord.filter { sec(it) == sc } }; save()
    }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Text("Elementi dell'elenco", color = GREY, fontSize = 13.sp)
            listOf("Accessi" to ord.filter { sec(it) == "g" }, "Clima" to ord.filter { sec(it) == "a" }, "Altro" to ord.filter { sec(it) == "x" }).forEach { (title, ks) ->
                if (ks.isEmpty()) return@forEach
                Text(title, color = GREY, fontSize = 11.sp)
                ks.forEachIndexed { i, k ->
                    val shown = k !in hide
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(BG2).height(36.dp).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(if (shown) CYAN else Color.Transparent)
                            .border(1.5.dp, if (shown) CYAN else Color(0xFF5A6266), RoundedCornerShape(4.dp))
                            .clickable { hide = if (shown) hide + k else hide - k; save() }, contentAlignment = Alignment.Center) {
                            if (shown) Text("✓", color = Color(0xFF111111), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(names[k] ?: k, Modifier.weight(1f).padding(start = 8.dp).clickable { hide = if (shown) hide + k else hide - k; save() },
                            color = if (shown) Color.White else GREY, fontSize = 13.sp, maxLines = 1)
                        Text("▲", Modifier.clickable(enabled = i > 0) { move(k, -1) }.padding(horizontal = 6.dp, vertical = 6.dp),
                            color = if (i > 0) GREY else Color(0xFF3A4247), fontSize = 14.sp)
                        Text("▼", Modifier.clickable(enabled = i < ks.size - 1) { move(k, 1) }.padding(horizontal = 6.dp, vertical = 6.dp),
                            color = if (i < ks.size - 1) GREY else Color(0xFF3A4247), fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

/** Telecamera stilizzata (gruppo Telecamere). */
@Composable
fun CamIcon(c: Color) {
    Canvas(Modifier.size(14.dp)) {
        val w = size.minDimension
        val st = Stroke(width = w * 0.11f, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        drawRoundRect(c, Offset(w * .06f, w * .28f), Size(w * .62f, w * .46f), androidx.compose.ui.geometry.CornerRadius(w * .1f), style = st)
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * .7f, w * .44f); lineTo(w * .94f, w * .3f); lineTo(w * .94f, w * .72f); lineTo(w * .7f, w * .58f) }
        drawPath(p, c, style = st)
    }
}

/** Pagina Accessi: pulsanti tre per riga (tocco = apre subito, pressione lunga = la sua pagina). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GatesScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val gates by S.gates
    Poll(6000) { if (nav.currentDestination?.route == "gates" || nav.currentDestination?.route == "open") S.load(ctx) }
    // esito del tocco su ciascun accesso ("invio…", "✓", errore)
    val gmsg = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    fun openGate(g: Gate) {
        if (gmsg[g.key] == "invio…") return
        gmsg[g.key] = "invio…"
        scope.launch {
            val e = withContext(Dispatchers.IO) { Api.open(ctx, g) }
            Haptic.result(ctx, e)
            gmsg[g.key] = e ?: "✓"
            for (t in listOf(2500L, 3000L, 4000L, 6000L)) { delay(t); if (gmsg[g.key] != "invio…") gmsg.remove(g.key); S.load(ctx) }
        }
    }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            run { Text("Accessi", color = GREY, fontSize = 13.sp) }
            // accessi: pulsanti (tocco = apre subito, pressione lunga = la sua pagina); ordine e visibilita' dalle impostazioni
            @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
            val hide = HomeList.hidden(ctx)
            val gs = HomeList.sort(ctx, gates.map { "g:" + it.key }).filter { it !in hide }.mapNotNull { k -> gates.firstOrNull { "g:" + it.key == k } }
            // da 7 a 9 accessi pallini piu' piccoli: tutti nella pagina senza tagli
            if (gs.isNotEmpty()) androidx.compose.runtime.CompositionLocalProvider(LocalCell provides (if (gs.size > 6) 42 else 50).dp) {
                gs.take(9).chunked(3).forEach { row ->
                    run {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { g ->
                                val m = gmsg[g.key]
                                // aperto: disegno che si apre e diventa giallo; il cancellino (senza stato) si apre per qualche secondo dopo il comando
                                val open = g.stato == "aperto" || (g.stato == null && m == "✓")
                                Cell(m?.let { if (it == "✓") "✓ inviato" else it } ?: g.label, { openGate(g) }, onLong = { nav.navigate("gate/" + g.key) },
                                    border = if (open) YELLOW else null,
                                    labelColor = when { m == "✓" -> GREEN; m == "invio…" -> GREY; m != null -> ORANGE; open -> YELLOW; else -> GREY }) {
                                    GateIcon(g.azione, open, if (open) YELLOW else CYAN, 30.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Registro comandi: righe piu' recenti in alto. */
@Composable
fun DiagScreen() {
    val ctx = LocalContext.current
    var l by remember { mutableStateOf(Diag.lines(ctx)) }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 3) {
            Head("Registro comandi")
            Chip(onClick = { Diag.clear(ctx); l = Diag.lines(ctx) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = ChipDefaults.chipColors(backgroundColor = BG2),
                label = { Text("Cancella registro", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (l.isEmpty()) Text("vuoto", color = GREY, fontSize = 12.sp)
            l.forEach { Text(it, color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)) }
        }
    }
}

/** Altezza delle voci a tutta larghezza nelle pagine (CenterScroll): tre per pagina. */
val LocalRowH = androidx.compose.runtime.compositionLocalOf { 52.dp }
@Composable
fun Modifier.rowH(): Modifier = this.height(LocalRowH.current)
/** Margini interni delle voci basse (testo su due righe che resta intero). */
val CPAD = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
