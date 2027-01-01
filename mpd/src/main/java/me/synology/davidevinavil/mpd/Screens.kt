package me.synology.davidevinavil.mpd

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private fun si(b: Boolean) = if (b) "sì" else "no"

// ── musica ─────────────────────────────────────────────────

/** Porta al centro una voce, aspettando che l'elenco appena letto (di "size" voci) sia davvero disegnato. */
private suspend fun ScalingLazyListState.centerOn(i: Int, size: Int) {
    withTimeoutOrNull(3000) { snapshotFlow { layoutInfo.totalItemsCount }.first { it >= size } }
    // due volte: la prima fa entrare le voci, la seconda le centra con le altezze vere
    repeat(2) { scrollToItem(i); withFrameNanos { } }
}

/** Oltre questi brani la coda si mostra prima intorno a quello in corso, e intera un attimo dopo. */
private const val FAST = 300

/** Coda intera, con il brano in corso evidenziato e al centro. */
@Composable
fun QueueScreen() {
    var list by remember { mutableStateOf<List<Song>?>(null) }
    var fail by remember { mutableStateOf(false) }
    val state = rememberScalingLazyListState(0)
    // posizione nell'elenco = titolo + indice
    suspend fun center(id: String?, l: List<Song>, smooth: Boolean = false) {
        val i = l.indexOfFirst { it.id == id }
        if (i < 0) return
        if (smooth) state.animateScrollToItem(i + 1) else state.centerOn(i + 1, l.size + 1)
    }
    LaunchedEffect(Player.queueVer) {
        val first = list == null
        val cur = Player.status
        if (first && cur.len > FAST && !Deezer.active) {
            val from = (cur.pos - 20).coerceAtLeast(0)
            Player.io { Parse.songs(it.cmd("playlistinfo", "$from:${minOf(from + 50, cur.len)}")) }?.let { list = it; center(cur.songId, it) }
        }
        val all = Player.queue()
        if (all == null) { fail = list == null; return@LaunchedEffect }
        // si resta sul brano che era al centro (la prima volta: quello in corso)
        val keep = if (first) Player.status.songId else list?.getOrNull(state.centerItemIndex - 1)?.id
        list = all; fail = false
        center(keep, all)
    }
    // cambia il brano: lo si segue, ma solo se al centro c'era quello di prima
    var last by remember { mutableStateOf(Player.status.songId) }
    LaunchedEffect(Player.status.songId) {
        val l = list; val old = last; last = Player.status.songId
        if (l != null && old != last && !state.isScrollInProgress && l.getOrNull(state.centerItemIndex - 1)?.id == old) center(last, l, true)
    }
    Page("Coda", state) {
        val l = list
        when {
            fail -> item { Info("coda non disponibile", RED) }
            l == null -> item { Info(Player.info ?: "leggo…") }
            l.isEmpty() -> item { Info("la coda è vuota") }
            else -> items(l, key = { it.id ?: it.pos }) { s -> SongItem(s, s.id == Player.status.songId) { s.id?.let(Player::play) } }
        }
    }
}

/** Brano in un elenco; quello in corso e' in verde pieno. */
@Composable
internal fun SongItem(s: Song, now: Boolean, onClick: () -> Unit) =
    // copertina dell'album a sinistra (se attiva in Impostazioni); altoparlante sopra quello in corso
    Item(s.title, s.sub, if (now) R.drawable.ic_volume else null, if (s.secs > 0) mmss(s.secs.toDouble()) else null, now = now,
        lead = if (Conf.cover) ({ Thumb(s, now) }) else null, onClick = onClick)

@Composable
fun MenuScreen(nav: NavController) = Page("Menu") {
    if (Upd.avail.value) item { Item("Versione nuova", "si installa da Impostazioni", on = true) { nav.navigate("settings") } }
    item { Item("Cartelle", icon = R.drawable.ic_folder) { nav.navigate("folder/" + android.net.Uri.encode("/")) } }
    if (Deezer.shown) item { Item("Deezer", icon = R.drawable.ic_deezer) { nav.navigate("dz") } }
    item { Item("Playlist", icon = R.drawable.ic_queue) { nav.navigate("playlists") } }
    item { Item("Radio", icon = R.drawable.ic_radio) { nav.navigate("radio") } }
    if (Player.song != null) item { Item("Testo", icon = R.drawable.ic_lyrics) { nav.navigate("lyrics") } }
    Deezer.track?.let { t -> item { Item("Avvia mix", "brani simili a quello in corso", R.drawable.ic_mix) { Player.deezer("mix avviato") { Deezer.mix(t) }; nav.popBackStack("player", false) } } }
    Deezer.track?.let { t -> item { Item("Aggiungi a playlist", "il brano in corso", R.drawable.ic_addlist) { DzAdd.id = t; nav.navigate("dzadd") } } }
    if (!Deezer.active) item { Item("Volume", icon = R.drawable.ic_volume, value = Player.status.volume?.toString() ?: "fisso") { nav.navigate("volume") } }
    item { Item("Casuale", icon = R.drawable.ic_shuffle, value = si(Player.status.random)) { Player.random() } }
    item { Item("Ripeti", icon = R.drawable.ic_repeat, value = Player.status.let { if (!it.repeat) "no" else if (it.single) "brano" else "coda" }) { Player.repeat() } }
    item { Item("Uscite audio", icon = R.drawable.ic_volume) { nav.navigate("outputs") } }
    if (Conf.servers.size > 1) item { Item("Player", icon = R.drawable.ic_note, value = Conf.server?.label) { nav.navigate("servers") } }
    item { Item("Impostazioni", icon = R.drawable.ic_settings) { nav.navigate("settings") } }
}

@Composable
private fun Entries(title: String, empty: String, again: Pair<String, () -> Unit>? = null, open: suspend (Entry) -> Unit, read: (Mpd, String?) -> Pair<List<Entry>, List<Entry>>) {
    val scope = rememberCoroutineScope()
    var dir by rememberSaveable { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<Pair<List<Entry>, List<Entry>>?>(null) }
    var fail by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dir) { data = null; fail = false; val r = Player.io { read(it, dir) }; if (r == null) fail = true else data = r }
    Page(dir?.substringAfterLast('/') ?: title) {
        val d = data
        if (dir == null && again != null) item { Item("Riprendi", again.first, R.drawable.ic_play, on = true, onClick = again.second) }
        when {
            fail -> item { Info("elenco non disponibile", RED) }
            d == null -> item { Info("leggo…") }
            d.first.isEmpty() && d.second.isEmpty() -> item { Info(empty) }
            else -> {
                if (dir != null) item { Item("Indietro", center = true) { dir = null } }
                items(d.first) { e -> Item(e.name, icon = R.drawable.ic_folder) { dir = e.path } }
                items(d.second) { e ->
                    Item(e.name, if (busy == e.path) "carico…" else null, on = busy == e.path) {
                        if (busy == null) { busy = e.path; scope.launch { open(e); busy = null } }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistsScreen(nav: NavController) = Entries("Playlist", "nessuna playlist salvata", open = { e -> Chosen.ask(nav, e.name) { m, how -> Cmd.playlist(m, e.path, how) } }) { m, _ -> emptyList<Entry>() to Parse.playlists(m.cmd("listplaylists")) }

/** «Riprendi»: l'ultimo brano di MPD dal punto in cui era, o l'ultima radio. Null se non c'e' niente (o il player non e' pure-bit). */
@Composable
private fun rememberAgain(what: String, nav: NavController): Pair<String, () -> Unit>? {
    val (busy, run) = rememberRun(nav)
    LaunchedEffect(what) { Player.readAgain() }
    val t = if (busy != null) "carico…" else Player.again(what) ?: return null
    return t to { run(what, true) { Player.resume(what) } }
}

/** Radio: i file .pls/.m3u nella cartella delle radio (in moOde "RADIO"). */
@Composable
fun RadioScreen(nav: NavController) = Entries("Radio", "nessuna radio nella cartella “${Conf.radioDir}”: si cambia in Impostazioni", rememberAgain("radio", nav), { e -> if (Player.radio(e)) nav.popBackStack("player", false) }) { m, d ->
    try { m.cmd("lsinfo", d ?: Conf.radioDir).let { Parse.dirs(it) to Parse.playlists(it) } }
    catch (e: MpdError) { if (e.code == 50) emptyList<Entry>() to emptyList() else throw e }
}

/** Musica scelta, in attesa di sapere dove metterla. */
object Chosen {
    var label = ""; private set
    var run: ((Mpd, How) -> Int)? = null; private set
    fun ask(nav: NavController, name: String, f: (Mpd, How) -> Int) { label = name; run = f; nav.navigate("how") }
}

@Composable
fun HowScreen(nav: NavController) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<How?>(null) }
    Page(Chosen.label.let { if (it.length > 22) it.take(21) + "…" else it }) {
        items(How.entries) { h ->
            Item(h.label, if (busy == h) "carico…" else null, when (h) { How.REPLACE -> R.drawable.ic_play; How.END -> R.drawable.ic_queue; How.START -> R.drawable.ic_add }, on = busy == h) {
                val f = Chosen.run
                if (busy != null || f == null) return@Item
                busy = h
                scope.launch {
                    val n = Player.io { f(it, h) }
                    busy = null
                    if (n == null) return@launch
                    if (h == How.REPLACE) nav.popBackStack("player", false)
                    else { nav.popBackStack(); Player.say((if (n == 1) "1 brano aggiunto " else "$n brani aggiunti ") + (if (h == How.END) "in coda" else "all'inizio"), true) }
                }
            }
        }
    }
}

/** Cartelle della musica: ogni livello e' una pagina, lo scorrimento indietro torna a quella sopra. */
@Composable
fun FolderScreen(path: String, nav: NavController) {
    val dir = path.trim('/')
    var data by remember { mutableStateOf<Pair<List<Entry>, List<Song>>?>(null) }
    var fail by remember { mutableStateOf(false) }
    // una volta sola: tornando da una sottocartella si resta dov'era
    var centered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(dir) {
        val r = Player.io { m -> (if (dir.isEmpty()) m.cmd("lsinfo") else m.cmd("lsinfo", dir)).let { Parse.dirs(it) to Parse.songs(it) } }
        if (r == null) fail = true else data = r
    }
    // brano in corso al centro, se e' in questa cartella
    val state = rememberScalingLazyListState(2)
    LaunchedEffect(data != null) {
        val d = data ?: return@LaunchedEffect
        if (centered) return@LaunchedEffect
        centered = true
        if (dir.isEmpty() && Player.again("musica") != null) return@LaunchedEffect  // c'e' «Riprendi» in cima
        val head = 1 + (if (dir.isEmpty()) 0 else 1)
        val cur = Player.song?.file ?: return@LaunchedEffect
        val i = d.second.indexOfFirst { it.file == cur }.let { if (it >= 0) head + d.first.size + it else d.first.indexOfFirst { e -> cur.startsWith(e.path + "/") }.let { f -> if (f >= 0) head + f else -1 } }
        if (i >= 0) state.centerOn(i, head + d.first.size + d.second.size)
    }
    val again = if (dir.isEmpty()) rememberAgain("musica", nav) else null
    // compare sopra le cartelle: la si porta in vista, se non si sta gia' scorrendo
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(again != null) { if (again != null && !shown) { shown = true; if (!state.isScrollInProgress) { withFrameNanos { }; state.scrollToItem(1) } } }
    Page(if (dir.isEmpty()) "Cartelle" else dir.substringAfterLast('/'), state) {
        val d = data
        again?.let { a -> item { Item("Riprendi", a.first, R.drawable.ic_play, on = true, onClick = a.second) } }
        when {
            fail -> item { Info("cartella non disponibile", RED) }
            d == null -> item { Info("leggo…") }
            d.first.isEmpty() && d.second.isEmpty() -> item { Info("cartella vuota") }
            else -> {
                // tocco: entra nella cartella; tenendo premuto: sostituisci, aggiungi all'inizio o in coda
                items(d.first) { e ->
                    val inside = Player.song?.file?.startsWith(e.path + "/") == true
                    Item(e.name, icon = R.drawable.ic_folder, now = inside, lead = if (Conf.cover) ({ DirThumb(e.path, inside) }) else null,
                        onHold = { Chosen.ask(nav, e.name) { m, how -> Cmd.folder(m, e.path, how) } }) { nav.navigate("folder/" + android.net.Uri.encode("/" + e.path)) }
                }
                items(d.second) { s ->
                    SongItem(s, s.file == Player.song?.file) {
                        // sostituendo suona la cartella da quel brano; aggiungendo entra solo il brano
                        Chosen.ask(nav, s.title) { m, how -> if (how == How.REPLACE) Cmd.songs(m, d.second.map { it.file }, d.second.indexOf(s), how) else Cmd.songs(m, listOf(s.file), 0, how) }
                    }
                }
            }
        }
    }
}

@Composable
fun OutputsScreen() {
    var l by remember { mutableStateOf<List<Parse.Output>?>(null) }
    LaunchedEffect(Player.queueVer) { Player.io { Parse.outputs(it.cmd("outputs")) }?.let { l = it } }
    Page("Uscite audio") {
        val x = l
        if (x == null) item { Info(Player.info ?: "leggo…") }
        else items(x) { o -> Item(o.name, icon = if (o.on) R.drawable.ic_check else R.drawable.ic_volume, on = o.on) { Player.output(o.id) } }
    }
}

// ── impostazioni ───────────────────────────────────────────

@Composable
fun SettingsScreen(nav: NavController) {
    val act = LocalContext.current as? android.app.Activity
    val ctx = LocalContext.current
    val ask = rememberAskNotify()
    val dir = rememberTextInput("Cartella delle radio") { if (it.isNotBlank()) Conf.radioDir(it) }
    Page("Impostazioni") {
        item { Item("Player", Conf.server?.label, R.drawable.ic_note) { nav.navigate("servers") } }
        item { Item("Connessione", Conf.mode.label, R.drawable.ic_wifi) { nav.navigate("net") } }
        item { Item("Corona", Conf.crown.label) { nav.navigate("pick/crown") } }
        item { Item("Passo volume", value = "${Conf.step}") { nav.navigate("pick/step") } }
        item { Item("Passo avanzamento", value = "${Conf.seek} s") { nav.navigate("pick/seek") } }
        item { Item("Volume massimo", value = "${Conf.max}") { nav.navigate("pick/max") } }
        item { Item("Vibrazione", value = si(Conf.vibra)) { Conf.vibra(!Conf.vibra) } }
        item { Item("Copertine", value = si(Conf.cover)) { Conf.cover(!Conf.cover); Player.coverChanged(); if (!Conf.cover) Thumbs.clear(); Covers.schedule(ctx) } }
        if (Conf.cover) {
            // all'apertura: si caricano quando si vedono (e restano salvate); tutto: in sottofondo, solo sul Wi-Fi
            item { Item("Caricamento", if (Conf.coverAll) "in sottofondo, solo Wi-Fi e in carica" else "quelle che vedi", value = if (Conf.coverAll) "tutto in cache" else "all'apertura") { Conf.coverAll(!Conf.coverAll); Covers.schedule(ctx); Covers.refresh(ctx) } }
            item { LaunchedEffect(Unit) { Covers.refresh(ctx) }; Info(Covers.info) }
            item { Item("Svuota cache copertine") { nav.navigate("clearcovers") } }
        }
        item { Item("Schermo acceso", "con l'app aperta", value = si(Conf.screenOn)) { Conf.screenOn(!Conf.screenOn) } }
        item { Item("Radio", if (Conf.replace) "sostituisce la coda" else "si aggiunge in fondo", R.drawable.ic_radio) { Conf.replace(!Conf.replace) } }
        item { Item("Cartella radio", Conf.radioDir, R.drawable.ic_folder) { dir() } }
        item { Item("Aggiornamento app", Upd.msg.value ?: "tocca per controllare", on = Upd.avail.value) { act?.let(Upd::start) } }
        item { Info("MPD per orologio ${BuildConfig.VERSION_NAME}") }
    }
}

@Composable
fun PickScreen(kind: String, nav: NavController) {
    fun back() { nav.popBackStack() }
    when (kind) {
        "crown" -> Page("Corona, nel player") { items(Crown.entries) { c -> Item(c.label, on = Conf.crown == c) { Conf.crown(c); back() } } }
        "seek" -> Page("Passo avanzamento") { items(listOf(5, 10, 30)) { v -> Item("$v secondi", on = Conf.seek == v, center = true) { Conf.seek(v); back() } } }
        "live" -> Page("Mentre suona") { items(Show.entries) { v -> Item(v.label, on = Conf.live == v) { Conf.live(v); Player.live(); back() } } }
        "step" -> Page("Passo volume") { items(listOf(1, 2, 3, 5, 10)) { v -> Item("$v", on = Conf.step == v, center = true) { Conf.step(v); back() } } }
        else -> Page("Volume massimo") { items((100 downTo 10 step 5).toList()) { v -> Item("$v", on = Conf.max == v, center = true) { Conf.max(v); back() } } }
    }
}

@Composable
fun NetScreen() = Page("Connessione") {
    items(Mode.entries) { m ->
        Item(m.label, when (m) { Mode.AUTO -> "dal telefono; Wi-Fi se il telefono non risponde"; Mode.WIFI -> "senza telefono, consuma di più"; else -> null }, when { Conf.mode == m -> R.drawable.ic_check; m == Mode.PHONE -> R.drawable.ic_phone; else -> R.drawable.ic_wifi }, on = Conf.mode == m) {
            if (Conf.mode != m) { Conf.mode(m); Player.restart() }
        }
    }
    item { Info((if (Player.off) "$OFF: ${Player.cause}" else Player.info) ?: "ora: ${Player.via}", if (Player.failed && Player.info != null) RED else GREY) }
}

/** Player che si sta modificando: si salva solo con "Prova e salva". */
object Draft {
    var s by mutableStateOf(Server("")); private set
    fun new(host: String = "", port: Int = 6600) { s = Server(UUID.randomUUID().toString(), host = host, port = port) }
    fun edit(x: Server) { s = x }
    fun set(x: Server) { s = x }
}

@Composable
fun ServersScreen(nav: NavController) = Page("Player") {
    items(Conf.servers) { s ->
        val on = s.id == Conf.server?.id
        Item(s.label, "${s.host}:${s.port}", if (on) R.drawable.ic_check else R.drawable.ic_note, on = on) { Draft.edit(s); nav.navigate("server") }
    }
    item { Item("Cerca in rete", icon = R.drawable.ic_search) { nav.navigate("scan") } }
    item { Item("Aggiungi a mano", icon = R.drawable.ic_add) { Draft.new(); nav.navigate("server") } }
}

@Composable
fun ServerScreen(nav: NavController) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val d = Draft.s
    val known = Conf.servers.any { it.id == d.id }
    var msg by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    val name = rememberTextInput("Nome") { Draft.set(Draft.s.copy(name = it)) }
    val pass = rememberTextInput("Password") { Draft.set(Draft.s.copy(pass = it)) }
    fun done() { Conf.save(Draft.s); Player.restart(); nav.popBackStack("player", false) }
    Page(if (known) d.label else "Nuovo player") {
        if (known && d.id != Conf.server?.id && d == Conf.servers.first { it.id == d.id })
            item { Item("Usa questo", icon = R.drawable.ic_check, on = true) { Conf.use(d.id); Player.restart(); nav.popBackStack("player", false) } }
        item { Item("Indirizzo", d.host.ifBlank { "da inserire" }) { nav.navigate("pad/host") } }
        item { Item("Porta", value = "${d.port}") { nav.navigate("pad/port") } }
        item {
            // la risposta si conosce solo per il player in uso
            val use = d.id == Conf.server?.id && d.deezer && d == Conf.server && Player.info == null
            Item("Deezer", if (!d.deezer) "non si usa" else if (!use) "servizio sul player" else if (Deezer.offline) "spento sul player" else if (Deezer.shown) "risponde" else "non risponde", value = si(d.deezer), on = d.deezer) { Draft.set(d.copy(deezer = !d.deezer)) }
        }
        if (d.deezer) item { Item("Porta Deezer", value = "${d.dzPort}") { nav.navigate("pad/dz") } }
        item { Item("Nome", d.name.ifBlank { "facoltativo" }) { name() } }
        item { Item("Password", if (d.pass.isBlank()) "nessuna" else "impostata: tocca per toglierla") { if (d.pass.isBlank()) pass() else Draft.set(d.copy(pass = "")) } }
        item {
            Item(if (busy) "provo…" else "Prova e salva", on = true, center = true) {
                if (busy) return@Item
                if (d.host.isBlank()) { bad = false; msg = "manca l'indirizzo"; return@Item }
                busy = true; msg = null; bad = false
                scope.launch {
                    try { Net.link(ctx, Conf.mode, d) { msg = it }.close(); done() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { msg = Net.why(e, d); bad = true }
                    busy = false
                }
            }
        }
        msg?.let { m -> item { Info(m, if (busy) GREY else RED) } }
        if (bad) item { Item("Salva comunque", center = true) { done() } }
        if (known) item {
            Item(if (sure) "Tocca ancora per eliminare" else "Elimina", icon = R.drawable.ic_delete, tint = RED) {
                if (!sure) sure = true else { Conf.delete(d.id); Player.restart(); nav.popBackStack("player", false) }
            }
        }
    }
}

@Composable
fun ScanScreen(nav: NavController) {
    val ctx = LocalContext.current.applicationContext
    var pct by remember { mutableIntStateOf(-1) }
    var end by remember { mutableStateOf<String?>(null) }
    var run by remember { mutableIntStateOf(0) }
    val hosts = remember { mutableStateListOf<String>() }
    LaunchedEffect(run) {
        pct = -1; end = null; hosts.clear()
        try { Net.scan(ctx, 6600, { pct = it }) { hosts += it }; end = if (hosts.isEmpty()) "nessun player sulla porta 6600" else "fatto" }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { end = Net.why(e, null) }
    }
    Page("Cerca in rete") {
        items(hosts) { h -> Item(h, "MPD", R.drawable.ic_note) { Draft.new(h); nav.navigate("server") } }
        item { Info(end ?: if (pct < 0) "accendo il Wi-Fi…" else "cerco… $pct%") }
        if (end != null) item { Item("Cerca di nuovo", icon = R.drawable.ic_search) { run++ } }
    }
}

/** Tastierino per indirizzo e porta (piu' comodo della tastiera dell'orologio). */
@Composable
fun PadScreen(kind: String, nav: NavController) {
    val ctx = LocalContext.current
    val host = kind == "host"
    var t by rememberSaveable { mutableStateOf(if (host) Draft.s.host.ifBlank { Net.prefix(ctx) } else if (kind == "dz") "${Draft.s.dzPort}" else "${Draft.s.port}") }
    val text = rememberTextInput("Indirizzo") { if (it.isNotBlank()) { Draft.set(Draft.s.copy(host = it.replace(" ", ""))); nav.popBackStack() } }
    fun ok() {
        if (host) { if (t.isBlank() || t.endsWith(".")) { Player.say("indirizzo incompleto"); return }; Draft.set(Draft.s.copy(host = t)) }
        else { val p = t.toIntOrNull(); if (p == null || p !in 1..65535) { Player.say("porta da 1 a 65535"); return }; Draft.set(if (kind == "dz") Draft.s.copy(dzPort = p) else Draft.s.copy(port = p)) }
        nav.popBackStack()
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        val k = maxWidth / 227.dp
        @Composable fun Key(l: String, w: Float = 40f, bg: Color = BG2, f: () -> Unit) =
            Box(Modifier.width(w.dp * k).height(36.dp * k).clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = f), Alignment.Center) { Text(l, fontSize = 17.sp) }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp * k)) {
            Text(t.ifEmpty { " " }, Modifier.padding(bottom = 2.dp), fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            for (r in listOf("123⌫", "4560", if (host) "789." else "789")) Row(horizontalArrangement = Arrangement.spacedBy(4.dp * k)) {
                r.forEach { c -> Key("$c") { t = if (c == '⌫') t.dropLast(1) else if (t.length < (if (host) 40 else 5)) t + c else t } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp * k)) {
                if (host) Key("abc", 50f) { text() }
                Key("OK", 66f, TEAL_D) { ok() }
            }
        }
    }
}

/** Conferma prima di svuotare la cache delle copertine: cestino rosso = svuota, ✕ = niente. */
@Composable
fun ClearCoversScreen(nav: NavController) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 28.dp)) {
            Text("Svuotare la cache delle copertine?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text("si riscaricano in carica", color = Color(0xFFAAAAAA), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFF333333)).clickable { nav.popBackStack() }, contentAlignment = Alignment.Center) {
                    Text("✕", color = Color.White, fontSize = 20.sp)
                }
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFFC0392B)).clickable {
                    Covers.clear(ctx); Covers.schedule(ctx); nav.popBackStack()
                }, contentAlignment = Alignment.Center) {
                    androidx.wear.compose.material.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_delete), "Svuota", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}
