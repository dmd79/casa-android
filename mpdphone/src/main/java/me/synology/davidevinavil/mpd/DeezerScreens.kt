package me.synology.davidevinavil.mpd

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Posizione degli elenchi e ultima ricerca: tornando indietro si ritrova tutto com'era. */
private object DzKeep {
    val pos = HashMap<String, LazyListState>()
    var q by mutableStateOf("")
    var type by mutableStateOf("track")
    var done by mutableStateOf<Pair<String, String>?>(null)
    var res by mutableStateOf<List<DzItem>?>(null)
}

private fun count(n: Int?) = when (n) { null -> null; 1 -> "1 brano"; else -> "$n brani" }
private fun kind(t: String) = when (t) { "album" -> "Album"; "playlist" -> "Playlist"; "artist" -> "Artista"; "favorites" -> "Brani preferiti"; else -> "Brano" }

/** Elenco letto dal ponte, con attesa, errore e "Riprova". */
@Composable
private fun rememberDz(path: String): Triple<List<DzItem>?, String?, () -> Unit> {
    var l by remember(path) { mutableStateOf(Deezer.ready(path)) }
    var err by remember(path) { mutableStateOf<String?>(null) }
    var again by remember(path) { mutableIntStateOf(0) }
    LaunchedEffect(path, again, Deezer.shown) { if (l == null) { val (a, e) = Deezer.list(path); l = a; err = e } }
    // playlist cambiata: si rilegge, lasciando a schermo l'elenco di prima finche' non arriva il nuovo
    val ver = remember(path) { Deezer.listVer }
    LaunchedEffect(path, Deezer.listVer) { if (Deezer.listVer != ver && (path.startsWith("/my/") || path.startsWith("/playlist/"))) Deezer.list(path).first?.let { l = it } }
    return Triple(l, err, { err = null; again++ })
}

@Composable
private fun Wait(err: String?, retry: () -> Unit) = Column(Modifier.padding(20.dp)) {
    Text(err ?: "Carico…", color = pal.sub)
    if (err != null) TextButton(onClick = retry) { Text("Riprova") }
}

/** Cosa fare di una playlist, album o artista. */
@Composable
private fun DzActs(i: DzItem, s: Song, close: () -> Unit) = ActionSheet(i.title, kind(i.type), { Thumb(s, 52.dp, 8.dp) }, listOf(
    Act(Icons.Filled.PlayArrow, "Riproduci", "al posto della coda di Deezer", main = true) { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id) } },
    Act(Icons.Filled.Shuffle, "Casuale") { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id, true) } },
    Act(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in coda", "in fondo alla coda di Deezer") { Player.deezer("${i.title}: in coda") { Deezer.add(i.type, i.id) } },
), close)
private fun under(i: DzItem) = listOfNotNull(i.artist.ifBlank { null }, count(i.tracks)).joinToString(" · ").ifBlank { null }

/** Playlist, album o artista: tocco apre, il menu suona o mette in coda. */
@Composable
private fun DzRow(i: DzItem, nav: Nav) {
    var hold by remember { mutableStateOf(false) }
    val s = remember(i) { Deezer.song(i) }
    ListRow(onClick = { nav.go("dz:" + Deezer.keep(i)) }, onHold = { hold = true }) { Thumb(s, 44.dp); Two(i.title, under(i)) }
    if (hold) DzActs(i, s) { hold = false }
}

/** La stessa cosa, a icone. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DzCell(i: DzItem, nav: Nav) {
    var hold by remember { mutableStateOf(false) }
    val s = remember(i) { Deezer.song(i) }
    val h = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(onClick = { nav.go("dz:" + Deezer.keep(i)) }, onLongClickLabel = "Altre azioni", onLongClick = { h.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); hold = true }).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Thumb(s, 104.dp, 10.dp, large = true)
        Text(i.title, color = pal.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        Text(under(i) ?: "", color = pal.sub, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (hold) DzActs(i, s) { hold = false }
}

/** Brano: tocco chiede se suonarlo (con quelli dopo) o metterlo in coda. */
@Composable
private fun DzTrack(t: DzItem, all: List<DzItem>, cover: Boolean) {
    var ask by remember { mutableStateOf(false) }
    val s = remember(t) { Deezer.song(t) }
    val now = Player.dzId == t.id
    val tap: () -> Unit = { if (t.available) ask = true else Player.say("brano non disponibile su Deezer") }
    ListRow(onClick = tap, onHold = tap) {
        if (cover) Thumb(s, 44.dp)
        Two(if (t.available) t.title else t.title + " (non disponibile)", s.sub, bold = now)
        Secs(t.secs)
    }
    if (ask) ActionSheet(t.title, s.sub, { Thumb(s, 52.dp, 8.dp) }, listOf(
        Act(Icons.Filled.PlayArrow, "Riproduci", if (all.size > 1) "da qui in poi, con tutto l'elenco" else "al posto della coda di Deezer", main = true) { Player.deezer("${t.title}: in riproduzione") { Deezer.playFrom(all, t) } },
        Act(Icons.Filled.AutoAwesome, "Avvia mix", "brani simili, a partire da questo") { Player.deezer("Mix da ${t.title}") { Deezer.mix(t.id) } },
        Act(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in coda", "in fondo alla coda di Deezer") { Player.deezer("${t.title}: in coda") { Deezer.add("track", t.id) } },
        Act(Icons.Filled.LibraryAdd, "Aggiungi a playlist", "una di quelle create da te") { DzAdd.what = t.id to t.title },
    ), { ask = false })
}

/** Sezione Deezer: ricerca, da dove riprendere, le proprie playlist e gli album. */
@Composable
fun DeezerScreen(nav: Nav) {
    val (pl, e1, again1) = rememberDz("/my/playlists")
    val (al, e2, again2) = rememberDz("/my/albums")
    Page({
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(6.dp)).background(pal.btn).clickable { nav.go("dzsearch") }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Ic.search, null, Modifier.size(16.dp), tint = pal.sub); Text(DzKeep.q.ifBlank { "Cerca su Deezer" }, color = pal.sub, fontSize = 16.sp, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
            }
            Ib(if (Conf.dzGrid) Ic.list else Ic.grid, if (Conf.dzGrid) "Mostra a elenco" else "Mostra a icone") { Conf.dzGrid(!Conf.dzGrid) }
            Ib(Ic.refresh, "Ricarica playlist e album") { Deezer.reload() }
        }
    }) {
        val wide: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(if (Conf.dzGrid) androidx.compose.foundation.lazy.grid.GridCells.Adaptive(112.dp) else androidx.compose.foundation.lazy.grid.GridCells.Fixed(1),
            state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
            if (!Deezer.shown || Deezer.offline) item(span = wide) { Text(if (Player.info != null) Player.info.orEmpty() else if (Deezer.offline) "Deezer non è collegato, o è spento sul player" else "Deezer non risponde", color = BAD, modifier = Modifier.padding(16.dp)) }
            if (Deezer.offline && PureBit.on) item(span = wide) { Btns { Btn("Collega l'account", main = true) { Section.now = "src"; nav.go("settings") } } }
            item(span = wide) { Btns {
                Deezer.toResume?.let { t -> Pill(Ic.play, "Riprendi: $t", main = true) { Player.deezer("Deezer: riprende") { Deezer.cmd("resume") } } }
                Pill(Ic.shuffle, "Flow") { Player.deezer("Flow: in riproduzione") { Deezer.play("flow", 0) } }
                Pill(Ic.heart, "Preferiti") { nav.go("dz:" + Deezer.keep(DzItem("favorites", 0, "Brani preferiti"))) }
            } }
            fun part(title: String, l: List<DzItem>?, err: String?, retry: () -> Unit) {
                item(span = wide) { H(title) }
                when {
                    l == null -> item(span = wide) { Wait(err, retry) }
                    l.isEmpty() -> item(span = wide) { Hint("Vuoto") }
                    else -> items(l.size, key = { "${l[it].type}/${l[it].id}/$it" }) { n -> if (Conf.dzGrid) DzCell(l[n], nav) else DzRow(l[n], nav) }
                }
            }
            part("Le tue playlist", pl, e1, again1); part("I tuoi album", al, e2, again2)
        }
    }
}

/** Album, singoli ed EP dal catalogo pubblico di Deezer, dal piu' recente: tipo in "album", quando in "artist". */
private suspend fun releases(id: Long): List<DzItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val r = ArrayList<Pair<String, DzItem>>(); var u = "https://api.deezer.com/artist/$id/albums?limit=100"
    for (n in 1..6) {
        val c = Player.web(java.net.URL(u)); c.connectTimeout = 6000; c.readTimeout = 12000
        val j = try { org.json.JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) } finally { c.disconnect() }
        j.optJSONArray("data").objects().forEach { x ->
            val d = x.str("release_date").takeIf { !it.startsWith("0000") } ?: ""; val t = x.str("record_type")
            val when_ = if (d.length >= 7) "gen feb mar apr mag giu lug ago set ott nov dic".split(' ').getOrElse(d.substring(5, 7).toInt() - 1) { "" } + " " + d.take(4) else ""
            r += d to DzItem("album", x.getLong("id"), x.str("title"), listOf(when (t) { "single" -> "Singolo"; "ep" -> "EP"; "compile" -> "Raccolta"; else -> "Album" }, when_).filter { it.isNotBlank() }.joinToString(" · "), t, x.str("cover_medium").ifBlank { null })
        }
        u = j.str("next"); if (!u.startsWith("https://api.deezer.com/")) break
    }
    r.distinctBy { Triple(it.second.title.lowercase(), it.first, it.second.album) }.sortedByDescending { it.first }.map { it.second }
}

/** Playlist, album, artista o preferiti: riproduci, casuale, in coda, e i brani. */
@Composable
fun DzListScreen(key: String, nav: Nav) {
    val i = remember(key) { Deezer.kept(key) }
    val (l, err, retry) = rememberDz(Deezer.path(i.type, i.id))
    val s = remember(i) { Deezer.song(i) }
    var hold by remember { mutableStateOf(false) }
    var tab by androidx.compose.runtime.saveable.rememberSaveable(key) { mutableIntStateOf(0) }   // artista: piu' ascoltati, uscite, discografia
    var rel by remember(key) { mutableStateOf<List<DzItem>?>(null) }
    var bad by remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key, tab, bad) { if (tab > 0 && rel == null && bad == null) try { rel = releases(i.id) } catch (e: java.io.IOException) { bad = "Catalogo Deezer non raggiungibile" } catch (e: org.json.JSONException) { bad = "Catalogo Deezer non leggibile" } }
    Page({
        Bar(i.title, listOfNotNull(kind(i.type), i.artist.ifBlank { null }, if (i.type == "artist") null else count(l?.size ?: i.tracks)).joinToString(" · "), onBack = { nav.back() }) { PlayAll { hold = true } }
        if (i.type == "artist") Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) { Seg(pal.text) {
            listOf("Più ascoltati", "Ultime uscite", "Discografia").forEachIndexed { n, t -> SegItem(tab == n, null, pal.text, { tab = n }) { Text(t, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) } }
        } }
    }) {
        LazyColumn(state = DzKeep.pos.getOrPut("$key/$tab") { LazyListState() }) {
            if (tab > 0) {
                val x = rel?.let { r -> if (tab == 1) r.take(40) else r.filter { it.album == "album" } }
                if (x == null) item { Wait(bad) { bad = null } } else itemsIndexed(x) { _, a -> DzRow(a, nav) }
            } else if (l == null) item { Wait(err, retry) }
            else if (l.isEmpty()) item { Hint("Nessun brano") }
            else itemsIndexed(l) { _, t -> DzTrack(t, l, true) }
        }
    }
    if (hold) DzActs(i, s) { hold = false }
}

private val TYPES = listOf("track" to "Brani", "album" to "Album", "artist" to "Artisti", "playlist" to "Playlist")

@Composable
fun DzSearchScreen(nav: Nav) {
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // richiesta da fare (testo, tipo): cambia con "cerca" o scegliendo un altro tipo
    var ask by remember { mutableStateOf<Pair<String, String>?>(null) }
    val kb = LocalSoftwareKeyboardController.current
    // appena aperta si scrive subito; tornando a una ricerca gia' fatta la tastiera non serve
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (DzKeep.res == null) focus.requestFocus() }
    fun go(type: String = DzKeep.type) { DzKeep.type = type; val t = DzKeep.q.trim(); if (t.length >= 2) { kb?.hide(); err = null; ask = t to type } }
    LaunchedEffect(ask) {
        val a = ask ?: return@LaunchedEffect
        if (a == DzKeep.done && DzKeep.res != null) return@LaunchedEffect
        busy = true; DzKeep.res = null; DzKeep.pos.remove("dzsearch")
        val (l, e) = Deezer.search(a.first, a.second)
        DzKeep.res = l; DzKeep.done = if (l != null) a else null; err = e; busy = false
        if (e != null) ask = null
    }
    Page({
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Ib(Ic.back, "Indietro") { nav.back() }
            SearchField(DzKeep.q, { DzKeep.q = it }, "Cerca su Deezer", Modifier.weight(1f), focus) { go() }
        }
    }) {
        Column {
            Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) { Seg(pal.text) { TYPES.forEach { (t, n) -> SegItem(DzKeep.type == t, null, pal.text, { go(t) }) { Text(n, color = pal.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold) } } } }
            val r = DzKeep.res?.takeIf { DzKeep.done?.second == DzKeep.type }
            when {
                busy -> Say("Cerco…")
                err != null -> Wait(err) { go() }
                r == null -> Say("Scrivi almeno due lettere e premi cerca")
                r.isEmpty() -> Say("Nessun risultato")
                else -> LazyColumn(state = DzKeep.pos.getOrPut("dzsearch") { LazyListState() }) { itemsIndexed(r) { _, i -> if (i.type == "track") DzTrack(i, listOf(i), true) else DzRow(i, nav) } }
            }
        }
    }
}

/** Brano da mettere in una playlist: la scelta si apre sopra qualunque pagina. */
object DzAdd { var what by mutableStateOf<Pair<Long, String>?>(null) }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DzAddSheet() {
    val (id, title) = DzAdd.what ?: return
    var l by remember { mutableStateOf<List<DzItem>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) { val (a, e) = Deezer.mine(); l = a; err = e }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { DzAdd.what = null }, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = if (pal.dark) Color(0xFF383838) else Color.White) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text("Aggiungi a playlist", color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 20.dp))
            Text(title, color = pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp))
            LazyColumn {
                l?.let { all -> itemsIndexed(all) { _, p ->
                    val s = remember(p) { Deezer.song(p) }
                    ListRow(onClick = { DzAdd.what = null; Player.deezer("Aggiunto a ${p.title}") { Deezer.addTo(p, id) } }) { Thumb(s, 44.dp); Two(p.title, count(p.tracks)) }
                } } ?: item { Text(err ?: "leggo…", color = pal.sub, modifier = Modifier.padding(20.dp)) }
            }
        }
    }
}
