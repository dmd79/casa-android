package me.synology.davidevinavil.casa.wear

import android.content.Context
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
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/*
 * Home dell'orologio configurabile: fino a 3 pagine di 9 pallini ciascuna,
 * con gruppi (fissi per tipo, o miei con nome). Si organizza dall'orologio
 * (⚙ → Organizza home) o dal telefono (Altro → Personalizza → Home
 * dell'orologio): la configurazione viaggia nel Data Layer.
 *   /casa/hcfg/w  orologio → telefono: configurazione + elenco degli elementi
 *   /casa/hcfg/p  telefono → orologio: configurazione modificata
 * Chiavi: g:<accesso> a:<clima> t:<termostato> s:<sensore> c:<telecamera>,
 * G:g G:a G:t G:s G:c gruppi per tipo, U:<id> gruppi miei.
 */

data class HItem(val key: String, val name: String, val kind: String, val st: String = "")

object HomeCfg {
    const val PAGES = 3
    const val PER = 9
    data class UGroup(val id: String, val name: String, val items: List<String>)
    data class Cfg(val pages: List<List<String>>, val groups: List<UGroup>, val t: Long)

    /** configurazione salvata (null = mai modificata: si usa quella di partenza) */
    val saved = mutableStateOf<Cfg?>(null)
    private var loaded = false

    fun toJson(c: Cfg): JSONObject = JSONObject()
        .put("pages", JSONArray(c.pages.map { JSONArray(it) }))
        .put("groups", JSONArray(c.groups.map { g -> JSONObject().put("id", g.id).put("name", g.name).put("items", JSONArray(g.items)) }))
        .put("t", c.t)

    fun fromJson(s: String?): Cfg? = try {
        val o = JSONObject(s ?: "")
        fun arr(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
        val pa = o.getJSONArray("pages")
        val ga = o.optJSONArray("groups") ?: JSONArray()
        Cfg((0 until pa.length()).map { arr(pa.getJSONArray(it)) }.take(PAGES).let { l -> l + List(PAGES - l.size) { emptyList() } },
            (0 until ga.length()).map { i -> ga.getJSONObject(i).let { g -> UGroup(g.getString("id"), g.optString("name", "Gruppo"), arr(g.optJSONArray("items"))) } },
            o.optLong("t"))
    } catch (e: Exception) { null }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        saved.value = fromJson(Api.prefs(ctx).getString("hcfg", null))
    }

    fun save(ctx: Context, c: Cfg?, publishNow: Boolean = true) {
        val p = Api.prefs(ctx).edit()
        if (c == null) p.remove("hcfg") else p.putString("hcfg", toJson(c).toString())
        p.apply()
        saved.value = c
        loaded = true
        HomeList.ver.value++
        if (publishNow) publish(ctx, force = true)
    }

    /** Elenco di tutto quello che si puo' mettere in home, con i nomi. */
    fun catalog(ctx: Context): List<HItem> {
        val devs = S.devs.value.orEmpty().filter { it.ok }
        val gates = S.gates.value
        val cams = Cams.list.value
        val l = ArrayList<HItem>()
        gates.forEach { l += HItem("g:" + it.key, it.label, "g", it.stato ?: "") }
        devs.filter { it.type == "ac" }.forEach { l += HItem("a:" + it.id, it.name, "a", acModeOf(it)) }
        devs.filter { it.type == "thermostat" }.forEach { l += HItem("t:" + it.id, it.name, "t", if (it.flame == true) "on" else "") }
        devs.filter { it.type == "sensor" }.forEach { l += HItem("s:" + it.id, it.name, "s") }
        cams.forEach { l += HItem("c:" + it.first, it.second, "c") }
        if (gates.isNotEmpty()) l += HItem("G:g", "Accessi (tutti)", "G")
        if (devs.any { it.type == "ac" }) l += HItem("G:a", "Clima (tutti)", "G")
        if (devs.any { it.type == "thermostat" }) l += HItem("G:t", "Termostati (tutti)", "G")
        if (devs.any { it.type == "sensor" || it.type == "thermostat" }) l += HItem("G:s", "Sensori (tutti)", "G")
        if (cams.isNotEmpty()) l += HItem("G:c", "Telecamere (tutte)", "G")
        (saved.value?.groups ?: emptyList()).forEach { l += HItem("U:" + it.id, it.name, "U") }
        return l
    }

    /** Come la home di prima: accessi, clima, poi termostato, sensori, telecamere. */
    fun default(ctx: Context): Cfg {
        val devs = S.devs.value.orEmpty().filter { it.ok }
        val hide = HomeList.hidden(ctx)
        val g = HomeList.sort(ctx, S.gates.value.map { "g:" + it.key }).filter { it !in hide }
        val a = HomeList.sort(ctx, devs.filter { it.type == "ac" }.map { "a:" + it.id }).filter { it !in hide }
        val th = devs.filter { it.type == "thermostat" }
        val p1 = ArrayList<String>()
        p1 += if (g.size <= 3) g else g.take(2) + "G:g"
        p1 += if (a.size <= 3) a else a.take(2) + "G:a"
        val r3 = HomeList.sort(ctx, listOf("t", "s", "c")).filter { it !in hide }.mapNotNull {
            when (it) {
                "t" -> if (th.size == 1) "t:" + th[0].id else if (th.size > 1) "G:t" else null
                "s" -> if (devs.any { d -> d.type == "sensor" || d.type == "thermostat" }) "G:s" else null
                else -> if (Cams.list.value.isNotEmpty()) "G:c" else null
            }
        }
        p1 += r3
        return Cfg(listOf(p1.take(PER), p1.drop(PER).take(PER), emptyList()), emptyList(), 0)
    }

    /** Configurazione in uso (salvata, o quella di partenza). */
    fun cur(ctx: Context): Cfg { load(ctx); return saved.value ?: default(ctx) }

    fun group(ctx: Context, id: String) = cur(ctx).groups.firstOrNull { it.id == id }

    // ── modifiche ─────────────────────────────────────────

    private fun put(ctx: Context, c: Cfg) = save(ctx, c.copy(t = System.currentTimeMillis()))

    /** Dove sta un elemento: pagina (0..2) o gruppo (id), e posizione. */
    fun where(c: Cfg, key: String): Triple<Int, String?, Int>? {
        c.pages.forEachIndexed { p, l -> l.indexOf(key).let { if (it >= 0) return Triple(p, null, it) } }
        c.groups.forEach { g -> g.items.indexOf(key).let { if (it >= 0) return Triple(-1, g.id, it) } }
        return null
    }

    private fun without(c: Cfg, key: String) = c.copy(pages = c.pages.map { it - key }, groups = c.groups.map { it.copy(items = it.items - key) })

    /** Sposta di una posizione (dir -1 su, +1 giu'); ai bordi passa alla pagina vicina se c'e' posto. */
    fun move(ctx: Context, key: String, dir: Int) {
        val c = cur(ctx)
        val (p, gid, i) = where(c, key) ?: return
        if (gid != null) {
            val g = c.groups.first { it.id == gid }
            val j = i + dir
            if (j !in g.items.indices) return
            val l = g.items.toMutableList().also { java.util.Collections.swap(it, i, j) }
            put(ctx, c.copy(groups = c.groups.map { if (it.id == gid) it.copy(items = l) else it }))
            return
        }
        val pages = c.pages.map { it.toMutableList() }
        val j = i + dir
        if (j in pages[p].indices) java.util.Collections.swap(pages[p], i, j)
        else {
            // pagina vicina (saltando oltre e' il limite: 3 pagine)
            val q = p + dir
            if (q !in 0 until PAGES || pages[q].size >= PER) return
            pages[p].removeAt(i)
            if (dir < 0) pages[q].add(key) else pages[q].add(0, key)
        }
        put(ctx, c.copy(pages = pages))
    }

    /** In fondo a una pagina (se c'e' posto). */
    fun toPage(ctx: Context, key: String, page: Int): Boolean {
        val c = without(cur(ctx), key)
        if (c.pages[page].size >= PER) return false
        put(ctx, c.copy(pages = c.pages.mapIndexed { i, l -> if (i == page) l + key else l }))
        return true
    }

    /** Dentro un gruppo mio (al massimo 9; un gruppo non va dentro un gruppo). */
    fun toGroup(ctx: Context, key: String, gid: String): Boolean {
        if (key.startsWith("U:")) return false
        val c = without(cur(ctx), key)
        val g = c.groups.firstOrNull { it.id == gid } ?: return false
        if (g.items.size >= PER) return false
        put(ctx, c.copy(groups = c.groups.map { if (it.id == gid) it.copy(items = it.items + key) else it }))
        return true
    }

    fun remove(ctx: Context, key: String) = put(ctx, without(cur(ctx), key))

    fun newGroup(ctx: Context, name: String? = null): String {
        val c = cur(ctx)
        val id = "u" + System.currentTimeMillis().toString(36)
        val n = name ?: "Gruppo " + (c.groups.size + 1)
        put(ctx, c.copy(groups = c.groups + UGroup(id, n, emptyList())))
        return id
    }

    fun deleteGroup(ctx: Context, id: String) {
        val c = without(cur(ctx), "U:$id")
        put(ctx, c.copy(groups = c.groups.filter { it.id != id }))
    }

    /** Non messi da nessuna parte (ne' in una pagina ne' in un gruppo). */
    fun free(ctx: Context): List<HItem> {
        val c = cur(ctx)
        return catalog(ctx).filter { where(c, it.key) == null }
    }

    // ── telefono ──────────────────────────────────────────

    private var lastPub = ""

    /** Manda al telefono configurazione ed elenco (solo se cambiati). */
    fun publish(ctx: Context, force: Boolean = false) {
        try {
            val cat = catalog(ctx)
            if (cat.isEmpty() && !force) return
            val cfg = toJson(cur(ctx)).put("saved", saved.value != null).toString()
            val catJ = JSONArray(cat.map { JSONArray(listOf(it.key, it.name, it.kind, it.st)) }).toString()
            val sig = cfg + catJ
            if (sig == lastPub && !force) return
            lastPub = sig
            val r = PutDataMapRequest.create("/casa/hcfg/w").apply {
                dataMap.putString("cfg", cfg); dataMap.putString("cat", catJ); dataMap.putLong("at", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(ctx.applicationContext).putDataItem(r)
        } catch (e: Exception) { }
    }

    /** Configurazione arrivata dal telefono. */
    fun fromPhone(ctx: Context, raw: String?) {
        load(ctx)
        val c = fromJson(raw) ?: return
        val reset = try { JSONObject(raw ?: "").optBoolean("reset") } catch (e: Exception) { false }
        if (reset) { save(ctx, null); return }
        if (c.t <= (saved.value?.t ?: 0)) return
        save(ctx, c)
    }
}

/** Esito dei comandi agli accessi toccati nella home e nei gruppi ("invio…", "✓", errore). */
object GateUi {
    val msg = mutableStateMapOf<String, String>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    fun open(ctx: Context, g: Gate) {
        if (msg[g.key] == "invio…") return
        msg[g.key] = "invio…"
        Diag.log(ctx, "tocco " + g.label + " (app)")
        scope.launch {
            val e = withContext(Dispatchers.IO) { Api.open(ctx, g) }
            Haptic.result(ctx, e)
            msg[g.key] = e ?: "✓"
            // stato del cancello: si rilegge mentre si muove
            for (t in listOf(2500L, 3000L, 4000L, 6000L)) { delay(t); if (msg[g.key] != "invio…") msg.remove(g.key); S.load(ctx) }
        }
    }
}

/** Un pallino della home (o di un gruppo mio); null se l'elemento non c'e' piu'. */
@Composable
fun homeCell(key: String, nav: NavHostController): (@Composable () -> Unit)? {
    val ctx = LocalContext.current
    val devs = S.devs.value.orEmpty().filter { it.ok }
    val gates = S.gates.value
    val cams = Cams.list.value
    val id = key.substringAfter(":")
    return when (key.substringBefore(":")) {
        "g" -> gates.firstOrNull { it.key == id }?.let { g -> @Composable {
            val m = GateUi.msg[g.key]
            val open = g.stato == "aperto"
            Cell(m?.let { if (it == "✓") "✓ inviato" else it } ?: g.label, { GateUi.open(ctx, g) }, onLong = { nav.navigate("gate/" + g.key) },
                border = if (open) YELLOW else null,
                labelColor = when { m == "✓" -> GREEN; m == "invio…" -> GREY; m != null -> ORANGE; open -> YELLOW; else -> GREY }) {
                GateIcon(g.azione, open, if (open) YELLOW else CYAN, 28.dp)
            }
        } }
        "a" -> devs.firstOrNull { it.id == id && it.type == "ac" }?.let { d -> @Composable {
            val m = acModeOf(d)
            val on = m != "off"
            Cell(d.name, { nav.navigate("ac/" + d.id) }, border = if (on) acColor(m) else null) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(imageVector = modeIcon(if (on) m else Api.prefs(ctx).getString("acl_" + d.id, null) ?: "cool"), contentDescription = null, modifier = Modifier.size(13.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (on) acColor(m) else GREY))
                    Text(f1(Rooms.v[d.id] ?: d.cur) + "°", fontSize = 11.sp, color = if (on) Color.White else Color(0xFFAAAAAA))
                }
            }
        } }
        "t" -> devs.firstOrNull { it.id == id && it.type == "thermostat" }?.let { d -> @Composable {
            val (_, col) = thermoState(d)
            Cell(d.name, { nav.navigate("thermo/" + d.id) }, border = col) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(imageVector = FLAME, contentDescription = null, modifier = Modifier.size(14.dp), alpha = if (d.flame == true) 1f else 0.28f)
                    Text(f1(d.cur) + "°", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        } }
        "s" -> devs.firstOrNull { it.id == id }?.let { d -> @Composable {
            Cell(d.name, { nav.navigate("sens/" + d.id) }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(imageVector = THERMO_IC, contentDescription = null, modifier = Modifier.size(12.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(CYAN))
                    Text(f1(d.cur) + "°", fontSize = 11.sp)
                }
            }
        } }
        "c" -> cams.firstOrNull { it.first == id }?.let { c -> @Composable {
            Cell(c.second, { nav.navigate("cam/" + c.first) }) { CamIcon(CYAN) }
        } }
        "G" -> { val r: (@Composable () -> Unit)? = when (id) {
            "g" -> gates.takeIf { it.isNotEmpty() }?.let { _ -> @Composable {
                val anyOpen = gates.any { it.stato == "aperto" }
                Cell("Accessi", { nav.navigate("gates") }, border = if (anyOpen) YELLOW else null, labelColor = if (anyOpen) YELLOW else GREY) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        GateIcon(gates.firstOrNull { it.stato == "aperto" }?.azione ?: "cancello", anyOpen, if (anyOpen) YELLOW else CYAN, 18.dp)
                        Text("${gates.size}", fontSize = 12.sp)
                    }
                }
            } }
            "a" -> devs.filter { it.type == "ac" }.takeIf { it.isNotEmpty() }?.let { ac -> @Composable {
                val m = ac.firstOrNull { a -> acModeOf(a) != "off" }?.let { acModeOf(it) }
                Cell("Clima", { nav.navigate("group/a") }, border = if (m != null) acColor(m) else Color(0xFF5A6266)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(imageVector = modeIcon(m ?: "cool"), contentDescription = null, modifier = Modifier.size(14.dp),
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(if (m != null) acColor(m) else GREY))
                        Text("${ac.size}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            } }
            "t" -> devs.filter { it.type == "thermostat" }.takeIf { it.isNotEmpty() }?.let { th -> @Composable {
                val d = th.first()
                Cell("Termostati", { nav.navigate("group/t") }, border = thermoState(d).second) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(imageVector = FLAME, contentDescription = null, modifier = Modifier.size(14.dp), alpha = if (th.any { it.flame == true }) 1f else 0.28f)
                        Text("${th.size}", fontSize = 12.sp)
                    }
                }
            } }
            "s" -> devs.filter { it.type == "sensor" || it.type == "thermostat" }.takeIf { it.isNotEmpty() }?.let { se -> @Composable {
                Cell("Sensori", { nav.navigate("group/s") }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(imageVector = THERMO_IC, contentDescription = null, modifier = Modifier.size(14.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(CYAN))
                        Text("${se.size}", fontSize = 12.sp)
                    }
                }
            } }
            "c" -> cams.takeIf { it.isNotEmpty() }?.let { _ -> @Composable {
                Cell("Telecamere", { nav.navigate("cams") }) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { CamIcon(CYAN); Text("${cams.size}", fontSize = 12.sp) }
                }
            } }
            else -> null
        }; r }
        "U" -> HomeCfg.group(ctx, id)?.let { g -> @Composable {
            // bordo giallo se dentro c'e' un accesso aperto
            val anyOpen = g.items.any { k -> k.startsWith("g:") && gates.any { "g:" + it.key == k && it.stato == "aperto" } }
            Cell(g.name, { nav.navigate("ugroup/" + g.id) }, border = if (anyOpen) YELLOW else null, labelColor = if (anyOpen) YELLOW else GREY) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${g.items.size}", color = CYAN, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("gruppo", color = GREY, fontSize = 8.sp)
                }
            }
        } }
        else -> null
    }
}

/** Righe da 3 pallini (fino a 9 per pagina). */
@Composable
fun cellRows(keys: List<String>, nav: NavHostController): List<@Composable () -> Unit> {
    val cells = keys.mapNotNull { homeCell(it, nav) }.take(HomeCfg.PER)
    return cells.chunked(3).map { row -> @Composable { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { row.forEach { it() } } } }
}

/** Gruppo mio: i suoi pallini, come una pagina della home. */
@Composable
fun UGroupScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
    @Suppress("UNUSED_VARIABLE") val d = S.devs.value
    @Suppress("UNUSED_VARIABLE") val gg = S.gates.value
    Poll(6000) { if (nav.currentDestination?.route == "ugroup/{id}") { S.load(ctx); Rooms.load(ctx, S.devs.value) } }
    val g = HomeCfg.group(ctx, id)
    val k = LocalConfiguration.current.screenWidthDp / 248f
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Head(g?.name ?: "Gruppo")
            if (g == null || g.items.isEmpty()) Text("vuoto: ⚙ → Organizza home", color = GREY, fontSize = 12.sp, textAlign = TextAlign.Center)
            else androidx.compose.runtime.CompositionLocalProvider(LocalCell provides (44 * k).dp) { cellRows(g.items, nav).forEach { it() } }
        }
    }
}

// ── organizzare dall'orologio ────────────────────────────────

private fun kindLabel(k: String) = when (k.substringBefore(":")) {
    "g" -> "accesso"; "a" -> "clima"; "t" -> "termostato"; "s" -> "sensore"; "c" -> "telecamera"; "G" -> "gruppo per tipo"; "U" -> "gruppo mio"; else -> ""
}

private fun enc(k: String) = java.net.URLEncoder.encode(k, "UTF-8").replace("+", "%20")

/** ⚙ → Organizza home: pagine e gruppi. */
@Composable
fun HomeCfgScreen(nav: NavHostController) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
    val c = HomeCfg.cur(ctx)
    val names = HomeCfg.catalog(ctx).associate { it.key to it.name }
    val col = ChipDefaults.chipColors(backgroundColor = BG2)
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Head("Organizza home")
            c.pages.forEachIndexed { p, l ->
                Text("Pagina ${p + 1} · ${l.size}/${HomeCfg.PER}", color = GREY, fontSize = 12.sp)
                if (l.isEmpty()) Text("vuota", color = GREY, fontSize = 11.sp)
                l.forEach { key ->
                    Chip(onClick = { nav.navigate("hcitem/" + enc(key)) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                        label = { Text(names[key] ?: "(non c'è più)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(kindLabel(key), color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
            }
            Chip(onClick = { nav.navigate("hcadd/-") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col, label = { Text("+ Aggiungi elemento", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            Text("Gruppi miei", color = GREY, fontSize = 12.sp)
            c.groups.forEach { g ->
                Chip(onClick = { nav.navigate("hcgroup/" + g.id) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                    label = { Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("${g.items.size} elementi" + if (HomeCfg.where(c, "U:" + g.id) == null) " · non in home" else "", color = GREY, maxLines = 1) })
            }
            Chip(onClick = { val id = HomeCfg.newGroup(ctx); nav.navigate("hcgroup/$id") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                label = { Text("+ Nuovo gruppo", maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("il nome si cambia dal telefono", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (HomeCfg.saved.value != null) Chip(onClick = { HomeCfg.save(ctx, null) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                label = { Text("Ripristina", maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("come all'inizio", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

/** Un elemento: spostarlo, metterlo in un gruppo, toglierlo. */
@Composable
fun HomeItemScreen(key: String, nav: NavHostController) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
    val c = HomeCfg.cur(ctx)
    val w = HomeCfg.where(c, key)
    val name = HomeCfg.catalog(ctx).firstOrNull { it.key == key }?.name ?: "(non c'è più)"
    val col = ChipDefaults.chipColors(backgroundColor = BG2)
    var note by remember { mutableStateOf<String?>(null) }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Head(name)
            Text(when { w == null -> "non in home"; w.second != null -> "nel gruppo " + (c.groups.firstOrNull { it.id == w.second }?.name ?: ""); else -> "pagina ${w.first + 1}, posto ${w.third + 1}" }, color = GREY, fontSize = 11.sp)
            note?.let { Text(it, color = ORANGE, fontSize = 11.sp) }
            if (w != null) {
                Chip(onClick = { HomeCfg.move(ctx, key, -1) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col, label = { Text("▲ Prima", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                Chip(onClick = { HomeCfg.move(ctx, key, 1) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col, label = { Text("▼ Dopo", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            for (p in 0 until HomeCfg.PAGES) if (w == null || w.second != null || w.first != p)
                Chip(onClick = { note = if (HomeCfg.toPage(ctx, key, p)) null else "pagina ${p + 1} piena" }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                    label = { Text("In pagina ${p + 1}", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (!key.startsWith("U:")) c.groups.filter { it.id != w?.second }.forEach { g ->
                Chip(onClick = { note = if (HomeCfg.toGroup(ctx, key, g.id)) null else "gruppo pieno" }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                    label = { Text("Nel gruppo " + g.name, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            if (w != null) Chip(onClick = { HomeCfg.remove(ctx, key); nav.popBackStack() }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                label = { Text("Togli", color = ORANGE, maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text(if (w.second != null) "dal gruppo" else "dalla home", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

/** Aggiungere un elemento non ancora messo: in pagina (la prima con posto) o nel gruppo [gid]. */
@Composable
fun HomeAddScreen(gid: String?, nav: NavHostController) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
    val l = HomeCfg.free(ctx).filter { gid == null || !it.key.startsWith("U:") }
    val col = ChipDefaults.chipColors(backgroundColor = BG2)
    var note by remember { mutableStateOf<String?>(null) }
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Head(if (gid == null) "Aggiungi" else "Aggiungi al gruppo")
            note?.let { Text(it, color = ORANGE, fontSize = 11.sp) }
            if (l.isEmpty()) Text("c'è già tutto", color = GREY, fontSize = 12.sp)
            l.forEach { it2 ->
                Chip(onClick = {
                    val ok = if (gid != null) HomeCfg.toGroup(ctx, it2.key, gid)
                        else (0 until HomeCfg.PAGES).any { p -> HomeCfg.cur(ctx).pages[p].size < HomeCfg.PER && HomeCfg.toPage(ctx, it2.key, p) }
                    note = if (ok) null else if (gid != null) "gruppo pieno" else "pagine piene"
                }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                    label = { Text(it2.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text(kindLabel(it2.key), color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
    }
}

/** Gruppo mio: cosa contiene, aggiungere, eliminarlo. */
@Composable
fun HomeGroupScreen(id: String, nav: NavHostController) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val hv = HomeList.ver.value
    val c = HomeCfg.cur(ctx)
    val g = c.groups.firstOrNull { it.id == id }
    val names = HomeCfg.catalog(ctx).associate { it.key to it.name }
    val col = ChipDefaults.chipColors(backgroundColor = BG2)
    Scaffold(timeText = { TimeText() }) {
        CenterScroll(gap = 4) {
            Head(g?.name ?: "Gruppo")
            if (g == null) return@CenterScroll
            Text("${g.items.size}/${HomeCfg.PER}" + if (HomeCfg.where(c, "U:$id") == null) " · non in home" else "", color = GREY, fontSize = 11.sp)
            g.items.forEach { key ->
                Chip(onClick = { nav.navigate("hcitem/" + enc(key)) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                    label = { Text(names[key] ?: "(non c'è più)", maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text(kindLabel(key), color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            Chip(onClick = { nav.navigate("hcadd/$id") }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col, label = { Text("+ Aggiungi elemento", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            if (HomeCfg.where(c, "U:$id") == null) Chip(onClick = { nav.navigate("hcitem/" + enc("U:$id")) }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                label = { Text("Metti in home", maxLines = 1, overflow = TextOverflow.Ellipsis) })
            Chip(onClick = { HomeCfg.deleteGroup(ctx, id); nav.popBackStack() }, modifier = Modifier.fillMaxWidth().rowH(), contentPadding = CPAD, colors = col,
                label = { Text("Elimina gruppo", color = ORANGE, maxLines = 1, overflow = TextOverflow.Ellipsis) }, secondaryLabel = { Text("gli elementi tornano liberi", color = GREY, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}
