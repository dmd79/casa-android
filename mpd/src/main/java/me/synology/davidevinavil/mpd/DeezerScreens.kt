package me.synology.davidevinavil.mpd

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavController
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.launch

private fun count(n: Int?) = when (n) { null -> null; 1 -> "1 brano"; else -> "$n brani" }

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

private fun ScalingLazyListScope.wait(err: String?, retry: () -> Unit) {
    item { Info(err ?: "leggo…", if (err != null) RED else GREY) }
    if (err != null) item { Item("Riprova", center = true) { retry() } }
}

/** Azione in corso: "carico…" finche' il ponte non risponde; riuscita, si torna al player (o resta, per la coda). */
@Composable
internal fun rememberRun(nav: NavController): Pair<String?, (String, Boolean, suspend () -> Boolean) -> Unit> {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    return busy to { key, toPlayer, f ->
        if (busy == null) { busy = key; scope.launch { val ok = f(); busy = null; if (ok) { if (toPlayer) nav.popBackStack("player", false) else Player.say("aggiunto in coda", true) } } }
    }
}

/** Sezione Deezer: Flow, preferiti e le proprie playlist. */
@Composable
fun DeezerScreen(nav: NavController) {
    val (l, err, retry) = rememberDz("/my/playlists")
    val (busy, run) = rememberRun(nav)
    Page("Deezer") {
        if (!Deezer.shown || Deezer.offline) item { Info(if (Player.info != null) Player.info.orEmpty() else if (Deezer.offline) "Deezer è spento sul player" else "Deezer non risponde", RED) }
        Deezer.track?.let { t -> item { Item("Avvia mix", if (busy == "mix") "carico…" else "da: " + (Player.song?.title ?: "brano in corso"), R.drawable.ic_mix) { run("mix", true) { Deezer.mix(t) } } } }
        Deezer.toResume?.let { r -> item { Item("Riprendi", if (busy == "resume") "carico…" else r, R.drawable.ic_play, on = true) { run("resume", true) { Deezer.cmd("resume") } } } }
        item { Item("Flow", if (busy == "flow") "carico…" else "musica scelta per te", R.drawable.ic_deezer, tint = Color.White) { run("flow", true) { Deezer.play("flow", 0) } } }
        item { Item("Preferiti", icon = R.drawable.ic_heart) { nav.navigate("dz/" + Deezer.keep(DzItem("favorites", 0, "Preferiti"))) } }
        if (l == null) wait(err, retry)
        else if (l.isEmpty()) item { Info("nessuna playlist") }
        else itemsIndexed(l) { _, i ->
            val s = remember(i) { Deezer.song(i) }
            Item(i.title, count(i.tracks), R.drawable.ic_queue, lead = if (Conf.cover) ({ Thumb(s, false) }) else null) { nav.navigate("dz/" + Deezer.keep(i)) }
        }
    }
}

/** Playlist o preferiti: riproduci, casuale, in coda, e i brani. */
@Composable
fun DzListScreen(key: String, nav: NavController) {
    val i = remember(key) { Deezer.kept(key) }
    val (l, err, retry) = rememberDz(Deezer.path(i.type, i.id))
    val (busy, run) = rememberRun(nav)
    fun sub(k: String) = if (busy == k) "carico…" else null
    Page(if (i.title.length > 22) i.title.take(21) + "…" else i.title) {
        item { Item("Riproduci", sub("play"), R.drawable.ic_play, on = true) { run("play", true) { Deezer.play(i.type, i.id) } } }
        item { Item("Casuale", sub("mix"), R.drawable.ic_shuffle) { run("mix", true) { Deezer.play(i.type, i.id, true) } } }
        item { Item("Aggiungi in coda", sub("add"), R.drawable.ic_add) { run("add", false) { Deezer.add(i.type, i.id) } } }
        if (l == null) wait(err, retry)
        else if (l.isEmpty()) item { Info("nessun brano") }
        else itemsIndexed(l) { _, t ->
            val s = remember(t) { Deezer.song(t) }
            SongItem(s, Deezer.track == t.id) { if (t.available) { DzPick.t = t; DzPick.all = l; nav.navigate("dzsong") } else Player.say("brano non disponibile") }
        }
    }
}

/** Brano toccato, in attesa di sapere cosa farne. */
private object DzPick { var t: DzItem? = null; var all: List<DzItem> = emptyList() }

@Composable
fun DzSongScreen(nav: NavController) {
    val t = DzPick.t ?: return Page("Deezer") { item { Info("nessun brano scelto") } }
    val all = DzPick.all
    val (busy, run) = rememberRun(nav)
    Page(if (t.title.length > 22) t.title.take(21) + "…" else t.title) {
        item { Item("Riproduci da qui", if (busy == "play") "carico…" else null, R.drawable.ic_play, on = true) { run("play", true) { Deezer.playFrom(all, t) } } }
        item { Item("Avvia mix", if (busy == "mix") "carico…" else "brani simili a questo", R.drawable.ic_mix) { run("mix", true) { Deezer.mix(t.id) } } }
        item { Item("Aggiungi in coda", if (busy == "add") "carico…" else "solo questo brano", R.drawable.ic_add) { run("add", false) { Deezer.add("track", t.id) } } }
        item { Item("Aggiungi a playlist", icon = R.drawable.ic_addlist) { DzAdd.id = t.id; nav.navigate("dzadd") } }
    }
}

/** Brano da mettere in una delle proprie playlist. */
object DzAdd { var id = 0L }

@Composable
fun DzAddScreen(nav: NavController) {
    var l by remember { mutableStateOf<List<DzItem>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { val (a, e) = Deezer.mine(); l = a; err = e }
    Page("Aggiungi a…") {
        val x = l
        if (x == null) item { Info(err ?: "leggo…", if (err != null) RED else GREY) }
        else itemsIndexed(x) { _, p ->
            val s = remember(p) { Deezer.song(p) }
            Item(p.title, count(p.tracks), R.drawable.ic_queue, lead = if (Conf.cover) ({ Thumb(s, false) }) else null) { Player.deezer("aggiunto a ${p.title}") { Deezer.addTo(p, DzAdd.id) }; nav.popBackStack() }
        }
    }
}
