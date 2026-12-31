@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/** Pagina di una sezione: titolo e contenuto; schede e barra del brano le mette App. */
@Composable
fun Page(bar: @Composable () -> Unit, content: @Composable () -> Unit) = Column(Modifier.fillMaxSize()) { bar(); Box(Modifier.weight(1f).fillMaxWidth()) { content() } }

@Composable
fun Say(t: String, more: (@Composable () -> Unit)? = null) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(t, color = pal.sub, fontSize = 15.sp, textAlign = TextAlign.Center); more?.invoke()
}

/** Pulsante in alto a destra che suona tutta la pagina. */
@Composable
fun PlayAll(onClick: () -> Unit) = Row(Modifier.height(42.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Ic.play, null, Modifier.size(15.dp), tint = pal.text); Text("Suona", color = pal.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
}

// ── in riproduzione ───────────────────────────────────────

/** Formato di quello che suona; niente da fermo. */
fun quality(): String? {
    if (Deezer.active) return Deezer.audio
    val p = Player.audio?.split(':') ?: return null
    val khz = p.getOrNull(0)?.toDoubleOrNull()?.let { "%.1f kHz".format(java.util.Locale.ITALY, it / 1000) }
    val bit = p.getOrNull(1)?.let { if (it == "f") "float" else "$it bit" }
    return listOfNotNull(khz, bit, p.getOrNull(2)?.let { "$it can." }).joinToString(" · ")
}

@Composable
fun NowScreen(nav: Nav) {
    val song = Player.song
    val k = song?.let { Art.key(it) }
    LaunchedEffect(song?.file) { song?.let { Art.want(it, large = true) } }
    val img = if (Conf.cover && k != null) Art.big[k] ?: Art.small[k] else null
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    Box(Modifier.fillMaxSize().background(Color(0xFF0D1214))) {
        // sfondo: la copertina sfocata
        if (img != null) Image(img.asImageBitmap(), null, Modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(55.dp) else Modifier), contentScale = ContentScale.Crop, alpha = 0.45f)
        Column(Modifier.fillMaxSize()) {
            StageHead(nav, Color.White)
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), contentAlignment = Alignment.Center) { CoverOrSpectrum(img, song?.let { it.file + it.id }) { sheet = it } }
            // sempre alta uguale, anche da fermo: copertina e spettro non devono cambiare misura
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                Lamp(Color.White, if (PureBit.ora?.perfect == false) Modifier.weight(1.4f, fill = false) else Modifier)
                Spacer(Modifier.width(8.dp))
                Text(if (Player.status.state == "load") "carico…" else quality() ?: "", color = Color(0xFFC4CACC), fontSize = 12.5.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            DzPills(Color.White)
        }
    }
    sheet?.let { w -> OptionsSheet(w) { sheet = null } }
}

// ── coda ──────────────────────────────────────────────────

@Composable
fun QueueScreen(nav: Nav) {
    var list by remember { mutableStateOf<List<Song>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    val dz = Deezer.active || PureBit.ready
    val cur = Player.status.songId
    LaunchedEffect(Player.queueVer) { Player.queue()?.let { list = it } }
    // il brano in corso si porta in vista: subito all'apertura, poi quando cambia, se non si sta scorrendo a mano
    var hand by remember { mutableStateOf(0L) }
    var auto by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress && !auto) hand = android.os.SystemClock.elapsedRealtime() }
    LaunchedEffect(cur, list) {
        val i = list?.indexOfFirst { it.id == cur } ?: return@LaunchedEffect
        if (i < 0) return@LaunchedEffect
        if (first) { first = false; if (Conf.center || i > 2) state.scrollToItem((i - 3).coerceAtLeast(0)); return@LaunchedEffect }
        if (!Conf.center || android.os.SystemClock.elapsedRealtime() - hand < 4000) return@LaunchedEffect
        auto = true
        try { state.animateScrollToItem((i - 3).coerceAtLeast(0)) } finally { auto = false }
    }
    val l = list
    Page({
        Bar("In coda", if (l.isNullOrEmpty()) null else "${l.size} brani" + l.sumOf { it.secs }.let { if (it > 0) " · " + mmss(it.toDouble()) else "" }) {
            if (!dz && !l.isNullOrEmpty()) Box { Ib(Ic.more, "Opzioni della coda") { menu = true }
                Menu(menu, { menu = false }, listOf("Salva come playlist" to { save = true }, "Svuota la coda" to { Dia.ask("Svuotare la coda?", null, "Svuota", true) { Player.clear() } })) }
        }
    }) {
        when {
            Conf.server == null -> Say("Nessun player: aggiungilo a mano o cercalo in rete") { Btn("Aggiungi un player", main = true) { nav.go("servers") } }
            Player.info != null && l.isNullOrEmpty() -> Say(Player.info ?: "")
            l == null -> Say("Carico…")
            l.isEmpty() -> Say("La coda è vuota. Scegli qualcosa da Cartelle, Radio o Deezer.")
            else -> LazyColumn(state = state) {
                items(l, key = { it.id ?: it.file }) { s ->
                    var hold by remember { mutableStateOf(false) }
                    val now = s.id == cur
                    // quello che dice la radio, al posto dell'indirizzo
                    val x = if (now && s.stream) Player.song ?: s else s
                    ListRow(onClick = { s.id?.let(Player::play) }, onHold = { hold = true }) { if (Conf.cover) Thumb(x, 44.dp); Two(x.title, x.sub, bold = now); Secs(s.secs) }
                    if (hold) s.id?.let { id ->
                        val n = s.file.takeIf { it.startsWith("deezer:") }?.substringAfterLast('/')?.toLongOrNull()
                        ActionSheet(x.title, x.sub, { Thumb(x, 52.dp, 8.dp) }, listOf(Act(Icons.Filled.PlayArrow, "Suona adesso", main = true) { Player.play(id) }) + if (n != null) listOf(
                            Act(Ic.shuffle, "Avvia mix", "brani simili, a partire da questo") { Player.deezer("Mix avviato") { Deezer.mix(n) } },
                            Act(Ic.add, "Aggiungi a playlist", "una di quelle create da te") { DzAdd.what = n to s.title },
                        ) else listOf(
                            Act(Icons.Filled.SkipNext, "Suona dopo quello in corso", "si sposta subito dopo") { Player.playNext(id) },
                            Act(Icons.Filled.Delete, "Togli dalla coda", red = true) { Player.remove(id) },
                        ), { hold = false })
                    }
                }
            }
        }
    }
    if (save) {
        var name by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        AlertDialog(onDismissRequest = { save = false }, title = { Text("Salva la coda") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Nome della playlist") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { val n = name.trim(); if (n.isNotEmpty()) scope.launch { if (Player.io { it.cmd("save", n) } != null) Player.say("Playlist “$n” salvata", true) }; save = false }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { save = false }) { Text("Annulla") } })
    }
}

// ── cartelle, playlist, cerca ─────────────────────────────

@Composable
private fun Where(how: Pick?, close: () -> Unit) { how?.let { p -> HowDialog(p.title, p.sub, p.lead, p.txt, { h -> Player.put(p.title, h, p.run) }, close) } }

/** Brani di una cartella o playlist: scegliendo "sostituisci" si suona tutto l'elenco da li'. */
@Composable
private fun SongRow(s: Song, all: List<Song>, txt: HowText, pick: (Pick) -> Unit) {
    val go: () -> Unit = { pick(Pick(s.title, "brano · " + s.sub, { Thumb(s, 52.dp, 8.dp) }, txt) { m, h -> if (h == How.REPLACE && all.size > 1) Cmd.songs(m, all.map { it.file }, all.indexOf(s), h) else Cmd.songs(m, listOf(s.file), 0, h) }) }
    ListRow(onClick = go, onHold = go) { if (Conf.cover) Thumb(s, 44.dp); Two(s.title, s.sub, bold = s.file == Player.song?.file); Secs(s.secs) }
}

/** «Riprendi»: l'ultimo brano dal punto in cui era, o l'ultima radio. Solo con pure-bit. */
@Composable
fun Again(what: String) {
    val t = (if (PureBit.on) PureBit.ora?.again(what) else null) ?: return
    Box(Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp)) { Pill(Ic.play, "Riprendi: $t", main = true) { PureBit.act("Riprende") { PureBit.post("/api/riprendi", "cosa" to what); PureBit.wake() } } }
}

@Composable
fun FilesScreen(path: String, nav: Nav) {
    val dir = path.trim('/')
    var data by remember(dir) { mutableStateOf<Triple<List<Entry>, List<Entry>, List<Song>>?>(null) }
    var fail by remember(dir) { mutableStateOf(false) }
    var how by remember { mutableStateOf<Pick?>(null) }
    LaunchedEffect(dir, Player.info == null) {
        val r = Player.big { m -> (if (dir.isEmpty()) m.cmd("lsinfo") else m.cmd("lsinfo", dir)).let { x -> Triple(Parse.dirs(x).filter { it.path != "RADIO" }, if (dir.isEmpty()) emptyList() else Parse.playlists(x), Parse.songs(x)) } }
        if (r == null) fail = Player.info == null else { data = r; fail = false; Art.soon(r.first.map { it.path }, r.third) }
    }
    val d = data
    val here = dir.substringAfterLast('/')
    Page({ Bar(here.ifEmpty { "Cartelle" }, if (dir.contains('/')) dir.substringBeforeLast('/').replace("/", " / ") else null, onBack = if (dir.isEmpty()) null else ({ nav.back() })) {
        if (dir.isNotEmpty()) PlayAll { how = Pick(here, "cartella", { DirThumb(dir, 52.dp) }, FOLDER_TXT) { m, h -> Cmd.folder(m, dir, h) } }
    }; if (dir.isEmpty()) Again("musica") }) {
        when {
            fail -> Say("Cartella non disponibile")
            d == null -> Say(Player.info ?: "Carico…")
            d.first.isEmpty() && d.second.isEmpty() && d.third.isEmpty() -> Say(if (dir.isEmpty()) "La libreria è vuota." + if (PureBit.on) " In Impostazioni, Sorgenti, collega il NAS e premi «Aggiorna libreria»." else "" else "Cartella vuota")
            else -> LazyColumn {
                items(d.first, key = { "d" + it.path }) { e ->
                    ListRow(onClick = { nav.go("files:" + e.path) }, onHold = { how = Pick(e.name, "cartella", { DirThumb(e.path, 52.dp) }, FOLDER_TXT) { m, h -> Cmd.folder(m, e.path, h) } }) { DirThumb(e.path, 44.dp); Two(e.name, null) }
                }
                items(d.second, key = { "l" + it.path }) { e -> ListItem(e, "Playlist", null) { how = it } }
                items(d.third, key = { "f" + it.file }) { s -> SongRow(s, d.third, SONG_IN_DIR_TXT) { how = it } }
            }
        }
    }
    Where(how) { how = null }
}

@Composable
private fun ListItem(e: Entry, sub: String?, open: (() -> Unit)?, pick: (Pick) -> Unit) {
    val go: () -> Unit = { pick(Pick(e.name, "playlist", { ListIcon(52.dp) }, HowText("la coda diventa questa playlist", "prima dei brani in coda", "dopo l'ultimo brano")) { m, h -> Cmd.playlist(m, e.path, h) }) }
    ListRow(onClick = open ?: go, onHold = go) { ListIcon(44.dp); Two(e.name, sub) }
}
@Composable
private fun ListIcon(size: androidx.compose.ui.unit.Dp, icon: androidx.compose.ui.graphics.vector.ImageVector = Ic.list) = Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(pal.btn), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.45f), tint = pal.sub) }

/** Le playlist salvate su MPD. */
@Composable
fun ListsScreen(nav: Nav) {
    var l by remember { mutableStateOf<List<Entry>?>(null) }
    var how by remember { mutableStateOf<Pick?>(null) }
    LaunchedEffect(Player.info == null) { l = Player.big { Parse.playlists(it.cmd("listplaylists")) } ?: l }
    Page({ Bar("Playlist") }) {
        val x = l
        if (x == null) Say(Player.info ?: "Carico…") else if (x.isEmpty()) Say("Nessuna playlist salvata")
        else LazyColumn { items(x, key = { it.path }) { e -> ListItem(e, null, { nav.go("list:" + e.path) }) { how = it } } }
    }
    Where(how) { how = null }
}

@Composable
fun ListScreen(path: String, nav: Nav) {
    var l by remember(path) { mutableStateOf<List<Song>?>(null) }
    var how by remember { mutableStateOf<Pick?>(null) }
    LaunchedEffect(path, Player.info == null) { l = Player.big { Parse.songs(it.cmd("listplaylistinfo", path)) } ?: l }
    Page({ Bar(path, "Playlist", onBack = { nav.back() }) { PlayAll { how = Pick(path, "playlist", { ListIcon(52.dp) }, HowText("la coda diventa questa playlist", "prima dei brani in coda", "dopo l'ultimo brano")) { m, h -> Cmd.playlist(m, path, h) } } } }) {
        val x = l
        if (x == null) Say(Player.info ?: "Carico…") else if (x.isEmpty()) Say("Playlist vuota")
        else LazyColumn { itemsIndexed(x) { _, s -> SongRow(s, x, HowText("la playlist, da questo brano", "solo questo brano, prima della coda", "solo questo brano, dopo l'ultimo")) { how = it } } }
    }
    Where(how) { how = null }
}

/** Campo di ricerca come quello del web. */
@Composable
fun SearchField(q: String, set: (String) -> Unit, hint: String, m: Modifier = Modifier, focus: androidx.compose.ui.focus.FocusRequester? = null, go: () -> Unit) =
    androidx.compose.foundation.text.BasicTextField(q, set, m.height(42.dp).then(if (focus != null) Modifier.focusRequester(focus) else Modifier), singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = pal.text, fontSize = 16.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(pal.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
        decorationBox = { inner -> Row(Modifier.clip(RoundedCornerShape(6.dp)).background(pal.btn).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.search, null, Modifier.size(16.dp), tint = pal.sub)
            Box(Modifier.weight(1f).padding(start = 10.dp)) { if (q.isEmpty()) Text(hint, color = pal.sub, fontSize = 16.sp, maxLines = 1); inner() }
            if (q.isNotEmpty()) Ib(Ic.close, "Cancella", pal.sub, size = 34.dp, big = 14.dp) { set("") }
        } })

@Composable
fun SearchScreen(nav: Nav) {
    var q by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var res by remember { mutableStateOf<List<Song>?>(null) }
    var how by remember { mutableStateOf<Pick?>(null) }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // si cerca mentre si scrive; tornando qui da un'altra pagina si ritrova la ricerca
    LaunchedEffect(q) {
        val t = q.trim(); if (t.length < 2) { res = null; return@LaunchedEffect }
        delay(400)
        res = Player.big { m -> Parse.songs(try { m.cmd("search", "any", t, "window", "0:300") } catch (e: MpdError) { m.cmd("search", "any", t) }).take(300) } ?: emptyList()
    }
    Page({ Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) { SearchField(q, { q = it }, "Cerca nella tua musica", Modifier.weight(1f)) { kb?.hide() } } }) {
        val r = res
        when {
            r == null -> Say(if (q.trim().length < 2) "Titolo, artista o album: bastano due lettere" else "Cerco…")
            r.isEmpty() -> Say("Nessun risultato")
            else -> LazyColumn { items(r, key = { it.file }) { s -> SongRow(s, listOf(s), SONG_TXT) { how = it } } }
        }
    }
    Where(how) { how = null }
}

// ── impostazioni ──────────────────────────────────────────

@Composable
fun SetRow(title: String, value: String? = null, sub: String? = null, onClick: () -> Unit) = CRow(title, sub, value, onClick = onClick)

@Composable
fun ServersScreen(nav: Nav) = Page({ Bar("Player", onBack = { nav.back() }) { BarIcon(Ic.add, "Aggiungi") { nav.go("server:") } } }) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (Conf.servers.isEmpty()) Say("Nessun player: aggiungilo a mano o cercalo in rete")
        else Card { Conf.servers.forEach { s ->
            val use = { if (s.id != Conf.server?.id) { Conf.use(s.id); Player.restart() } }
            CRow(s.label, "${s.host}:${s.port}", onClick = use) { RadioButton(s.id == Conf.server?.id, use); Btn("Modifica") { nav.go("server:" + s.id) } }
        } }
        Card { SetRow("Cerca player in rete", sub = "sul Wi-Fi del telefono") { nav.go("scan") }; SetRow("Aggiungi a mano") { nav.go("server:") } }
    }
}

@Composable
fun ServerScreen(id: String, nav: Nav, host0: String = "") {
    val ctx = LocalContext.current
    val old = Conf.servers.firstOrNull { it.id == id }
    var name by remember { mutableStateOf(old?.name ?: "") }
    var host by remember { mutableStateOf(old?.host ?: host0) }
    var port by remember { mutableStateOf((old?.port ?: 6600).toString()) }
    var pass by remember { mutableStateOf(old?.pass ?: "") }
    var dz by remember { mutableStateOf(old?.deezer ?: true) }
    var dzPort by remember { mutableStateOf((old?.dzPort ?: 6611).toString()) }
    // prova del ponte Deezer mentre si scrive: null = non ancora provato
    var probe by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    LaunchedEffect(host, dz, dzPort) {
        probe = null
        val n = dzPort.toIntOrNull()
        if (!dz || host.isBlank() || n == null) return@LaunchedEffect
        delay(600)
        probe = try { val s = DzApi(withContext(Dispatchers.IO) { Net.find(ctx, host).hostAddress } ?: host, n) { Net.http(ctx, it, Deezer.misses) }.status(null, 0); true to if (s.state == "offline") "risponde, ma Deezer è spento sul player" else "risponde" }
            catch (e: DzError) { false to (e.message ?: "errore") } catch (e: java.io.IOException) { false to "non risponde: ${Deezer.why(e)}. La sezione Deezer non compare" }
    }
    Page({ Bar(if (old == null) "Nuovo player" else old.label, onBack = { nav.back() }) }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nome (es. Salotto)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(host, { host = it.trim() }, label = { Text("Indirizzo") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Porta") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(pass, { pass = it }, label = { Text("Password (se c'è)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { dz = !dz }) {
                Column(Modifier.weight(1f)) { Text("Deezer", color = pal.text, fontSize = 16.sp); Text("servizio deezer-ponte sul player", color = pal.sub, fontSize = 13.sp) }
                Switch(dz, { dz = it })
            }
            if (dz) {
                OutlinedTextField(dzPort, { dzPort = it.filter(Char::isDigit).take(5) }, label = { Text("Porta Deezer") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                probe?.let { (ok, t) -> Text((if (ok) "✓ " else "") + t, color = if (ok) Color(0xFF1D9E75) else pal.sub, fontSize = 13.sp) }
                if (old?.id != null && old.id == Conf.server?.id && Deezer.log.isNotEmpty()) Text("Ultimi problemi con Deezer:\n" + Deezer.log.joinToString("\n"), color = pal.sub, fontSize = 12.sp)
            }
            Button(onClick = {
                if (host.isBlank()) return@Button
                Conf.save(Server(old?.id ?: ("s" + System.currentTimeMillis().toString(36)), name.trim(), host, port.toIntOrNull() ?: 6600, pass, dz, dzPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: 6611))
                Player.restart(); nav.back(); if (old == null) nav.go("queue")
            }, modifier = Modifier.fillMaxWidth()) { Text("Salva e usa") }
            if (old != null) TextButton(onClick = { Conf.delete(old.id); Player.restart(); nav.back() }, modifier = Modifier.fillMaxWidth()) { Text("Elimina", color = Color(0xFFD9534F)) }
        }
    }
}

/** Cerca i player provando la porta 6600 su tutti gli indirizzi del Wi-Fi del telefono. */
@Composable
fun ScanScreen(nav: Nav) {
    val ctx = LocalContext.current
    val found = remember { mutableStateListOf<String>() }
    var prog by remember { mutableIntStateOf(0) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val me = cm.getLinkProperties(Net.home(ctx))?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
            if (me == null) { err = "collegati al Wi-Fi di casa e riprova"; return@withContext }
            val base = me.hostAddress!!.substringBeforeLast('.')
            val gate = Semaphore(40)
            kotlinx.coroutines.coroutineScope {
                (1..254).map { i -> async { gate.withPermit {
                    val h = "$base.$i"
                    try { (Net.home(ctx)?.socketFactory?.createSocket() ?: Socket()).use { s -> s.connect(InetSocketAddress(h, 6600), 400); s.soTimeout = 800; val l = s.getInputStream().bufferedReader().readLine() ?: ""; if (l.startsWith("OK MPD")) withContext(Dispatchers.Main) { found += h } } } catch (e: Exception) { }
                    withContext(Dispatchers.Main) { prog++ }
                } } }.awaitAll()
            }
        }
    }
    Page({ Bar("Cerca player", sub = if (prog < 254 && err == null) "controllo ${prog * 100 / 254}%" else "${found.size} trovati", onBack = { nav.back() }) }) {
        Column {
            err?.let { Text(it, color = pal.sub, modifier = Modifier.padding(20.dp)) }
            if (found.isNotEmpty()) Card { found.forEach { h -> SetRow(h, sub = "MPD sulla porta 6600") { nav.go("newserver:$h") } } }
        }
    }
}

/** Uscite di MPD, per i player che non sono pure-bit. */
@Composable
fun Outputs() {
    var outs by remember { mutableStateOf<List<Parse.Output>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Player.queueVer) { outs = Player.io { Parse.outputs(it.cmd("outputs")) } }
    val l = outs ?: return Hint(Player.info ?: "Carico…")
    Card { l.forEach { o -> CSwitch(o.name, if (o.on) "attiva" else "spenta", o.on) { scope.launch { Player.io { it.cmd(if (o.on) "disableoutput" else "enableoutput", o.id) }; outs = Player.io { Parse.outputs(it.cmd("outputs")) } } } } }
}

/** Scelta in sospeso per il pannello "dove va la musica". */
class Pick(val title: String, val sub: String?, val lead: @Composable () -> Unit, val txt: HowText, val run: (Mpd, How) -> Int)

/** Registro dell'app MPD dell'orologio: arriva come messaggio "/mpd/diag". */
@Composable
fun WatchLogScreen(nav: Nav) {
    val ctx = LocalContext.current
    var txt by remember { mutableStateOf("chiedo all'orologio…") }
    fun ask(clear: Boolean) {
        com.google.android.gms.wearable.Wearable.getNodeClient(ctx).connectedNodes.addOnSuccessListener { l ->
            if (l.isEmpty()) txt = "nessun orologio collegato"
            l.forEach { n -> com.google.android.gms.wearable.Wearable.getMessageClient(ctx).sendMessage(n.id, if (clear) "/mpd/diag/clear" else "/mpd/diag/get", ByteArray(0)) }
        }.addOnFailureListener { txt = "orologio non raggiungibile" }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val mc = com.google.android.gms.wearable.Wearable.getMessageClient(ctx)
        val ls = com.google.android.gms.wearable.MessageClient.OnMessageReceivedListener { e -> if (e.path == "/mpd/diag") txt = String(e.data) }
        mc.addListener(ls); ask(false)
        onDispose { mc.removeListener(ls) }
    }
    Page({ Bar("Registro orologio", onBack = { nav.back() }) {
        BarIcon(Ic.refresh, "Aggiorna") { txt = "chiedo all'orologio…"; ask(false) }
        BarIcon(Icons.Filled.Delete, "Cancella") { ask(true) }
    } }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            val here = remember(txt) { Tunnel.lines(ctx) }
            if (here.isNotEmpty()) Text("SUL TELEFONO\n" + here.take(20).joinToString("\n") + "\n\nSULL'OROLOGIO", color = pal.text, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            Text(txt, color = pal.text, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
    }
}

/** Domanda di Android: lavorare anche a schermo spento, per far passare l'orologio. */
@android.annotation.SuppressLint("BatteryLife")
fun askFree(a: Activity) {
    try { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + a.packageName))) } catch (e: Exception) { }
}
