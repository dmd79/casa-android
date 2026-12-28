package me.synology.davidevinavil.mpd

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
    LaunchedEffect(path, Deezer.listVer) { if (Deezer.listVer != ver && (path == "/my/playlists" || path.startsWith("/playlist/"))) Deezer.list(path).first?.let { l = it } }
    return Triple(l, err, { err = null; again++ })
}

@Composable
private fun Wait(err: String?, retry: () -> Unit) = Column(Modifier.padding(20.dp)) {
    Text(err ?: "leggo…", color = pal.sub)
    if (err != null) TextButton(onClick = retry) { Text("Riprova") }
}

/** Playlist, album o artista: tocco apre, tenendo premuto riproduci / casuale / in coda. */
@Composable
private fun DzRow(i: DzItem, nav: Nav) {
    var hold by remember { mutableStateOf(false) }
    val s = remember(i) { Deezer.song(i) }
    ListRow(onClick = { nav.go("dz:" + Deezer.keep(i)) }, onHold = { hold = true }) {
        Spacer(Modifier.width(10.dp)); Thumb(s, 44.dp); Two(i.title, listOfNotNull(i.artist.ifBlank { null }, count(i.tracks)).joinToString(" · ").ifBlank { null })
    }
    if (hold) ActionSheet(i.title, kind(i.type), { Thumb(s, 52.dp, 8.dp) }, listOf(
        Act(Icons.Filled.PlayArrow, "Riproduci", "al posto della coda di Deezer", main = true) { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id) } },
        Act(Icons.Filled.Shuffle, "Casuale") { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id, true) } },
        Act(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in coda", "in fondo alla coda di Deezer") { Player.deezer("${i.title}: in coda") { Deezer.add(i.type, i.id) } },
    ), { hold = false })
}

/** Brano: tocco chiede se suonarlo (con quelli dopo) o metterlo in coda. */
@Composable
private fun DzTrack(t: DzItem, all: List<DzItem>, cover: Boolean) {
    var ask by remember { mutableStateOf(false) }
    val s = remember(t) { Deezer.song(t) }
    val now = Deezer.track == t.id
    val tap: () -> Unit = { if (t.available) ask = true else Player.say("brano non disponibile su Deezer") }
    ListRow(onClick = tap, onHold = tap, bar = if (now) pal.now else null) {
        if (cover) { Spacer(Modifier.width(10.dp)); Thumb(s, 44.dp) }
        Two(if (t.available) t.title else t.title + " (non disponibile)", s.sub, bold = now)
        if (t.secs > 0) Text(mmss(t.secs.toDouble()), color = pal.sub, fontSize = 13.sp, modifier = Modifier.padding(end = 14.dp))
    }
    if (ask) ActionSheet(t.title, s.sub, { Thumb(s, 52.dp, 8.dp) }, listOf(
        Act(Icons.Filled.PlayArrow, "Riproduci", if (all.size > 1) "da qui in poi, con tutto l'elenco" else "al posto della coda di Deezer", main = true) { Player.deezer("${t.title}: in riproduzione") { Deezer.playFrom(all, t) } },
        Act(Icons.Filled.AutoAwesome, "Avvia mix", "brani simili, a partire da questo") { Player.deezer("Mix da ${t.title}") { Deezer.mix(t.id) } },
        Act(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in coda", "in fondo alla coda di Deezer") { Player.deezer("${t.title}: in coda") { Deezer.add("track", t.id) } },
        Act(Icons.Filled.LibraryAdd, "Aggiungi a playlist", "una di quelle create da te") { DzAdd.what = t.id to t.title },
    ), { ask = false })
}

@Composable
private fun Entry(icon: ImageVector, bg: Color, fg: Color, title: String, sub: String?, onClick: () -> Unit) = ListRow(onClick = onClick) {
    Spacer(Modifier.width(10.dp))
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) { Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp)) }
    Two(title, sub)
}

/** Sezione Deezer: Flow, preferiti, album e le proprie playlist. */
@Composable
fun DeezerScreen(nav: Nav) = Page({ Bar("Deezer", sub = Conf.server?.label, onBack = { nav.back() }) { BarIcon(Icons.Filled.Search, "Cerca su Deezer") { nav.go("dzsearch") } } }, nav) {
    val (l, err, retry) = rememberDz("/my/playlists")
    LazyColumn(state = DzKeep.pos.getOrPut("dz") { LazyListState() }) {
        if (!Deezer.shown || Deezer.offline) item { Text(if (Deezer.offline) "Deezer è spento sul player" else "Deezer non risponde", color = Color(0xFFD9534F), modifier = Modifier.padding(20.dp)) }
        Deezer.toResume?.let { r -> item { Entry(Icons.Filled.PlayArrow, Color(0xFF0F6E56), Color.White, "Riprendi", r) { Player.deezer("Deezer: riprende") { Deezer.cmd("resume") } } } }
        item { Entry(Icons.Filled.GraphicEq, Color(0xFF534AB7), Color.White, "Flow", "musica scelta per te: tocca per ascoltarla") { Player.deezer("Flow: in riproduzione") { Deezer.play("flow", 0) } } }
        item { Entry(Icons.Filled.Favorite, Color(0xFFFBEAF0), Color(0xFF993556), "Brani preferiti", null) { nav.go("dz:" + Deezer.keep(DzItem("favorites", 0, "Brani preferiti"))) } }
        item { Entry(Icons.Filled.Album, Color(0xFFE6F1FB), Color(0xFF185FA5), "Album", null) { nav.go("dzalbums") } }
        item { Text("Le mie playlist", color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp)) }
        when {
            l == null -> item { Wait(err, retry) }
            l.isEmpty() -> item { Text("nessuna playlist", color = pal.sub, modifier = Modifier.padding(20.dp)) }
            else -> itemsIndexed(l) { _, i -> DzRow(i, nav) }
        }
    }
}

@Composable
fun DzAlbumsScreen(nav: Nav) = Page({ Bar("Album", sub = "Deezer", onBack = { nav.back() }) }, nav) {
    val (l, err, retry) = rememberDz("/my/albums")
    if (l == null) Wait(err, retry)
    else if (l.isEmpty()) Text("nessun album salvato", color = pal.sub, modifier = Modifier.padding(20.dp))
    else LazyColumn(state = DzKeep.pos.getOrPut("dzalbums") { LazyListState() }) { itemsIndexed(l) { _, i -> DzRow(i, nav) } }
}

/** Playlist, album, artista o preferiti: riproduci, casuale, in coda, e i brani. */
@Composable
fun DzListScreen(key: String, nav: Nav) {
    val i = remember(key) { Deezer.kept(key) }
    val (l, err, retry) = rememberDz(Deezer.path(i.type, i.id))
    val s = remember(i) { Deezer.song(i) }
    Page({ Bar(kind(i.type), sub = "Deezer", onBack = { nav.back() }) }, nav) {
        LazyColumn(state = DzKeep.pos.getOrPut(key) { LazyListState() }) {
            item {
                Column(Modifier.background(pal.head)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (i.type == "favorites") Box(Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFFBEAF0)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Favorite, null, tint = Color(0xFF993556), modifier = Modifier.size(38.dp)) }
                        else Thumb(s, 76.dp, 10.dp)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(i.title, color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(i.artist.ifBlank { null }, count(l?.size ?: i.tracks)).joinToString(" · "), color = pal.sub, fontSize = 14.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        @Composable fun Key(icon: ImageVector, t: String, main: Boolean, f: () -> Unit) = Row(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(if (main) pal.accent else pal.mini).clickable(onClick = f).padding(vertical = 11.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            val c = if (main) (if (pal.dark) Color(0xFF0E2140) else Color.White) else pal.text
                            Icon(icon, null, tint = c, modifier = Modifier.size(19.dp)); Text(" $t", color = c, fontSize = 14.sp, maxLines = 1)
                        }
                        Key(Icons.Filled.PlayArrow, "Riproduci", true) { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id) } }
                        Key(Icons.Filled.Shuffle, "Casuale", false) { Player.deezer("${i.title}: in riproduzione") { Deezer.play(i.type, i.id, true) } }
                        Key(Icons.AutoMirrored.Filled.PlaylistAdd, "In coda", false) { Player.deezer("${i.title}: in coda") { Deezer.add(i.type, i.id) } }
                    }
                }
                HorizontalDivider(color = pal.line)
            }
            if (l == null) item { Wait(err, retry) }
            else if (l.isEmpty()) item { Text("nessun brano", color = pal.sub, modifier = Modifier.padding(20.dp)) }
            else itemsIndexed(l) { _, t -> DzTrack(t, l, i.type != "album") }
        }
    }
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
        Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = pal.onBar) }
            OutlinedTextField(DzKeep.q, { DzKeep.q = it }, singleLine = true, placeholder = { Text("cerca su Deezer…", color = pal.onBar2) }, modifier = Modifier.weight(1f).focusRequester(focus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedTextColor = pal.onBar, unfocusedTextColor = pal.onBar, focusedBorderColor = pal.onBar2, unfocusedBorderColor = pal.onBar2, cursorColor = pal.onBar))
            BarIcon(Icons.Filled.Search, "Cerca") { go() }
        }
    }, nav) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TYPES.forEach { (t, n) -> FilterChip(DzKeep.type == t, { go(t) }, { Text(n) }) }
            }
            HorizontalDivider(color = pal.line)
            val r = DzKeep.res?.takeIf { DzKeep.done?.second == DzKeep.type }
            when {
                busy -> Text("cerco…", color = pal.sub, modifier = Modifier.padding(20.dp))
                err != null -> Wait(err) { go() }
                r == null -> Text("scrivi almeno 2 lettere e premi cerca", color = pal.sub, modifier = Modifier.padding(20.dp))
                r.isEmpty() -> Text("nessun risultato", color = pal.sub, modifier = Modifier.padding(20.dp))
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
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = { DzAdd.what = null }, containerColor = if (pal.dark) Color(0xFF1F2329) else Color(0xFFF3F5FA)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text("Aggiungi a playlist", color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 20.dp))
            Text(title, color = pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp))
            LazyColumn {
                l?.let { all -> itemsIndexed(all) { _, p ->
                    val s = remember(p) { Deezer.song(p) }
                    ListRow(onClick = { DzAdd.what = null; Player.deezer("aggiunto a ${p.title}") { Deezer.addTo(p, id) } }) { Spacer(Modifier.width(10.dp)); Thumb(s, 44.dp); Two(p.title, count(p.tracks)) }
                } } ?: item { Text(err ?: "leggo…", color = pal.sub, modifier = Modifier.padding(20.dp)) }
            }
        }
    }
}
