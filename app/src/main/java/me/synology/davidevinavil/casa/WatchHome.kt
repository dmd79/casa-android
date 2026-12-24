package me.synology.davidevinavil.casa

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import org.json.JSONArray
import org.json.JSONObject

/*
 * Altro → Personalizza → Home dell'orologio: le pagine (fino a 3 da 9) e i
 * gruppi della home di Casa sull'orologio. L'orologio manda configurazione ed
 * elenco degli elementi su /casa/hcfg/w; ogni modifica fatta qui parte subito
 * su /casa/hcfg/p e l'orologio la applica (e rimanda la sua).
 */
object WatchHome {
    const val PAGES = 3
    const val PER = 9
    data class It(val key: String, val name: String, val kind: String, val st: String = "")
    data class G(val id: String, val name: String, val items: List<String>)
    data class Cfg(val pages: List<List<String>>, val groups: List<G>, val t: Long)

    val cfg = mutableStateOf<Cfg?>(null)
    val cat = mutableStateOf<List<It>>(emptyList())
    val state = mutableStateOf("chiedo all'orologio…")

    private fun arr(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    fun parse(s: String?): Cfg? = try {
        val o = JSONObject(s ?: "")
        val pa = o.getJSONArray("pages")
        val ga = o.optJSONArray("groups") ?: JSONArray()
        Cfg((0 until pa.length()).map { arr(pa.getJSONArray(it)) }.take(PAGES).let { l -> l + List(PAGES - l.size) { emptyList() } },
            (0 until ga.length()).map { i -> ga.getJSONObject(i).let { g -> G(g.getString("id"), g.optString("name", "Gruppo"), arr(g.optJSONArray("items"))) } },
            o.optLong("t"))
    } catch (e: Exception) { null }

    fun json(c: Cfg) = JSONObject()
        .put("pages", JSONArray(c.pages.map { JSONArray(it) }))
        .put("groups", JSONArray(c.groups.map { g -> JSONObject().put("id", g.id).put("name", g.name).put("items", JSONArray(g.items)) }))
        .put("t", c.t)

    /** Legge l'ultima configurazione mandata dall'orologio. */
    fun load(ctx: Context) {
        Wearable.getDataClient(ctx).dataItems.addOnSuccessListener { items ->
            try {
                var found = false
                items.forEach { di ->
                    if (di.uri.path == "/casa/hcfg/w") {
                        val m = DataMapItem.fromDataItem(di).dataMap
                        parse(m.getString("cfg"))?.let { c -> if (c.t >= (cfg.value?.t ?: 0)) cfg.value = c }
                        cat.value = try { JSONArray(m.getString("cat") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> It(x.getString(0), x.getString(1), x.getString(2), x.optString(3, "")) } } } } catch (e: Exception) { emptyList() }
                        found = true
                    }
                }
                state.value = if (found) "" else "apri Casa sull'orologio una volta, poi riprova"
            } finally { items.release() }
        }.addOnFailureListener { state.value = "orologio non raggiungibile" }
    }

    private fun send(ctx: Context, o: JSONObject) {
        val r = PutDataMapRequest.create("/casa/hcfg/p").apply { dataMap.putString("cfg", o.toString()); dataMap.putLong("at", System.currentTimeMillis()) }
            .asPutDataRequest().setUrgent()
        Wearable.getDataClient(ctx).putDataItem(r)
    }

    fun set(ctx: Context, c: Cfg) {
        val n = c.copy(t = System.currentTimeMillis())
        cfg.value = n
        send(ctx, json(n))
    }

    fun reset(ctx: Context) { send(ctx, json(cfg.value ?: Cfg(List(PAGES) { emptyList() }, emptyList(), 0)).put("reset", true).put("t", System.currentTimeMillis())) }

    fun where(c: Cfg, k: String): Pair<Int, String?>? {
        c.pages.forEachIndexed { p, l -> if (k in l) return p to null }
        c.groups.forEach { g -> if (k in g.items) return -1 to g.id }
        return null
    }
    private fun without(c: Cfg, k: String) = c.copy(pages = c.pages.map { it - k }, groups = c.groups.map { it.copy(items = it.items - k) })

    fun move(ctx: Context, k: String, dir: Int) {
        val c = cfg.value ?: return
        val (p, gid) = where(c, k) ?: return
        if (gid != null) {
            val g = c.groups.first { it.id == gid }; val i = g.items.indexOf(k); val j = i + dir
            if (j !in g.items.indices) return
            set(ctx, c.copy(groups = c.groups.map { if (it.id == gid) it.copy(items = g.items.toMutableList().also { l -> java.util.Collections.swap(l, i, j) }) else it }))
            return
        }
        val pages = c.pages.map { it.toMutableList() }
        val i = pages[p].indexOf(k); val j = i + dir
        if (j in pages[p].indices) java.util.Collections.swap(pages[p], i, j)
        else {
            val q = p + dir
            if (q !in 0 until PAGES || pages[q].size >= PER) return
            pages[p].removeAt(i)
            if (dir < 0) pages[q].add(k) else pages[q].add(0, k)
        }
        set(ctx, c.copy(pages = pages))
    }
    fun toPage(ctx: Context, k: String, page: Int): Boolean {
        val c = without(cfg.value ?: return false, k)
        if (c.pages[page].size >= PER) return false
        set(ctx, c.copy(pages = c.pages.mapIndexed { i, l -> if (i == page) l + k else l })); return true
    }
    fun toGroup(ctx: Context, k: String, gid: String): Boolean {
        if (k.startsWith("U:")) return false
        val c = without(cfg.value ?: return false, k)
        val g = c.groups.firstOrNull { it.id == gid } ?: return false
        if (g.items.size >= PER) return false
        set(ctx, c.copy(groups = c.groups.map { if (it.id == gid) it.copy(items = it.items + k) else it })); return true
    }
    /** Trascinato: nel contenitore [cont] ("p0".."p2" pagina, "u<id>" gruppo) alla posizione [idx] (contata con l'elemento ancora al suo posto). */
    fun place(ctx: Context, k: String, cont: String, idx: Int): Boolean {
        val c0 = cfg.value ?: return false
        val old = where(c0, k)
        val oldCont = old?.let { (p, g) -> if (g != null) "u$g" else "p$p" }
        val oldIdx = old?.let { (p, g) -> if (g != null) c0.groups.first { it.id == g }.items.indexOf(k) else c0.pages[p].indexOf(k) } ?: -1
        val i = if (cont == oldCont && oldIdx in 0 until idx) idx - 1 else idx
        val c = without(c0, k)
        if (cont.startsWith("p")) {
            val p = cont.drop(1).toInt()
            if (cont != oldCont && c.pages[p].size >= PER) return false
            set(ctx, c.copy(pages = c.pages.mapIndexed { n, l -> if (n == p) l.toMutableList().also { it.add(i.coerceIn(0, it.size), k) } else l }))
        } else {
            if (k.startsWith("U:")) return false
            val gid = cont.drop(1)
            val g = c.groups.firstOrNull { it.id == gid } ?: return false
            if (cont != oldCont && g.items.size >= PER) return false
            set(ctx, c.copy(groups = c.groups.map { if (it.id == gid) it.copy(items = it.items.toMutableList().also { l -> l.add(i.coerceIn(0, l.size), k) }) else it }))
        }
        return true
    }
    fun remove(ctx: Context, k: String) { set(ctx, without(cfg.value ?: return, k)) }
    fun newGroup(ctx: Context) {
        val c = cfg.value ?: return
        set(ctx, c.copy(groups = c.groups + G("u" + System.currentTimeMillis().toString(36), "Gruppo " + (c.groups.size + 1), emptyList())))
    }
    fun rename(ctx: Context, id: String, name: String) { val c = cfg.value ?: return; set(ctx, c.copy(groups = c.groups.map { if (it.id == id) it.copy(name = name) else it })) }
    fun deleteGroup(ctx: Context, id: String) { val c = without(cfg.value ?: return, "U:$id"); set(ctx, c.copy(groups = c.groups.filter { it.id != id })) }

    fun kind(k: String) = when (k.substringBefore(":")) {
        "g" -> "accesso"; "a" -> "clima"; "t" -> "termostato"; "s" -> "sensore"; "c" -> "telecamera"; "G" -> "gruppo per tipo"; "U" -> "gruppo mio"; else -> ""
    }
}

/** Icona di un elemento nel quadrante e nell'elenco. */
private fun icon(k: String) = when (k.substringBefore(":")) {
    "g" -> Icons.gate; "a" -> Icons.cool; "t" -> Icons.flame; "s" -> Icons.gauge; "c" -> Icons.cam
    "G" -> when (k) { "G:g" -> Icons.gate; "G:a" -> Icons.cool; "G:t" -> Icons.flame; "G:s" -> Icons.gauge; else -> Icons.cam }
    else -> Icons.dots
}

private val WYELLOW = androidx.compose.ui.graphics.Color(0xFFFFC93C)
private val WCYAN = androidx.compose.ui.graphics.Color(0xFF2FC0FF)
private val WGREY = androidx.compose.ui.graphics.Color(0xFF8A9599)
private val WBG = androidx.compose.ui.graphics.Color(0xFF1C2226)

/**
 * Quadrante dell'orologio disegnato qui, uguale alla home: 3 pallini per riga,
 * fino a 9. [page] 0..2 pagine, 3 Menu; [group] gruppo aperto (null = pagina).
 */
@Composable
private fun Face(c: WatchHome.Cfg, cat: Map<String, WatchHome.It>, page: Int, group: String?, sel: String?,
                 onCell: (String) -> Unit, onBack: () -> Unit, onSwipe: (Int) -> Unit) {
    val keys = if (group != null) c.groups.firstOrNull { it.id == group }?.items.orEmpty() else c.pages.getOrNull(page).orEmpty()
    var acc by remember { mutableStateOf(0f) }
    Box(Modifier.padding(top = 4.dp).size(260.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color.Black)
        .border(6.dp, androidx.compose.ui.graphics.Color(0xFF262626), androidx.compose.foundation.shape.CircleShape)
        .pointerInput(page, group) {
            detectHorizontalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { if (acc < -60) onSwipe(1) else if (acc > 60) onSwipe(-1) }) { ch, d -> ch.consume(); acc += d }
        }, contentAlignment = Alignment.Center) {
        Text(java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date()), color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp))
        if (group == null && page == 3) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Menu", color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp)
                listOf("Impostazioni", "Aggiornamento app").forEach {
                    Text(it, color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, modifier = Modifier.width(150.dp).clip(RoundedCornerShape(20.dp)).background(WBG).padding(horizontal = 12.dp, vertical = 8.dp))
                }
                Text("Casa", color = WGREY, fontSize = 10.sp)
            }
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (group != null) Text("‹ " + (c.groups.firstOrNull { it.id == group }?.name ?: ""), color = WGREY, fontSize = 11.sp, modifier = Modifier.clickable(onClick = onBack))
            if (keys.isEmpty()) Text(if (group != null) "gruppo vuoto" else "pagina vuota:\nsull'orologio non c'è", color = WGREY, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            keys.take(WatchHome.PER).chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { k ->
                        val it2 = cat[k]
                        val open = k.startsWith("g:") && it2?.st == "aperto"
                        val acOn = k.startsWith("a:") && it2 != null && it2.st.isNotBlank() && it2.st != "off"
                        val col = when { open -> WYELLOW; acOn -> modeColor(it2!!.st); k.startsWith("t:") && it2?.st == "on" -> androidx.compose.ui.graphics.Color(0xFFFF8C00); else -> WCYAN }
                        Column(Modifier.width(48.dp).clickable { onCell(k) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(WBG)
                                .then(if (k == sel) Modifier.border(2.dp, androidx.compose.ui.graphics.Color.White, androidx.compose.foundation.shape.CircleShape)
                                      else if (open || acOn) Modifier.border(2.dp, col, androidx.compose.foundation.shape.CircleShape) else Modifier),
                                contentAlignment = Alignment.Center) {
                                if (k.startsWith("U:")) Text("${c.groups.firstOrNull { "U:" + it.id == k }?.items?.size ?: 0}", color = WCYAN, fontSize = 13.sp)
                                else SvgIcon(icon(k), col, 17.dp)
                            }
                            Text(it2?.name ?: c.groups.firstOrNull { "U:" + it.id == k }?.name ?: "?", color = if (open) WYELLOW else WGREY, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (group == null && page < 3) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) { SvgIcon(Icons.down, WGREY, 14.dp) }
        if (group == null && page > 0) Box(Modifier.align(Alignment.TopCenter).padding(top = 32.dp)) { SvgIcon(Icons.up, WGREY, 12.dp) }
    }
}

/** Contenuto del foglio "Home dell'orologio": quadrante fisso in alto, elenco sotto. */
@Composable
fun WatchHomeEditor() {
    val ctx = LocalContext.current
    val c by WatchHome.cfg
    val cat by WatchHome.cat
    val st by WatchHome.state
    LaunchedEffect(Unit) { WatchHome.load(ctx) }
    val cc = c
    if (cc == null) { Text(st, color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(8.dp)); return }
    val catM = cat.associateBy { it.key }
    val names = cat.associate { it.key to it.name } + cc.groups.associate { "U:" + it.id to it.name }
    var note by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf(0) }
    var group by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    // posizioni delle righe (per trascinare e per saltare alla riga scelta nel quadrante)
    val rows = remember { mutableMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val heads = remember { mutableMapOf<String, androidx.compose.ui.geometry.Rect>() }
    var listTop by remember { mutableStateOf(0f) }
    var drag by remember { mutableStateOf<String?>(null) }
    var dy by remember { mutableStateOf(0f) }

    fun pick(k: String) {
        sel = k
        // gruppo: si apre nel quadrante, come sull'orologio
        if (k.startsWith("U:")) group = k.drop(2)
        rows["x" + k]?.let { r -> scope.launch { scroll.animateScrollTo((scroll.value + r.top - listTop - 40).toInt().coerceAtLeast(0)) } }
    }

    /** Dove cade la riga trascinata: contenitore e posizione. */
    fun drop(k: String, y: Float): Pair<String, Int>? {
        rows.entries.filter { it.key != "x$k" }.forEach { (rk, r) ->
            if (y in r.top..r.bottom) {
                val key = rk.drop(1)
                val (p, g) = WatchHome.where(cc, key) ?: return null
                val cont = if (g != null) "u$g" else "p$p"
                val list = if (g != null) cc.groups.first { it.id == g }.items else cc.pages[p]
                val i = list.indexOf(key)
                return cont to (if (y < r.center.y) i else i + 1)
            }
        }
        heads.forEach { (cont, r) -> if (y in r.top..(r.bottom + 30)) return cont to 0 }
        return null
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
        // ── quadrante fisso ──
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Face(cc, catM, page, group, sel, onCell = { pick(it) }, onBack = { group = null },
                onSwipe = { d -> group = null; page = (page + d).coerceIn(0, 3) })
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in 0..3) Box(Modifier.size(if (p == page && group == null) 9.dp else 7.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (p == page && group == null) pal.accent else pal.border).clickable { group = null; page = p })
            }
            Text(if (group != null) "Gruppo " + names["U:$group"] else if (page == 3) "Menu · sempre in fondo" else "Pagina ${page + 1} · scorri a destra o sinistra sul quadrante",
                color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
            note?.let { Text(it, color = pal.warn, fontSize = 13.sp) }
        }
        // ── elenco ──
        Column(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { listTop = it.positionInRoot().y }.verticalScroll(scroll)) {
            @Composable
            fun row(k: String, inGroup: String?) {
                var menu by remember { mutableStateOf(false) }
                val me = drag == k
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    .onGloballyPositioned { rows["x$k"] = it.boundsInRoot().translate(0f, if (me) -dy else 0f) }
                    .zIndex(if (me) 1f else 0f).graphicsLayer { translationY = if (me) dy else 0f; shadowElevation = if (me) 12f else 0f }
                    .clip(RoundedCornerShape(14.dp)).background(if (k == sel) pal.sel else pal.card)
                    .clickable { sel = k; if (inGroup != null) group = inGroup else { group = null; WatchHome.where(cc, k)?.first?.let { page = it } } }
                    .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    // puntini: tenendo premuto si trascina
                    Box(Modifier.size(width = 40.dp, height = 40.dp).pointerInput(k) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { drag = k; dy = 0f; sel = k },
                            onDragEnd = {
                                val r = rows["x$k"]
                                val target = r?.let { drop(k, it.center.y + dy) }
                                if (target != null) note = if (WatchHome.place(ctx, k, target.first, target.second)) null else "Lì non c'è posto (massimo 9)"
                                drag = null; dy = 0f
                            },
                            onDragCancel = { drag = null; dy = 0f },
                        ) { ch, d -> ch.consume(); dy += d.y }
                    }, contentAlignment = Alignment.Center) {
                        Text("⠿", color = pal.muted, fontSize = 22.sp)
                    }
                    SvgIcon(icon(k), pal.accent, 18.dp)
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(names[k] ?: "(non c'è più)", color = pal.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(WatchHome.kind(k), color = pal.muted, fontSize = 11.sp)
                    }
                    Box {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable { menu = true }, contentAlignment = Alignment.Center) { Text("⋯", color = pal.accent, fontSize = 18.sp) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            for (p in 0 until WatchHome.PAGES) if (inGroup != null || WatchHome.where(cc, k)?.first != p)
                                DropdownMenuItem(text = { Text("In pagina ${p + 1}") }, onClick = { menu = false; note = if (WatchHome.toPage(ctx, k, p)) null else "Pagina ${p + 1} piena (massimo 9)" })
                            if (!k.startsWith("U:")) cc.groups.filter { it.id != inGroup }.forEach { g ->
                                DropdownMenuItem(text = { Text("Nel gruppo ${g.name}") }, onClick = { menu = false; note = if (WatchHome.toGroup(ctx, k, g.id)) null else "Gruppo pieno (massimo 9)" })
                            }
                            DropdownMenuItem(text = { Text(if (inGroup != null) "Togli dal gruppo" else "Togli dalla home", color = pal.bad) }, onClick = { menu = false; WatchHome.remove(ctx, k) })
                        }
                    }
                }
            }

            @Composable
            fun add(label: String, onPick: (String) -> Boolean, groupsToo: Boolean) {
                var menu by remember { mutableStateOf(false) }
                val free = (cat.map { it.key } + cc.groups.map { "U:" + it.id }).distinct().filter { WatchHome.where(cc, it) == null && (groupsToo || !it.startsWith("U:")) }
                Box(Modifier.padding(top = 2.dp, bottom = 6.dp)) {
                    Text(label, color = if (free.isEmpty()) pal.muted else pal.accent, fontSize = 14.sp, modifier = Modifier.clickable(enabled = free.isNotEmpty()) { menu = true }.padding(6.dp))
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        free.forEach { k -> DropdownMenuItem(text = { Text((names[k] ?: k) + " · " + WatchHome.kind(k)) }, onClick = { menu = false; note = if (onPick(k)) null else "Pieno (massimo 9)" }) }
                    }
                }
            }

            cc.pages.forEachIndexed { p, l ->
                Text("Pagina ${p + 1} · ${l.size}/${WatchHome.PER}", color = if (p == page && group == null) pal.accent else pal.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp).onGloballyPositioned { heads["p$p"] = it.boundsInRoot() }.clickable { group = null; page = p })
                if (l.isEmpty()) Text("vuota: trascina qui un elemento", color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
                l.forEach { row(it, null) }
                if (l.size < WatchHome.PER) add("+ Aggiungi in pagina ${p + 1}", { k -> WatchHome.toPage(ctx, k, p) }, true)
            }
            Text("Gruppi miei", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
            cc.groups.forEach { g ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(pal.sel).padding(10.dp)) {
                    var nm by remember(g.id) { mutableStateOf(g.name) }
                    OutlinedTextField(value = nm, onValueChange = { nm = it.take(14); if (nm.isNotBlank()) WatchHome.rename(ctx, g.id, nm.trim()) }, singleLine = true,
                        label = { Text("Nome del gruppo") }, modifier = Modifier.fillMaxWidth().onGloballyPositioned { heads["u" + g.id] = it.boundsInRoot() })
                    Text(if (WatchHome.where(cc, "U:" + g.id) == null) "non in home: aggiungilo a una pagina" else "${g.items.size}/${WatchHome.PER} elementi",
                        color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp).clickable { group = g.id })
                    g.items.forEach { row(it, g.id) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (g.items.size < WatchHome.PER) add("+ Aggiungi", { k -> WatchHome.toGroup(ctx, k, g.id) }, false)
                        Text("Elimina gruppo", color = pal.bad, fontSize = 14.sp, modifier = Modifier.clickable { if (group == g.id) group = null; WatchHome.deleteGroup(ctx, g.id) }.padding(6.dp))
                    }
                }
            }
            Text("+ Nuovo gruppo", color = pal.accent, fontSize = 14.sp, modifier = Modifier.clickable { WatchHome.newGroup(ctx) }.padding(6.dp))
            Text("Ripristina come all'inizio", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp, bottom = 20.dp).clickable { WatchHome.reset(ctx); WatchHome.cfg.value = null; WatchHome.state.value = "ripristino…"; android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ WatchHome.load(ctx) }, 2500) }.padding(6.dp))
        }
    }
}
