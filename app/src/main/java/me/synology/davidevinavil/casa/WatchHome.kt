package me.synology.davidevinavil.casa

import android.content.Context
import androidx.compose.foundation.background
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
    data class It(val key: String, val name: String, val kind: String)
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
                        cat.value = try { JSONArray(m.getString("cat") ?: "[]").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> It(x.getString(0), x.getString(1), x.getString(2)) } } } } catch (e: Exception) { emptyList() }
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

/** Contenuto del foglio "Home dell'orologio". */
@Composable
fun WatchHomeEditor() {
    val ctx = LocalContext.current
    val c by WatchHome.cfg
    val cat by WatchHome.cat
    val st by WatchHome.state
    LaunchedEffect(Unit) { WatchHome.load(ctx) }
    val names = cat.associate { it.key to it.name } + (c?.groups ?: emptyList()).associate { "U:" + it.id to it.name }
    var note by remember { mutableStateOf<String?>(null) }
    val cc = c
    if (cc == null) { Text(st, color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(8.dp)); return }
    note?.let { Text(it, color = pal.warn, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }

    @Composable
    fun row(k: String, inGroup: String?) {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(pal.card).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(names[k] ?: "(non c'è più)", color = pal.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(WatchHome.kind(k), color = pal.muted, fontSize = 11.sp)
            }
            @Composable fun b(t: String, f: () -> Unit) = Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = f), contentAlignment = Alignment.Center) { Text(t, color = pal.accent, fontSize = 16.sp) }
            b("▲") { WatchHome.move(ctx, k, -1) }
            b("▼") { WatchHome.move(ctx, k, 1) }
            Box {
                b("⋯") { menu = true }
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
        Box(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
            Text(label, color = if (free.isEmpty()) pal.muted else pal.accent, fontSize = 14.sp, modifier = Modifier.clickable(enabled = free.isNotEmpty()) { menu = true }.padding(6.dp))
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                free.forEach { k -> DropdownMenuItem(text = { Text((names[k] ?: k) + " · " + WatchHome.kind(k)) }, onClick = { menu = false; note = if (onPick(k)) null else "Pieno (massimo 9)" }) }
            }
        }
    }

    cc.pages.forEachIndexed { p, l ->
        Text("Pagina ${p + 1} · ${l.size}/${WatchHome.PER}", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
        if (l.isEmpty()) Text("vuota: non si vede", color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
        l.forEach { row(it, null) }
        if (l.size < WatchHome.PER) add("+ Aggiungi in pagina ${p + 1}", { k -> WatchHome.toPage(ctx, k, p) }, true)
    }
    Text("Gruppi miei", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
    cc.groups.forEach { g ->
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(pal.sel).padding(10.dp)) {
            var nm by remember(g.id) { mutableStateOf(g.name) }
            OutlinedTextField(value = nm, onValueChange = { nm = it.take(14); if (nm.isNotBlank()) WatchHome.rename(ctx, g.id, nm.trim()) }, singleLine = true,
                label = { Text("Nome del gruppo") }, modifier = Modifier.fillMaxWidth())
            Text(if (WatchHome.where(cc, "U:" + g.id) == null) "non in home: aggiungilo a una pagina" else "${g.items.size}/${WatchHome.PER} elementi",
                color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            g.items.forEach { row(it, g.id) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (g.items.size < WatchHome.PER) add("+ Aggiungi", { k -> WatchHome.toGroup(ctx, k, g.id) }, false)
                Text("Elimina gruppo", color = pal.bad, fontSize = 14.sp, modifier = Modifier.clickable { WatchHome.deleteGroup(ctx, g.id) }.padding(6.dp))
            }
        }
    }
    Text("+ Nuovo gruppo", color = pal.accent, fontSize = 14.sp, modifier = Modifier.clickable { WatchHome.newGroup(ctx) }.padding(6.dp))
    Text("Ripristina come all'inizio", color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp).clickable { WatchHome.reset(ctx); WatchHome.cfg.value = null; WatchHome.state.value = "ripristino…"; android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ WatchHome.load(ctx) }, 2500) }.padding(6.dp))
}
