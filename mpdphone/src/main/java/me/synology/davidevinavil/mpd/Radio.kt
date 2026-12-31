package me.synology.davidevinavil.mpd

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Stazione salvata: nome, file da caricare e logo. */
private class Station(val name: String, val path: String, logo: String?) {
    val song = Deezer.song(DzItem("radio", 0, name, cover = logo)).let { it.copy(file = it.file.substringBeforeLast('/') + "/radio", sub = "Radio") }
}
/** cresce quando si aggiunge una stazione */
private var ver by mutableIntStateOf(0)

private fun saved(m: Mpd, dir: String = "RADIO", deep: Int = 0): List<Entry> {
    val r = try { m.cmd("lsinfo", dir) } catch (e: MpdError) { return emptyList() }
    return Parse.playlists(r) + if (deep > 1) emptyList() else Parse.dirs(r).flatMap { saved(m, it.path, deep + 1) }
}

@Composable
fun RadioScreen(nav: Nav) {
    var l by remember { mutableStateOf<List<Station>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var fav by remember { mutableStateOf("") }
    LaunchedEffect(PureBit.on, Player.info == null, ver) {
        err = null
        if (Player.info != null) return@LaunchedEffect
        try {
            if (PureBit.on) {
                l = PureBit.get("/api/radio").optJSONArray("radio").objects().map { Station(it.str("n"), it.str("p"), it.str("c").ifBlank { null }) }
                fav = PureBit.get("/api/stato").optJSONObject("aspetto")?.str("radio") ?: ""
            } else l = Player.big { saved(it) }?.map { Station(it.name, it.path, null) } ?: l
        } catch (e: PbError) { err = PureBit.text(e) } catch (e: java.io.IOException) { err = PureBit.text(e) }
    }
    Page({ Bar("Radio") { if (PureBit.on) Ib(Ic.add, "Aggiungi stazione") { Dia.show { FindRadio() } } }; Again("radio") }) {
        val x = l
        when {
            err != null && x == null -> Say(err!!) { Btn("Riprova") { ver++ } }
            x == null -> Say(Player.info ?: "Carico…")
            x.isEmpty() -> Say(if (PureBit.on) "Nessuna stazione. Aggiungile col + in alto." else "Nessuna stazione salvata sul player")
            else -> LazyColumn { items(x, key = { it.path }) { s ->
                var hold by remember { mutableStateOf(false) }
                val go = { Player.radio(s.name, s.path) }
                ListRow(onClick = go, onHold = { hold = true }) { Thumb(s.song, 44.dp); Two(s.name, if (s.path == fav) "Preferita del telecomando" else null) }
                if (hold) ActionSheet(s.name, "radio", { Thumb(s.song, 52.dp, 8.dp) }, listOf(Act(Icons.Filled.PlayArrow, "Ascolta", main = true, run = go)) + if (!PureBit.on) emptyList() else listOf(
                    Act(Icons.Filled.Star, "Preferita del telecomando", "la apre il tasto «Radio preferita»") { PureBit.act("Il tasto «Radio preferita» apre ${s.name}", { fav = s.path }) { PureBit.post("/api/aspetto", "radio" to s.path) } },
                    Act(Icons.Filled.Delete, "Elimina", red = true) { Dia.ask("Eliminare «${s.name}»?", null, "Elimina", true) { PureBit.act("Stazione eliminata", { ver++ }) { PureBit.post("/api/radio/togli", "p" to s.path) } } },
                ), { hold = false })
            } }
        }
    }
}

private fun save(name: String, url: String, logo: String, end: () -> Unit) = PureBit.act("$name salvata", { ver++; end() }) { PureBit.post("/api/radio/salva", "nome" to name, "url" to url, "immagine" to logo) }

/** Cerca una radio nell'elenco pubblico, o la aggiunge a mano. */
@Composable
fun FindRadio() {
    var q by remember { mutableStateOf("") }
    var l by remember { mutableStateOf<List<JSONObject>?>(null) }
    var msg by remember { mutableStateOf("") }
    LaunchedEffect(q) {
        val t = q.trim(); l = null; msg = ""
        if (t.length < 2) return@LaunchedEffect
        delay(500); msg = "Cerco…"
        try { l = PureBit.get("/api/radio/cerca?q=" + java.net.URLEncoder.encode(t, "UTF-8"), 30_000).optJSONArray("stazioni").objects(); msg = if (l!!.isEmpty()) "Nessuna radio con questo nome" else "" }
        catch (e: PbError) { msg = PureBit.text(e) } catch (e: java.io.IOException) { msg = PureBit.text(e) }
    }
    AlertDialog(onDismissRequest = Dia::close, title = { Text("Aggiungi stazione") }, text = {
        Column {
            SearchField(q, { q = it }, "Nome della radio", Modifier.fillMaxWidth()) { }
            if (msg.isNotEmpty()) Text(msg, color = pal.sub, modifier = Modifier.padding(top = 12.dp))
            LazyColumn(Modifier.heightIn(max = 340.dp).padding(top = 6.dp)) { items(l.orEmpty()) { x ->
                Column(Modifier.fillMaxWidth().clickable { save(x.str("n"), x.str("u"), x.str("i"), Dia::close) }.padding(vertical = 9.dp)) {
                    Text(x.str("n"), color = pal.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(x.str("s"), color = pal.sub, fontSize = 13.sp, maxLines = 1)
                }
            } }
        }
    }, confirmButton = { TextButton(Dia::close) { Text("Chiudi") } }, dismissButton = { TextButton({ Dia.show { ByHand() } }) { Text("Scrivi l'indirizzo") } })
}

@Composable
private fun ByHand() {
    var n by remember { mutableStateOf("") }; var u by remember { mutableStateOf("https://") }
    AlertDialog(onDismissRequest = Dia::close, title = { Text("Aggiungi stazione") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(n, { n = it }, label = { Text("Nome") }, singleLine = true); OutlinedTextField(u, { u = it.trim() }, label = { Text("Indirizzo") }, singleLine = true) }
    }, confirmButton = { TextButton({ save(n.trim(), u, "", Dia::close) }) { Text("Salva") } }, dismissButton = { TextButton(Dia::close) { Text("Annulla") } })
}
