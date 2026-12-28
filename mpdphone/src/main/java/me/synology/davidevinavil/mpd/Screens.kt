@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Lyrics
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

/** Pagina con barra in alto, contenuto e (se serve) la barra dei comandi in basso. */
@Composable
fun Page(bar: @Composable () -> Unit, nav: Nav, mini: Boolean = true, content: @Composable () -> Unit) {
    var tune by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(pal.bg)) {
        bar()
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        Player.note?.let { Text(it, color = pal.text, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().background(pal.head).padding(8.dp)) }
        if (mini) Box(Modifier.navigationBarsPadding()) { MiniBar(onOpen = { nav.go("now") }, onTune = { tune = true }) }
        else Spacer(Modifier.navigationBarsPadding())
    }
    if (tune) TuneDialog { tune = false }
}

/** Titolo della barra: il player, toccandolo si sceglie un altro. */
@Composable
fun PlayerTitle(nav: Nav, back: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        Bar(Conf.server?.label ?: "MPD", onBack = if (back) ({ nav.back() }) else null, onTitle = { open = true }) {
            BarIcon(Icons.Filled.Search, "Cerca") { nav.go("search") }
            BarIcon(Icons.Filled.Settings, "Impostazioni") { nav.go("settings") }
        }
        Menu(open, { open = false }, Conf.servers.map { s -> (if (s.id == Conf.server?.id) "✓ " else "") + s.label to { if (s.id != Conf.server?.id) { Conf.use(s.id); Player.restart() } } } +
            listOf("Gestisci player…" to { nav.go("servers") }))
    }
}

// ── home ──────────────────────────────────────────────────

@Composable
fun HomeScreen(nav: Nav) = Page({ PlayerTitle(nav, false) }, nav) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
        val s = Conf.server
        CardBox {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Speaker, null, Modifier.size(44.dp), tint = pal.accent)
                Spacer(Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (Player.info != null) {
                        Text(Player.info ?: "", color = if (Player.failed) Color(0xFFD9534F) else pal.text, fontSize = 15.sp)
                        if (s == null) Button(onClick = { nav.go("servers") }) { Text("Aggiungi un player") }
                    } else {
                        @Composable fun kv(k: String, v: String) = Row { Text(k, color = pal.sub, fontSize = 15.sp, modifier = Modifier.width(110.dp)); Text(v, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                        kv("Protocollo", Player.stats.version)
                        kv("Indirizzo", "${s?.host}:${s?.port}")
                        kv("Brani", "%,d".format(java.util.Locale.ITALY, Player.stats.songs))
                        val h = Player.stats.playtime / 3600
                        kv("Durata", if (h >= 24) "${h / 24} giorni ${h % 24} ore" else "$h ore")
                    }
                }
            }
        }
        CardBox(onClick = { nav.go("now") }) {
            Column {
                DeezerTag()
                val song = Player.song
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(song?.title ?: "niente in riproduzione", color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (song != null) Text(song.sub, color = pal.sub, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (song != null) Thumb(song, 64.dp, 10.dp)
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = pal.line)
                var tune by remember { mutableStateOf(false) }
                Controls(pal.text) { tune = true }
                if (tune) TuneDialog { tune = false }
            }
        }
        @Composable fun big(t: String, i: androidx.compose.ui.graphics.vector.ImageVector, go: String) =
            CardBox(onClick = { nav.go(go) }) { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Icon(i, null, tint = pal.accent, modifier = Modifier.size(30.dp)); Text(t, color = pal.text, fontSize = 15.sp) } }
        big("Coda", Icons.AutoMirrored.Filled.QueueMusic, "queue")
        if (Deezer.shown) big("Deezer", Icons.Filled.GraphicEq, "dz")
        big("Cartelle", Icons.Filled.Folder, "files:")
        big("Cerca", Icons.Filled.Search, "search")
        big("Impostazioni", Icons.Filled.Settings, "settings")
    }
}

// ── in riproduzione ───────────────────────────────────────

@Composable
fun NowScreen(nav: Nav) {
    val song = Player.song
    val st = Player.status
    val k = song?.let { Art.key(it.file) }
    LaunchedEffect(song?.file) { song?.let { Art.want(it, large = true) } }
    val img = if (Conf.cover && k != null) Art.big[k] ?: Art.small[k] else null
    var tune by remember { mutableStateOf(false) }
    var pos by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(st, dragging) { while (!dragging) { pos = Player.now().toFloat(); delay(500) } }
    val fg = Color(0xFFEEEEEE)
    Box(Modifier.fillMaxSize().background(Color(0xFF1E1A1B))) {
        // sfondo: la copertina sfocata
        if (img != null) Image(img.asImageBitmap(), null, Modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(40.dp) else Modifier), contentScale = ContentScale.Crop, alpha = 0.45f)
        Column(Modifier.fillMaxSize()) {
            Bar(Conf.server?.label ?: "MPD", onBack = { nav.back() }, bg = Color.Transparent, fg = fg) {
                BarIcon(Icons.AutoMirrored.Filled.QueueMusic, "Coda", fg) { nav.go("queue") }
                if (song != null) BarIcon(Icons.Filled.Lyrics, "Testo", fg) { nav.go("lyrics") }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                // un tocco: copertina, spettro, tutti e due, sovrapposti; tenendo premuto le opzioni dello spettro
                val hold = androidx.compose.ui.platform.LocalHapticFeedback.current
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Color(0x33000000))
                    .combinedClickable(onClickLabel = "Copertina o spettro", onClick = { Conf.spMode(Conf.spMode.next()) },
                        onLongClick = { hold.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); nav.go("spectrum") }),
                    contentAlignment = Alignment.Center) { CoverOrSpectrum(img) }
            }
            Column(Modifier.fillMaxWidth().background(Color(0x55000000)).padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeezerTag()
                    if (st.state == "load") Text("carico…", color = Color(0xFFB9B2B4), fontSize = 14.sp)
                    else if (st.pos >= 0) Text("Brano ${st.pos + 1} di ${st.len}", color = Color(0xFFB9B2B4), fontSize = 14.sp)
                }
                Text(song?.sub ?: "", color = Color(0xFFCFC8CA), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song?.title ?: (Player.info ?: "fermo"), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Player.prev() }) { Icon(Icons.Filled.SkipPrevious, "Precedente", tint = fg, modifier = Modifier.size(40.dp)) }
                    IconButton(onClick = { Player.seekBy(-Conf.seek) }) { Icon(Icons.Filled.FastRewind, "Indietro di ${Conf.seek} secondi", tint = fg) }
                    // tenendo premuto (se scelto in Impostazioni): stop, con vibrazione e l'icona per un attimo
                    val hap = androidx.compose.ui.platform.LocalHapticFeedback.current
                    var held by remember { mutableStateOf(false) }
                    LaunchedEffect(held) { if (held) { delay(900); held = false } }
                    Box(Modifier.size(72.dp).clip(CircleShape).background(if (held) Color(0x47FFFFFF) else Color(0x22FFFFFF))
                        .combinedClickable(onClick = { Player.toggle() },
                            onLongClick = if (Conf.stopHold) ({ hap.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); held = true; Player.stopPlay() }) else null),
                        contentAlignment = Alignment.Center) {
                        Icon(if (held) Icons.Filled.Stop else if (st.going) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play o pausa", tint = fg, modifier = Modifier.size(44.dp))
                    }
                    IconButton(onClick = { Player.seekBy(Conf.seek) }) { Icon(Icons.Filled.FastForward, "Avanti di ${Conf.seek} secondi", tint = fg) }
                    IconButton(onClick = { Player.next() }) { Icon(Icons.Filled.SkipNext, "Successivo", tint = fg, modifier = Modifier.size(40.dp)) }
                }
                if (Deezer.active) Deezer.audio?.let { Text(it, color = Color(0xFFBDB6B8), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
                else Player.audio?.let { a ->
                    val p = a.split(':')
                    val khz = p.getOrNull(0)?.toDoubleOrNull()?.let { "%.1f kHz".format(java.util.Locale.ITALY, it / 1000) }
                    val bit = p.getOrNull(1)?.let { if (it == "f") "float" else "$it bit" }
                    val ch = p.getOrNull(2)?.let { "$it can." }
                    Text(listOfNotNull(khz, bit, ch).joinToString(" · "), color = Color(0xFFBDB6B8), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (Conf.stopKey) IconButton(onClick = { Player.stopPlay() }) { Icon(Icons.Filled.Stop, "Stop", tint = fg) }
                    Text(mmss(pos.toDouble()), color = Color(0xFFBDB6B8), fontSize = 13.sp)
                    Slider(pos, { dragging = true; pos = it }, onValueChangeFinished = { Player.seekTo(pos.toDouble()); dragging = false },
                        valueRange = 0f..(st.duration.toFloat().coerceAtLeast(1f)), modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x55FFFFFF)))
                    Text("−" + mmss((st.duration - pos).coerceAtLeast(0.0)), color = Color(0xFFBDB6B8), fontSize = 13.sp)
                    IconButton(onClick = { tune = true }) { Icon(Icons.Filled.Tune, "Volume e opzioni", tint = fg) }
                }
            }
        }
    }
    if (tune) TuneDialog { tune = false }
}

// ── coda ──────────────────────────────────────────────────

@Composable
fun QueueScreen(nav: Nav) {
    var list by remember { mutableStateOf<List<Song>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    LaunchedEffect(Player.queueVer) {
        val l = Player.queue()
        val first = list == null
        list = l ?: list
        if (first && l != null) { val i = l.indexOfFirst { it.id == Player.status.songId }; if (i > 2) state.scrollToItem(i - 2) }
    }
    Page({
        Box {
            Bar("Coda", onBack = { nav.back() }) { DeezerTag(); if (!Deezer.active) BarIcon(Icons.Filled.MoreVert, "Altro") { menu = true } else Spacer(Modifier.width(14.dp)) }
            Menu(menu, { menu = false }, listOf("Salva come playlist" to { save = true }, "Svuota la coda" to { Player.clear() }))
        }
    }, nav) {
        val l = list
        Column {
            if (l != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                Icon(Icons.Filled.MusicNote, null, tint = pal.sub, modifier = Modifier.size(18.dp)); Text(" ${l.size}", color = pal.sub, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Icon(Icons.Filled.Schedule, null, tint = pal.sub, modifier = Modifier.size(18.dp)); Text(" " + mmss(l.sumOf { it.secs }.toDouble()), color = pal.sub, fontSize = 14.sp)
            }
            HorizontalDivider(color = pal.line)
            when {
                l == null -> Text(Player.info ?: "leggo…", color = pal.sub, modifier = Modifier.padding(20.dp))
                l.isEmpty() -> Text("la coda è vuota", color = pal.sub, modifier = Modifier.padding(20.dp))
                else -> LazyColumn(state = state) {
                    items(l, key = { it.id ?: it.file }) { s ->
                        val now = s.id == Player.status.songId
                        var hold by remember { mutableStateOf(false) }
                        Box {
                            ListRow(onClick = { s.id?.let(Player::play) }, onHold = { hold = true }, bar = if (now) pal.now else null) {
                                Two(s.title, s.sub, bold = now)
                                Box(contentAlignment = Alignment.Center) {
                                    Thumb(s, 64.dp, 0.dp)
                                    if (now) Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                                        Icon(if (Player.status.going) Icons.Filled.PlayArrow else Icons.Filled.Pause, null, tint = Color.White)
                                    }
                                }
                            }
                            if (hold) s.id?.let { id ->
                                ActionSheet(s.title, s.sub, { Thumb(s, 52.dp, 8.dp) }, if (id.startsWith("d")) listOf(Act(Icons.Filled.PlayArrow, "Suona adesso", main = true) { Player.play(id) }) else listOf(
                                    Act(Icons.Filled.PlayArrow, "Suona adesso", main = true) { Player.play(id) },
                                    Act(Icons.Filled.SkipNext, "Suona dopo quello in corso", "si sposta subito dopo") { Player.playNext(id) },
                                    Act(Icons.Filled.Delete, "Togli dalla coda", red = true) { Player.remove(id) },
                                ), { hold = false })
                            }
                        }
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
            confirmButton = { TextButton(onClick = { val n = name.trim(); if (n.isNotEmpty()) scope.launch { if (Player.io { it.cmd("save", n) } != null) Player.say("playlist “$n” salvata") }; save = false }) { Text("Salva") } },
            dismissButton = { TextButton(onClick = { save = false }) { Text("Annulla") } })
    }
}

// ── cartelle ──────────────────────────────────────────────

@Composable
fun FilesScreen(path: String, nav: Nav) {
    val dir = path.trim('/')
    var data by remember(dir) { mutableStateOf<Pair<List<Entry>, List<Song>>?>(null) }
    var fail by remember(dir) { mutableStateOf(false) }
    var how by remember { mutableStateOf<Pick?>(null) }
    LaunchedEffect(dir, Player.info == null) {
        val r = Player.big { m -> (if (dir.isEmpty()) m.cmd("lsinfo") else m.cmd("lsinfo", dir)).let { Parse.dirs(it) to Parse.songs(it) } }
        if (r == null) fail = Player.info == null else { data = r; fail = false }
    }
    val d = data
    Page({ Bar("Cartelle", sub = "per nome", onBack = { nav.back() }) { if (d != null) Text("${d.first.size + d.second.size}", color = pal.onBar, modifier = Modifier.padding(end = 16.dp)) } }, nav) {
        Column {
            Row(Modifier.fillMaxWidth().background(pal.head).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (dir.isEmpty()) "Musica" else dir.substringAfterLast('/'), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (dir.isNotEmpty()) Row(Modifier.clickable { nav.back() }.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = pal.text, modifier = Modifier.size(20.dp))
                        Text("   " + (dir.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "Musica" }), color = pal.sub, fontSize = 14.sp)
                    }
                }
                if (dir.isEmpty()) Icon(Icons.Filled.Folder, null, tint = pal.text, modifier = Modifier.size(44.dp)) else DirThumb(dir, 56.dp)
            }
            HorizontalDivider(color = pal.line)
            when {
                fail -> Text("cartella non disponibile", color = pal.sub, modifier = Modifier.padding(20.dp))
                d == null -> Text(Player.info ?: "leggo…", color = pal.sub, modifier = Modifier.padding(20.dp))
                d.first.isEmpty() && d.second.isEmpty() -> Text("cartella vuota", color = pal.sub, modifier = Modifier.padding(20.dp))
                else -> LazyColumn {
                    items(d.first, key = { "d" + it.path }) { e ->
                        // tocco: entra; tieni premuto: sostituisci, aggiungi all'inizio o in coda
                        ListRow(onClick = { nav.go("files:" + e.path) }, onHold = { how = Pick(e.name, "cartella · " + (dir.substringAfterLast('/').ifEmpty { "Musica" }), { DirThumb(e.path, 52.dp) }, FOLDER_TXT) { m, h -> Cmd.folder(m, e.path, h) } }) {
                            Spacer(Modifier.width(10.dp)); DirThumb(e.path, 44.dp); Two(e.name, null)
                        }
                    }
                    items(d.second, key = { "f" + it.file }) { s ->
                        val pick: () -> Unit = { how = Pick(s.title, "brano · " + s.sub, { Thumb(s, 52.dp, 8.dp) }, SONG_IN_DIR_TXT) { m, h -> if (h == How.REPLACE) Cmd.songs(m, d.second.map { it.file }, d.second.indexOf(s), h) else Cmd.songs(m, listOf(s.file), 0, h) } }
                        ListRow(onClick = pick, onHold = pick, bar = if (s.file == Player.song?.file) pal.now else null) {
                            Spacer(Modifier.width(10.dp)); Thumb(s, 44.dp); Two(s.title, s.sub)
                            if (s.secs > 0) Text(mmss(s.secs.toDouble()), color = pal.sub, fontSize = 13.sp, modifier = Modifier.padding(end = 14.dp))
                        }
                    }
                }
            }
        }
    }
    how?.let { p -> HowDialog(p.title, p.sub, p.lead, p.txt, { h -> Player.put(p.title, h, p.run) }, { how = null }) }
}

// ── cerca ─────────────────────────────────────────────────

@Composable
fun SearchScreen(nav: Nav) {
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<List<Song>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var how by remember { mutableStateOf<Song?>(null) }
    val scope = rememberCoroutineScope()
    fun go() {
        val t = q.trim(); if (t.length < 2) return
        busy = true
        scope.launch {
            res = Player.big { m -> Parse.songs(try { m.cmd("search", "any", t, "window", "0:300") } catch (e: MpdError) { m.cmd("search", "any", t) }).take(300) } ?: emptyList()
            busy = false
        }
    }
    Page({
        Row(Modifier.fillMaxWidth().background(pal.bar).statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = pal.onBar) }
            OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("titolo, artista, album…", color = pal.onBar2) }, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { go() }),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(focusedTextColor = pal.onBar, unfocusedTextColor = pal.onBar, focusedBorderColor = pal.onBar2, unfocusedBorderColor = pal.onBar2, cursorColor = pal.onBar))
            BarIcon(Icons.Filled.Search, "Cerca") { go() }
        }
    }, nav) {
        val r = res
        when {
            busy -> Text("cerco…", color = pal.sub, modifier = Modifier.padding(20.dp))
            r == null -> Text("scrivi almeno 2 lettere e premi cerca", color = pal.sub, modifier = Modifier.padding(20.dp))
            r.isEmpty() -> Text("nessun risultato", color = pal.sub, modifier = Modifier.padding(20.dp))
            else -> LazyColumn {
                items(r, key = { it.file }) { s ->
                    ListRow(onClick = { how = s }, onHold = { how = s }) { Spacer(Modifier.width(10.dp)); Thumb(s, 44.dp); Two(s.title, s.sub) }
                }
            }
        }
    }
    how?.let { s -> HowDialog(s.title, "brano · " + s.sub, { Thumb(s, 52.dp, 8.dp) }, SONG_TXT, { h -> Player.put(s.title, h) { m, x -> Cmd.songs(m, listOf(s.file), 0, x) } }, { how = null }) }
}

// ── impostazioni ──────────────────────────────────────────

@Composable
fun SetRow(title: String, value: String? = null, sub: String? = null, onClick: () -> Unit) =
    ListRow(onClick = onClick) {
        Two(title, sub)
        if (value != null) Text(value, color = pal.accent, fontSize = 15.sp, modifier = Modifier.padding(end = 16.dp))
    }

@Composable
fun SettingsScreen(nav: Nav) {
    val act = LocalContext.current as? Activity
    val ctx = LocalContext.current
    var theme by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var seek by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(Art.size()) }
    Page({ Bar("Impostazioni", onBack = { nav.back() }) }, nav) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SetRow("Player", Conf.server?.label ?: "nessuno") { nav.go("servers") }
            SetRow("Uscite audio") { nav.go("outputs") }
            SetRow("Tema", Conf.theme.label) { theme = true }
            SetRow("Avanti e indietro veloce", "${Conf.seek} s") { seek = true }
            SetRow("Spettro", Conf.spMode.label) { nav.go("spectrum") }
            SetRow("Display OLED", sub = "schermata, stile e barre del display collegato al player") { nav.go("oled") }
            ListRow(onClick = { Conf.notify(!Conf.notify); if (!Conf.notify) Notify.stop(ctx) }) {
                Two("Notifica come player", "tendina e schermata di blocco, con l'app chiusa")
                Switch(Conf.notify, { Conf.notify(it); if (!it) Notify.stop(ctx) }, modifier = Modifier.padding(end = 14.dp))
            }
            ListRow(onClick = { Conf.stopKey(!Conf.stopKey) }) {
                Two("Tasto stop", "in riproduzione, in basso a sinistra")
                Switch(Conf.stopKey, { Conf.stopKey(it) }, modifier = Modifier.padding(end = 14.dp))
            }
            ListRow(onClick = { Conf.stopHold(!Conf.stopHold) }) {
                Two("Stop tenendo premuto play", "in riproduzione, sul tasto grande")
                Switch(Conf.stopHold, { Conf.stopHold(it) }, modifier = Modifier.padding(end = 14.dp))
            }
            ListRow(onClick = { Conf.cover(!Conf.cover); if (!Conf.cover) Art.reset() }) {
                Two("Copertine", "salvate sul telefono: $size")
                Switch(Conf.cover, { Conf.cover(it); if (!it) Art.reset() }, modifier = Modifier.padding(end = 14.dp))
            }
            SetRow("Svuota cache copertine") { clear = true }
            var free by remember { mutableStateOf(Tunnel.free(ctx)) }
            LaunchedEffect(Unit) { while (true) { delay(1500); free = Tunnel.free(ctx) } }
            SetRow("Orologio senza Wi-Fi", sub = if (free) "attivo: l'orologio passa da questo telefono" else "tocca per permetterlo anche a schermo spento") { if (!free) act?.let { askFree(it) } }
            SetRow("Registro orologio", sub = "come si collega l'orologio") { nav.go("watchlog") }
            SetRow("Aggiornamento app", sub = Upd.msg.value ?: "tocca per controllare") { act?.let { Upd.start(it) } }
            SetRow("Versione", BuildConfig.VERSION_NAME) { }
        }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Svuotare la cache delle copertine?") },
        text = { Text("Le copertine salvate vengono cancellate e riscaricate quando servono.") },
        dismissButton = { androidx.compose.material3.TextButton({ clear = false }) { Text("Annulla") } },
        confirmButton = { androidx.compose.material3.TextButton({ Art.clear(ctx); size = Art.size(); clear = false }) { Text("Svuota", color = androidx.compose.material3.MaterialTheme.colorScheme.error) } })
    if (theme) AlertDialog(onDismissRequest = { theme = false }, title = { Text("Tema") }, text = {
        Column { Theme.entries.forEach { t -> Row(Modifier.fillMaxWidth().clickable { Conf.theme(t); theme = false }, verticalAlignment = Alignment.CenterVertically) { RadioButton(Conf.theme == t, { Conf.theme(t); theme = false }); Text(t.label) } } }
    }, confirmButton = {})
    if (seek) AlertDialog(onDismissRequest = { seek = false }, title = { Text("Avanti e indietro veloce") }, text = {
        Column { listOf(5, 10, 15, 30, 60).forEach { v -> Row(Modifier.fillMaxWidth().clickable { Conf.seek(v); seek = false }, verticalAlignment = Alignment.CenterVertically) { RadioButton(Conf.seek == v, { Conf.seek(v); seek = false }); Text("$v secondi") } } }
    }, confirmButton = {})
}

@Composable
fun ServersScreen(nav: Nav) = Page({ Bar("Player", onBack = { nav.back() }) { BarIcon(Icons.Filled.Add, "Aggiungi") { nav.go("server:") } } }, nav, mini = false) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (Conf.servers.isEmpty()) Text("nessun player: aggiungilo a mano o cercalo in rete", color = pal.sub, modifier = Modifier.padding(20.dp))
        Conf.servers.forEach { s ->
            ListRow(onClick = { if (s.id != Conf.server?.id) { Conf.use(s.id); Player.restart() } }) {
                RadioButton(s.id == Conf.server?.id, { if (s.id != Conf.server?.id) { Conf.use(s.id); Player.restart() } })
                Two(s.label, "${s.host}:${s.port}")
                IconButton(onClick = { nav.go("server:" + s.id) }) { Icon(Icons.Filled.Edit, "Modifica", tint = pal.sub) }
            }
        }
        SetRow("Cerca player in rete", sub = "sul Wi-Fi del telefono") { nav.go("scan") }
        SetRow("Aggiungi a mano") { nav.go("server:") }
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
    Page({ Bar(if (old == null) "Nuovo player" else old.label, onBack = { nav.back() }) }, nav, mini = false) {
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
                Player.restart(); nav.back()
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
    Page({ Bar("Cerca player", sub = if (prog < 254 && err == null) "controllo ${prog * 100 / 254}%" else "${found.size} trovati", onBack = { nav.back() }) }, nav, mini = false) {
        Column {
            err?.let { Text(it, color = pal.sub, modifier = Modifier.padding(20.dp)) }
            found.forEach { h -> SetRow(h, sub = "MPD sulla porta 6600") { nav.go("newserver:$h") } }
        }
    }
}

@Composable
fun OutputsScreen(nav: Nav) {
    var outs by remember { mutableStateOf<List<Parse.Output>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Player.queueVer) { outs = Player.io { Parse.outputs(it.cmd("outputs")) } }
    Page({ Bar("Uscite audio", onBack = { nav.back() }) }, nav) {
        Column {
            outs?.forEach { o ->
                ListRow(onClick = { scope.launch { Player.io { it.cmd(if (o.on) "disableoutput" else "enableoutput", o.id) }; outs = Player.io { Parse.outputs(it.cmd("outputs")) } } }) {
                    Two(o.name, if (o.on) "attiva" else "spenta")
                    Switch(o.on, null, modifier = Modifier.padding(end = 14.dp))
                }
            } ?: Text(Player.info ?: "leggo…", color = pal.sub, modifier = Modifier.padding(20.dp))
        }
    }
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
        BarIcon(Icons.Filled.Refresh, "Aggiorna") { txt = "chiedo all'orologio…"; ask(false) }
        BarIcon(Icons.Filled.Delete, "Cancella") { ask(true) }
    } }, nav, mini = false) {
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
