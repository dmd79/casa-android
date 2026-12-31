package me.synology.davidevinavil.mpd

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/** Copertine mancanti: il player le cerca su Deezer, qui si scelgono e si salvano sul NAS. Come nella pagina web. */
private object Lost {
    var m by mutableStateOf<JSONObject?>(null)
    var list by mutableStateOf<List<JSONObject>?>(null)
    var err by mutableStateOf<String?>(null)
    val on = mutableStateMapOf<String, Boolean>()
    val pics = mutableStateMapOf<String, Bitmap>()
    private val gate = Semaphore(5)

    /** Falso se il player e' prima della 0.4.34. */
    suspend fun read(): Boolean {
        try { m = PureBit.get("/api/mancanti", 6000) } catch (e: PbError) { m = null; return false } catch (e: IOException) { }
        return true
    }
    suspend fun load() {
        err = null
        try {
            val l = PureBit.get("/api/mancanti/elenco").optJSONArray("voci").objects().sortedBy { it.str("esito") != "sicura" }
            on.clear(); sure(l); list = l
        } catch (e: PbError) { err = PureBit.text(e) } catch (e: IOException) { err = PureBit.text(e) }
    }
    fun sure(l: List<JSONObject>) = l.forEach { on[it.str("id")] = it.str("esito") == "sicura" }
    suspend fun pic(u: String) {
        if (u.isEmpty() || pics.containsKey(u)) return
        val b = gate.withPermit { withContext(Dispatchers.IO) {
            val c = Player.web(java.net.URL(u))
            try { c.connectTimeout = 6000; c.readTimeout = 15_000; if (c.responseCode == 200) c.inputStream.use { BitmapFactory.decodeStream(it) } else null } catch (e: IOException) { null } finally { c.disconnect() }
        } }
        if (b != null) { if (pics.size > 400) pics.clear(); pics[u] = b }
    }
    fun send(what: String, vararg p: Pair<String, Any?>, then: () -> Unit = {}) = PureBit.act(null, then) { PureBit.post("/api/mancanti/$what", *p); read() }
}

/** Le righe in Aspetto. */
@Composable
fun Missing(nav: Nav) {
    LaunchedEffect(Unit) { while (Lost.read()) delay(if (Lost.m?.str("corso").isNullOrEmpty()) 5000 else 1500) }
    val m = Lost.m ?: return
    val busy = m.str("corso"); val found = m.optInt("sicure") + m.optInt("dubbie") > 0
    CRow("Copertine mancanti", m.str("testo"), if (busy == "annullo") null else if (busy.isNotEmpty()) "Ferma" else if (found) "Mostra" else "Cerca",
        onClick = { if (busy == "annullo") Unit else if (busy.isNotEmpty()) Lost.send("ferma") else if (found) { Lost.list = null; nav.go("missing") } else Lost.send("cerca") })
    val n = m.optInt("annullabili")
    if (n > 0 && busy.isEmpty()) CRow("Ultimo salvataggio", if (n == 1) "1 copertina aggiunta" else "%,d copertine aggiunte".format(java.util.Locale.ITALY, n), "Annulla…",
        onClick = { Dia.ask("Togliere le copertine aggiunte?", "Toglie dal NAS solo le cover.jpg messe con l'ultimo salvataggio. Quelle che hai cambiato dopo restano.", "Togli", true) { Lost.send("annulla") } })
}

/** Le copertine trovate: le sicure gia' spuntate, le altre le decide chi guarda. */
@Composable
fun MissingScreen(nav: Nav) {
    LaunchedEffect(Unit) { if (Lost.list == null) Lost.load() }
    val l = Lost.list; val m = Lost.m
    val n = Lost.on.count { it.value }
    Page({ Bar("Copertine trovate", m?.let { "%,d sicure, %,d da controllare, %,d non trovate".format(java.util.Locale.ITALY, it.optInt("sicure"), it.optInt("dubbie"), it.optInt("niente")) }, onBack = { nav.back() }) }) {
        if (l == null) { Say(Lost.err ?: "Carico…"); return@Page }
        Column {
            LazyColumn(Modifier.weight(1f)) {
                items(l, key = { it.str("id") }) { x ->
                    val id = x.str("id"); val u = x.str("img"); val ok = Lost.on[id] == true
                    LaunchedEffect(u) { Lost.pic(u) }
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { Lost.on[id] = !ok }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(pal.btn), contentAlignment = Alignment.Center) {
                            val b = Lost.pics[u]
                            if (b != null) Image(b.asImageBitmap(), null, Modifier.size(52.dp), contentScale = ContentScale.Crop) else Icon(Ic.note, null, Modifier.size(22.dp), tint = pal.sub)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(x.str("t"), color = pal.text, fontSize = 15.5.sp)
                            if (x.str("s").isNotEmpty()) Text(x.str("s"), color = pal.sub, fontSize = 13.sp)
                            if (x.str("esito") == "dubbia") Text("Da controllare" + x.str("nota").let { if (it.isEmpty()) "" else ": $it" }, color = BAD, fontSize = 13.sp)
                            if (x.optBoolean("player")) Text("Cartella con più album: resta sul player", color = pal.sub, fontSize = 13.sp)
                        }
                        Checkbox(ok, { Lost.on[id] = it }, colors = CheckboxDefaults.colors(checkedColor = FILL, checkmarkColor = Color.White))
                    }
                }
            }
            Hint("Aggiunge cover.jpg nella cartella dell'album. Le immagini che ci sono già non si toccano.")
            Btns {
                if (n > 0) Btn("Salva %,d".format(java.util.Locale.ITALY, n), main = true) { Lost.send("salva", "ids" to org.json.JSONArray(Lost.on.filterValues { it }.keys)) { nav.back() } }
                Btn(if (n > 0) "Togli tutte" else "Scegli le sicure") { if (n > 0) Lost.on.keys.toList().forEach { Lost.on[it] = false } else Lost.sure(l) }
                Btn("Cerca di nuovo") { Lost.send("cerca") { nav.back() } }
            }
        }
    }
}
