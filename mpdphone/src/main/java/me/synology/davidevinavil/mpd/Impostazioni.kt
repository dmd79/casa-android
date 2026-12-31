package me.synology.davidevinavil.mpd

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/** Sezione aperta nelle impostazioni. */
object Section {
    private var id by mutableStateOf("asp")
    /** Col menu in verticale: falso = si vede l'elenco delle sezioni. */
    var inside by mutableStateOf(false)
    var now get() = id; set(v) { id = v; inside = true }
}
private val ICONS by lazy { mapOf("src" to Ic.folder, "asp" to Ic.columns, "aud" to Ic.volume, "ir" to Ic.grid, "dis" to Ic.display, "net" to Ic.network, "sys" to Ic.gear, "tel" to Ic.phone) }
private val ALL = listOf("src" to "Sorgenti", "asp" to "Aspetto", "aud" to "Audio", "ir" to "Telecomando", "dis" to "Display", "net" to "Rete", "sys" to "Sistema", "tel" to "Telefono")
private val PURE = setOf("src", "ir", "net", "sys")

/** Configurazione e stato di pure-bit (/api/stato). */
private object X {
    var j by mutableStateOf<JSONObject?>(null)
    var err by mutableStateOf<String?>(null)
    var ver by mutableIntStateOf(0)
    /** stato del DAC (/api/dac, dalla 0.4.16) */
    var dac by mutableStateOf<JSONObject?>(null)
    fun again() { ver++ }
    /** Falso se il player non ce l'ha. */
    suspend fun readDac(): Boolean {
        try { dac = PureBit.get("/api/dac", 6000) } catch (e: PbError) { return X.dac != null } catch (e: IOException) { }
        return true
    }
    suspend fun read() { try { j = PureBit.get("/api/stato").also { dac = it.optJSONObject("dac_info") }; err = null } catch (e: PbError) { err = PureBit.text(e) } catch (e: IOException) { err = PureBit.text(e) } }
}
private fun act(done: String?, path: String, vararg p: Pair<String, Any?>, wait: Int = 60_000, then: () -> Unit = {}) = PureBit.act(done, { X.again(); then() }) { PureBit.post(path, *p, wait = wait) }

@Composable
fun SettingsScreen(nav: Nav) {
    val l = ALL.filter { PureBit.on || it.first !in PURE }
    val s = Section.now.takeIf { x -> l.any { it.first == x } } ?: "asp"
    androidx.activity.compose.BackHandler(Conf.menuList && Section.inside) { Section.inside = false }
    if (Conf.menuList && !Section.inside) return Page({ Bar("Impostazioni") }) { Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 24.dp)) { Sections(l) } }
    Page({
        if (Conf.menuList) Bar(l.first { it.first == s }.second, onBack = { Section.inside = false })
        else Bar("Impostazioni")
        if (!Conf.menuList) Box(Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp)) { Seg(pal.text, scroll = true) { l.forEach { (k, n) -> SegItem(k == s, null, pal.text, { Section.now = k }) { Text(n, color = pal.text, fontSize = 14.5.sp, fontWeight = FontWeight.Bold) } } } }
    }) {
        androidx.compose.runtime.key(s) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 24.dp)) {
                if (s == "asp") Look(nav) else if (s == "tel") Phone(nav)
                else {
                    if (PureBit.on) LaunchedEffect(X.ver, PureBit.ora?.marks) { X.read() }
                    // finche' la pagina e' aperta: temperatura, servizi, rete ogni 10 secondi, il DAC ogni 2
                    val life = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
                    if (PureBit.on) LaunchedEffect(life) { life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                        if (s == "aud") launch { while (X.readDac()) delay(2000) }
                        while (true) { delay(10_000); X.read() }
                    } }
                    val x = X.j.takeIf { PureBit.on }
                    if (PureBit.on && x == null) Say(X.err ?: "Carico…") { if (X.err != null) Btn("Riprova") { X.err = null; X.again() } }
                    else when (s) {
                        "src" -> Sources(x!!)
                        "aud" -> if (x == null) { H("Uscite audio"); Outputs() } else Sound(x)
                        "ir" -> Remote(x!!)
                        "dis" -> { OledPanel(); if (x != null) Sleep(x) }
                        "net" -> Net2(x!!)
                        "sys" -> Sys(x!!)
                    }
                }
            }
        }
    }
}

/** Quante copertine ci sono sul telefono e quanto occupano; si aggiorna mentre scarica. */
@Composable
private fun Saved() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var size by remember { mutableStateOf("conto…") }
    var again by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(again) {
        while (true) { size = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Art.size() }; kotlinx.coroutines.delay(4000) }
    }
    CRow("Copertine salvate", size, "Svuota", onClick = { Dia.ask("Svuotare la cache delle copertine?", "Vengono cancellate e riscaricate quando servono.", "Svuota", true) { Conf.coverPre(0); Art.all(); Art.clear(ctx); again++ } })
}

/** Menu in verticale: l'elenco delle sezioni, come la pagina web sul telefono. */
@Composable
private fun Sections(l: List<Pair<String, String>>) = Card {
    l.forEach { (k, n) ->
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) { Section.now = k }.heightIn(min = 54.dp).padding(horizontal = 14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.material3.Icon(ICONS.getValue(k), null, Modifier.size(19.dp), tint = pal.text)
            Text(n, color = pal.text, fontSize = 15.5.sp, modifier = Modifier.padding(start = 14.dp).weight(1f))
            androidx.compose.material3.Icon(Ic.right, null, Modifier.size(14.dp), tint = pal.sub)
        }
        if (k != l.last().first) androidx.compose.material3.HorizontalDivider(color = pal.line)
    }
}

// ── aspetto e telefono: valgono per questa app ────────────

@Composable
private fun Look(nav: Nav) {
    Hint("Vale per questa app: il web di pure-bit ha le sue scelte.")
    Card {
        CPick("Tema", null, Theme.entries.map { it.label }, Conf.theme.ordinal) { Conf.theme(Theme.entries[it]) }
        CPick("Menu delle impostazioni", "Vale solo per questa app", listOf("In verticale", "In alto"), if (Conf.menuList) 0 else 1) { Section.inside = true; Conf.menuList(it == 0) }
        CSwitch("Mostra le copertine", null, Conf.cover) { Conf.cover(it); if (!it) Art.reset() }
        if (PureBit.on) CPick("Precarica tutte le copertine", "Su questo telefono: " + if (Conf.coverPre == 0) "solo quelle che guardi. La precarica va solo in Wi-Fi, con l'app aperta" else Art.ahead.ifEmpty { "un momento…" }, listOf("No", "Solo piccole", "Piccole e grandi"), Conf.coverPre) { Conf.coverPre(it); Art.all() }
        Saved()
        if (PureBit.on) Missing(nav)
        CSwitch("Centra il brano in esecuzione", "In coda, anche quando cambia brano", Conf.center) { Conf.center(it) }
        CPick("Avanti e indietro veloce", "Nel menu del brano", listOf(5, 10, 15, 30, 60).map { "$it secondi" }, listOf(5, 10, 15, 30, 60).indexOf(Conf.seek)) { Conf.seek(listOf(5, 10, 15, 30, 60)[it]) }
        CSwitch("Stop tenendo premuto play", null, Conf.stopHold) { Conf.stopHold(it) }
    }
    H("Spettro"); Hint("Nel player tocca copertina o spettro per ingrandirli, tieni premuto per queste impostazioni.")
    Card { ChooseRow("Dove", SpMode.entries.map { it.label }, Conf.spMode.ordinal) { Conf.spMode(SpMode.entries[it]) }; SpectrumOptions() }
    H("Testi"); Card { LyricsOptions() }
    H("Voci della barra in alto")
    Card { TABS.filter { it.id != "queue" && it.id != "settings" }.forEach { t -> CSwitch(t.name, null, t.id !in Conf.hidden) { on -> Conf.hidden(if (on) Conf.hidden - t.id else Conf.hidden + t.id) } } }
}

@Composable
private fun Phone(nav: Nav) {
    val ctx = LocalContext.current; val a = ctx as? Activity
    var free by remember { mutableStateOf(Tunnel.free(ctx)) }
    LaunchedEffect(Unit) { while (true) { delay(1500); free = Tunnel.free(ctx) } }
    Card {
        CRow("Player", Conf.server?.let { "${it.host}:${it.port}" }, Conf.server?.label ?: "nessuno", onClick = { nav.go("servers") })
        CRow("Libreria", (if (Player.off) "$OFF: ${Player.cause}" else Player.info) ?: "MPD ${Player.stats.version}", if (Player.info == null) "%,d brani".format(java.util.Locale.ITALY, Player.stats.songs) else null)
        CSwitch("Notifica come player", "Tendina e schermata di blocco, con l'app chiusa", Conf.notify) { Conf.notify(it); if (!it) Notify.stop(ctx) }
    }
    H("Orologio")
    Card {
        CRow("Orologio senza Wi-Fi", if (free) "Attivo: l'orologio passa da questo telefono" else "Tocca per permetterlo anche a schermo spento", onClick = { if (!free) a?.let { askFree(it) } })
        CRow("Registro orologio", "Come si collega l'orologio", "Apri", onClick = { nav.go("watchlog") })
    }
    H("App")
    Card {
        CRow("Aggiornamento app", Upd.msg.value?.replaceFirstChar { it.uppercase() } ?: "Versione ${BuildConfig.VERSION_NAME}", if (Upd.busy.value) "Attendi…" else if (Upd.avail.value) "Aggiorna" else "Cerca", onClick = { a?.let { Upd.start(it) } })
    }
}

// ── sorgenti ──────────────────────────────────────────────

@Composable
private fun Sources(x: JSONObject) {
    H("Cartelle della musica")
    val dirs = x.optJSONArray("cartelle").objects()
    if (dirs.isEmpty()) Hint("Nessuna cartella") else Card { dirs.forEach { c -> CRow(c.str("nome"), (if (c.str("tipo") == "nfs") "NFS" else "Samba") + " · ${c.str("server")} · ${c.str("percorso")}", "Modifica", onClick = { Dia.show { Nas(c) } }) } }
    Btns { Btn("Aggiungi cartella", main = true) { Dia.show { Nas(null) } }; Btn("Aggiorna libreria") { act("Aggiorno la libreria: può volerci qualche minuto", "/api/libreria") } }
    H("Deezer")
    val d = x.str("deezer")
    Hint(when (d) { "collegato" -> "Collegato"; "errore" -> "Accesso salvato, ma Deezer non risponde"; else -> "Nessun account collegato" }, when (d) { "collegato" -> OKC; "errore" -> BAD; else -> pal.sub })
    Btns {
        Btn(if (d == "scollegato") "Collega account" else "Cambia account", main = d == "scollegato") { Dia.show { DzLogin() } }
        if (d != "scollegato") Btn("Scollega", red = true) { Dia.ask("Scollegare Deezer?", "Per riusarlo dovrai reinserire email e password.", "Scollega", true) { act("Deezer scollegato", "/api/deezer/scollega") } }
    }
    H("Radio"); Hint("Si ascoltano e si modificano dalla sezione Radio.")
    Btns { Btn("Aggiungi stazione") { Dia.show { FindRadio() } } }
}

/** Finestra con campi: resta aperta finche' il player non accetta, e mostra perche' no. */
@Composable
private fun Form(title: String, ok: String, busy: String, ready: () -> String?, send: suspend () -> String, extra: (@Composable () -> Unit)? = null, fields: @Composable () -> Unit) {
    var wait by remember { mutableStateOf(false) }
    var bad by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!wait) Dia.close() }, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fields(); bad?.let { Text(it, color = BAD, fontSize = 14.sp) }; if (!wait) extra?.invoke()
        }
    }, confirmButton = { TextButton({
        bad = ready(); if (bad != null) return@TextButton
        wait = true
        scope.launch {
            try { val t = send(); X.again(); Dia.close(); Player.say(t, true) } catch (e: PbError) { bad = PureBit.text(e); wait = false; X.again() } catch (e: IOException) { bad = PureBit.text(e); wait = false }
        }
    }, enabled = !wait) { Text(if (wait) busy else ok, fontWeight = FontWeight.Bold) } }, dismissButton = { TextButton(Dia::close, enabled = !wait) { Text("Annulla") } })
}

@Composable
private fun Field(v: String, set: (String) -> Unit, label: String, secret: Boolean = false, kind: KeyboardType = KeyboardType.Text, on: Boolean = true) =
    OutlinedTextField(v, set, label = { Text(label) }, singleLine = true, enabled = on, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None, keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else kind, autoCorrectEnabled = false))

@Composable
private fun Nas(c: JSONObject?) {
    var n by remember { mutableStateOf(c?.str("nome") ?: "") }; var smb by remember { mutableStateOf(c?.str("tipo") == "smb") }
    var s by remember { mutableStateOf(c?.str("server") ?: "") }; var p by remember { mutableStateOf(c?.str("percorso") ?: "") }
    var u by remember { mutableStateOf(c?.str("utente") ?: "") }; var w by remember { mutableStateOf("") }
    Form(if (c == null) "Aggiungi cartella" else "Modifica cartella", "Salva e prova", "Provo…", { if (n.isBlank() || s.isBlank() || p.isBlank()) "Servono nome, indirizzo e percorso" else null },
        { PureBit.post("/api/cartelle/salva", "nome" to n.trim(), "tipo" to if (smb) "smb" else "nfs", "server" to s.trim(), "percorso" to p.trim(), "utente" to u.trim(), "password" to w, wait = 90_000).str("messaggio").ifBlank { "Salvata" } },
        if (c == null) null else ({ Btn("Togli questa cartella", red = true) { Dia.ask("Togliere «$n»?", "I file sul NAS restano.", "Togli", true) { act("Cartella tolta", "/api/cartelle/togli", "nome" to n) } } })) {
        Field(n, { n = it }, "Nome, per esempio Music", on = c == null)
        Seg(pal.text) { SegItem(!smb, null, pal.text, { smb = false }) { Text("NFS", color = pal.text) }; SegItem(smb, null, pal.text, { smb = true }) { Text("Samba (Windows)", color = pal.text) } }
        Field(s, { s = it }, "Indirizzo del NAS", kind = KeyboardType.Uri); Field(p, { p = it }, "Cartella condivisa, per esempio /music", kind = KeyboardType.Uri)
        if (smb) { Field(u, { u = it }, "Utente, vuoto = ospite"); Field(w, { w = it }, "Password", secret = true) }
        Text("In sola lettura. Solo «Copertine mancanti» può aggiungere delle cover.jpg, dopo la tua conferma.", color = pal.sub, fontSize = 13.sp)
    }
}

/** La password passa al player e non resta sul telefono. */
@Composable
private fun DzLogin() {
    var e by remember { mutableStateOf("") }; var w by remember { mutableStateOf("") }
    Form("Account Deezer", "Collega", "Provo l'accesso…", { if ('@' !in e || w.isEmpty()) "Scrivi email e password" else null }, { PureBit.post("/api/deezer/collega", "email" to e.trim(), "password" to w, wait = 90_000); "Deezer collegato" }) {
        Field(e, { e = it }, "Email", kind = KeyboardType.Email); Field(w, { w = it }, "Password", secret = true)
        Text("Resta solo sul player e non si può rileggere. In casa viaggia senza cifratura. Se entri con Google o Apple, crea prima una password su deezer.com.", color = pal.sub, fontSize = 13.sp)
    }
}

// ── DAC ───────────────────────────────────────────────────

/** Stato, sblocco e registro: le parole le sceglie il player, uguali sulla pagina web e su Ubuntu. */
@Composable
private fun Dac(d: JSONObject) {
    val ctx = LocalContext.current
    val s = d.str("stato")
    // mentre lo sblocca si segue, e si rilegge quando cambia
    LaunchedEffect(PureBit.ora?.dac, PureBit.ora?.warn) { X.again() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u -> if (u != null) PureBit.act("Registro salvato") {
        withContext(Dispatchers.IO) { val b = PureBit.file("/api/dac/registro"); ctx.contentResolver.openOutputStream(u)?.use { it.write(b) } ?: throw IOException("file") }
    } }
    H("DAC")
    Card {
        CRow("Stato", d.str("sotto"), d.str("valore"), if (s == "bloccato") BAD else if (s == "sblocco") androidx.compose.ui.graphics.Color(0xFFB57F00) else if (d.str("valore") == "Risponde") OKC else pal.sub)
        CSwitch("Sblocca da solo", "Se smette di rispondere, gli toglie corrente per un secondo e la ridà", d.optBoolean("automatico")) { act(if (it) "Si sblocca da solo" else "Non si sblocca più da solo", "/api/dac", "automatico" to it) }
        // dalla 0.4.19
        if (d.has("aperto")) CSwitch("Non chiudere il DAC a fine ascolto", "In prova contro i blocchi. Non cambia i bit", d.optBoolean("aperto")) { on ->
            Dia.ask(if (on) "Provare questa impostazione?" else "Tornare al modo normale?",
                (if (on) "A fine ascolto il driver lascia il DAC in attesa invece di chiudere il collegamento. I bit della musica restano gli stessi. Il registro dirà se i blocchi continuano." else "A fine ascolto il driver chiude di nuovo il collegamento.") +
                    "\n\nPer applicarla il DAC si spegne e si riaccende: la musica si ferma per qualche secondo e puoi sentire un colpetto.", if (on) "Prova" else "Torna normale") { act("Riavvio il DAC…", "/api/dac", "aperto" to on) }
        }
        if (d.optBoolean("riavvio")) CRow("Riavvia il player", "La musica si ferma per circa un minuto", "Riavvia", BAD, onClick = { Dia.ask("Riavviare il player?", "La musica si ferma per circa un minuto.", "Riavvia", true) { act("Riavvio…", "/api/spegni", "riavvia" to true) } })
        else CRow("Sblocca adesso", "La musica si ferma per qualche secondo", "Sblocca", onClick = { if (s != "sblocco") act("Sblocco il DAC…", "/api/dac") })
    }
    H("Ultimi blocchi")
    val l = d.optJSONArray("blocchi").objects()
    Card {
        l.forEach { b -> CRow(b.str("quando"), b.str("testo"), "Mostra", onClick = { Dia.show { Block(b) } }) }
        if (l.isEmpty()) CRow("Nessun blocco registrato") else CRow("Registro completo", "Da salvare o mandare", "Salva", onClick = { save.launch("pure-bit-dac.txt") })
    }
}

@Composable
private fun Block(b: JSONObject) = AlertDialog(onDismissRequest = Dia::close, title = { Text(b.str("quando")) }, text = {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(b.str("testo"), color = pal.text)
        Text(b.str("righe"), color = pal.sub, fontSize = 11.5.sp, lineHeight = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.padding(top = 10.dp))
    }
}, confirmButton = { TextButton(Dia::close) { Text("Chiudi") } })

// ── audio ─────────────────────────────────────────────────

@Composable
private fun Sound(x: JSONObject) {
    val a = x.getJSONObject("audio"); val f = x.optJSONObject("formati") ?: JSONObject(); val names = f.keys().asSequence().toList()
    fun set(k: String, v: Any) { Player.say("Applico…", true); act("Fatto: la musica è in pausa", "/api/audio", k to v, wait = 90_000) }
    // le parole arrivano ogni secondo con quello che suona; interruttori e registro da /api/dac
    X.dac?.let { d -> Dac(PureBit.ora?.dacNow?.let { n -> JSONObject(d.toString()).apply { n.keys().forEach { put(it, n.get(it)) } } } ?: d) }
    PureBit.ora?.let { o -> if (o.song != null) { H("Adesso"); Card { steps(o).forEach { (n, v) -> CRow(n, null, v, pal.sub) } }; Box(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) { Lamp(pal.text) } } }
    H("Uscita")
    Card {
        val cards = x.optJSONArray("schede").objects()
        if (cards.size > 1) CPick("DAC", null, cards.map { it.str("nome") }, cards.indexOfFirst { it.str("id") == x.str("dac_id") }) { set("dac", cards[it].str("id")) } else CRow("DAC", x.str("dac").ifBlank { "Non trovato: collegalo e accendilo" })
        val rates = names.filter { !it.startsWith("DSD") }.flatMap { k -> f.getJSONArray(k).let { r -> (0 until r.length()).map(r::getInt) } }.toSortedSet()
        if (rates.isNotEmpty()) CRow("Frequenze del DAC", rates.joinToString(" · ") { khz(it).removeSuffix(" kHz") } + " kHz")
        val fixed = a.str("volume") == "fisso"
        CPick("Volume", "Regolabile non è bit perfect e vale solo per MPD: Deezer resta al 100%", listOf("Fisso 100%", "Regolabile"), if (fixed) 0 else 1) {
            if (it == 0 && !fixed) Dia.ask("Passare al volume fisso?", "L'uscita sale al 100%. Abbassa prima l'amplificatore. La musica va in pausa.", "Metti al 100%") { set("volume", "fisso") }
            if (it == 1 && fixed) Dia.ask("Volume regolabile?", "Non sarà più bit perfect. Vale solo per MPD: Deezer suona sempre al 100%, quindi attento quando passi da uno all'altro.", "Usa regolabile") { set("volume", "regolabile") }
        }
        val dsd = listOf("auto", "nativo", "dop", "pcm")
        CPick("DSD", if (names.any { it.startsWith("DSD") }) "Il DAC dichiara il DSD nativo" else "Il DAC non dichiara il DSD nativo", listOf("Automatico", "Nativo", "DoP", "Converti in PCM"), dsd.indexOf(a.str("dsd"))) {
            if (it == 1 || it == 2) Dia.ask("Cambiare il modo DSD?", "Se il DAC non lo riconosce si sente un fruscio forte. Alla prima prova abbassa l'amplificatore.", "Cambia") { set("dsd", dsd[it]) } else set("dsd", dsd[it])
        }
        val mb = listOf(16, 64, 128)
        CPick("Buffer", "Più grande regge meglio le pause del NAS", mb.map { "$it MB" }, mb.indexOf(a.optInt("buffer_mb"))) { set("buffer_mb", mb[it]) }
    }
    Hint("Ogni modifica mette in pausa la musica per qualche secondo.")
    H("Prova bit perfect"); Hint("Fa suonare file di prova con la configurazione vera e confronta ogni campione. Non passa dal DAC e non ferma la musica.")
    val p = x.optJSONObject("prova") ?: JSONObject(); val rows = p.optJSONArray("righe").strings(); val run = p.optBoolean("corso")
    LaunchedEffect(run, x) { if (run) { delay(2000); X.again() } }
    if (rows.isNotEmpty() || run) Card {
        rows.forEach { t ->
            val m = Regex("(\\d+) Hz (\\d+) bit.*?(\\d+) campioni, (\\d+)").find(t)?.groupValues
            if (m == null) CRow(t) else CRow("${khz(m[1].toInt())}, ${m[2]} bit", if (m[4] == "0") "nessun campione diverso" else "${m[4]} campioni diversi su ${m[3]}")
        }
        CRow("Esito", null, if (run) "In corso…" else if (p.optBoolean("esito")) "Bit perfect" else "Prova non superata", if (run) pal.sub else if (p.optBoolean("esito")) OKC else BAD)
    }
    Btns { Btn(if (rows.isEmpty()) "Avvia prova" else "Ripeti prova", main = true, busy = if (run) "In corso…" else null) { act(null, "/api/prova") } }
}

// ── telecomando ───────────────────────────────────────────

@Composable
private fun Remote(x: JSONObject) {
    val names = x.getJSONObject("azioni"); val keys = x.getJSONObject("tasti")
    val all = names.keys().asSequence().map { it to names.getString(it) }.toList()
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Hint("Tocca «Aggiungi», poi premi il tasto entro 10 secondi. Una funzione può avere più tasti, anche di telecomandi diversi.")
    Btns { Btn("Acquisisci tutti i tasti", main = true) { Dia.show { Wizard(all) } } }
    Card { all.forEach { (k, n) ->
        val codes = keys.optJSONArray(k).strings()
        CRow(n, codes.joinToString(", ").ifBlank { "Non assegnato" }) {
            if (codes.isNotEmpty() && busy == null) TextButton({ act(null, "/api/tasto/togli", "azione" to k) }) { Text("Togli", color = BAD) }
            Btn("Aggiungi", busy = if (busy == k) "Premi il tasto" else null) { if (busy == null) { busy = k; scope.launch {
                try { val r = PureBit.post("/api/tasto", "azione" to k, wait = 75_000); Player.say("$n: ${r.str("codice")}" + r.str("messaggio").let { if (it.isBlank()) "" else ". $it" }, true) }
                catch (e: PbError) { Player.say(PureBit.text(e)) } catch (e: IOException) { Player.say(PureBit.text(e)) }
                busy = null; X.again()
            } } }
        }
    } }
}

/** Tutte le funzioni, una dopo l'altra; chi non ha un tasto adatto aspetta 10 secondi. */
@Composable
private fun Wizard(all: List<Pair<String, String>>) {
    var i by remember { mutableIntStateOf(0) }; var got by remember { mutableIntStateOf(0) }; var last by remember { mutableStateOf("") }
    fun end() { Dia.close(); Player.say("$got tasti assegnati", true); X.again() }
    LaunchedEffect(Unit) {
        for ((n, a) in all.withIndex()) {
            i = n
            try { val r = PureBit.post("/api/tasto", "azione" to a.first, wait = 75_000); got++; last = "${a.second}: ${r.str("codice")}" + r.str("messaggio").let { if (it.isBlank()) "" else ". $it" } }
            catch (e: PbError) { if ("nessun tasto" !in e.message.orEmpty().lowercase()) { Dia.close(); Player.say(PureBit.text(e)); return@LaunchedEffect }; last = "${a.second}: saltato" }
            catch (e: IOException) { Dia.close(); Player.say(PureBit.text(e)); return@LaunchedEffect }
            delay(500)
        }
        end()
    }
    AlertDialog(onDismissRequest = { }, title = { Text("Premi il tasto sul telecomando") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(all[i].second, color = pal.text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(progress = { i / all.size.toFloat() }, modifier = Modifier.fillMaxWidth())
        Text("${i + 1} di ${all.size}. Se non hai un tasto adatto aspetta 10 secondi e si passa al successivo.", color = pal.sub, fontSize = 13.sp)
        if (last.isNotEmpty()) Text(last, color = pal.sub, fontSize = 13.sp)
    } }, confirmButton = { TextButton(::end) { Text("Fine") } })
}

// ── display ───────────────────────────────────────────────

private val TIMES = listOf(0 to "Subito", 60 to "Dopo 1 minuto", 120 to "Dopo 2 minuti", 300 to "Dopo 5 minuti", 600 to "Dopo 10 minuti", 1800 to "Dopo 30 minuti", 3600 to "Dopo 1 ora", -1 to "Mai")

@Composable
private fun Sleep(x: JSONObject) {
    val d = x.optJSONObject("display") ?: return
    H("Spegnimento")
    Card { listOf(Triple("spegni_stop", "In stop", "Prima mostra orologio e indirizzo"), Triple("spegni_pausa", "In pausa", "Prima mostra il brano fermo")).forEach { (k, t, s) ->
        val v = d.optInt(k); val l = if (TIMES.any { it.first == v }) TIMES else TIMES.dropLast(1) + (v to "Dopo $v secondi") + TIMES.last()
        fun set(n: Int) = act("Il display riparte…", "/api/display/spegni", k to n)
        CPick(t, s, l.map { it.second }, l.indexOfFirst { it.first == v }) { i ->
            if (l[i].first == -1) Dia.ask("Display sempre acceso?", "È un OLED: se resta fermo sulle stesse scritte per ore, i pixel si consumano in modo diverso e l'immagine resta impressa per sempre. Succede soprattutto con orologio, titolo e bordi fissi.\n\nMeglio al massimo un'ora.", "Tieni sempre acceso", true) { set(-1) } else set(l[i].first)
        }
    } }
}

// ── rete ──────────────────────────────────────────────────

@Composable
private fun Net2(x: JSONObject) {
    val n = x.optJSONObject("rete"); val ctx = LocalContext.current
    if (n?.optJSONObject("attesa") != null) { Hint("Si sta provando la rete nuova: se nessuno conferma, entro 2 minuti torna quella di prima.", pal.text); Btns { Btn("Conferma", main = true) { act("Rete salvata", "/api/rete/conferma") } } }
    Card {
        CRow("Adesso", if (n == null) "NetworkManager non risponde" else n.str("ip") + if (n.optBoolean("fisso")) ", fisso" else ", dal router")
        CRow("Nome in rete", "Si apre anche con http://${x.str("nome")}.local", x.str("nome"), onClick = { Dia.show { Rename(x.str("nome")) } })
    }
    H("Indirizzo")
    var fixed by remember(n?.toString()) { mutableStateOf(n?.optBoolean("fisso") == true) }
    var ip by remember(n?.toString()) { mutableStateOf(n?.str("ip") ?: "") }; var gw by remember(n?.toString()) { mutableStateOf(n?.str("router") ?: "") }; var dns by remember(n?.toString()) { mutableStateOf(n?.str("dns") ?: "") }
    Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Seg(pal.text) { SegItem(!fixed, null, pal.text, { fixed = false }) { Text("Automatico (DHCP)", color = pal.text) }; SegItem(fixed, null, pal.text, { fixed = true }) { Text("Fisso", color = pal.text) } }
        if (fixed) { Field(ip, { ip = it.trim() }, "Indirizzo e maschera", kind = KeyboardType.Uri); Field(gw, { gw = it.trim() }, "Router", kind = KeyboardType.Uri); Field(dns, { dns = it }, "DNS", kind = KeyboardType.Uri) }
    }
    Btns { Btn("Applica", main = true) {
        val h = ip.substringBefore('/')
        Dia.ask("Cambiare la rete?", (if (fixed) "Il player passa a $h. " else "L'indirizzo lo darà il router. ") + "L'app lo cerca al nuovo indirizzo: se risponde la rete si salva da sola, altrimenti entro 2 minuti torna tutto com'era.", "Applica") {
            Dia.show { Move(ctx, listOf("fisso" to fixed, "ip" to ip, "router" to gw, "dns" to dns), if (fixed) h else null, x.str("nome")) }
        }
    } }
    H("SSH")
    Card { CSwitch("Accesso SSH", "Utente pi", x.optBoolean("ssh")) { on ->
        if (on) act("SSH acceso", "/api/ssh", "attivo" to true) else Dia.ask("Spegnere SSH?", "Restano solo questa app e la pagina web per gestire il player.", "Spegni", true) { act("SSH spento", "/api/ssh", "attivo" to false) }
    } }
    Btns { Btn("Cambia password SSH") { Dia.show { Password() } } }
    Hint("Wi-Fi e Bluetooth sono disattivati.")
}

@Composable
private fun Rename(old: String) {
    var n by remember { mutableStateOf(old) }
    Form("Nome in rete", "Salva", "Salvo…", { null }, { PureBit.post("/api/nome", "nome" to n); "Nome cambiato" }) { Field(n, { n = it }, "Nome", kind = KeyboardType.Uri); Text("Lettere, numeri e trattini.", color = pal.sub, fontSize = 13.sp) }
}

@Composable
private fun Password() {
    var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; var c by remember { mutableStateOf("") }
    Form("Password SSH", "Cambia", "Controllo…", { if (b.length < 8) "La password nuova deve avere almeno 8 caratteri" else if (b != c) "Le due password nuove non sono uguali" else null }, { PureBit.post("/api/password", "attuale" to a, "nuova" to b); "Password SSH cambiata" }) {
        Field(a, { a = it }, "Password attuale", true); Field(b, { b = it }, "Password nuova, almeno 8 caratteri", true); Field(c, { c = it }, "Ripeti la password nuova", true)
        Text("Vale per l'utente pi.", color = pal.sub, fontSize = 13.sp)
    }
}

/** Cambio di indirizzo: si applica, si ritrova il player dov'e' finito e solo li' si conferma. */
@Composable
private fun Move(ctx: Context, what: List<Pair<String, Any>>, ip: String?, name: String) {
    var msg by remember { mutableStateOf("Applico…") }
    var over by remember { mutableStateOf(false) }
    val old = remember { Conf.server }
    fun at(h: String): (String) -> java.net.HttpURLConnection = { Net.http(ctx, java.net.URL("http://$h$it")) }
    // se da qui il player risponde, la rete funziona: si salva senza chiedere altro
    suspend fun keep(h: String) {
        msg = "Trovato su $h: salvo la rete…"
        try {
            val r = withContext(Dispatchers.IO) { PureBit.call("/api/rete/conferma", JSONObject(), 20_000, at(h)) }
            // un nome resta valido, un indirizzo scritto a numeri va aggiornato anche qui
            old?.takeIf { it.host.matches(Regex("[\\d.]+")) }?.let { Conf.save(it.copy(host = h)) }
            Player.restart(); X.again()
            val w = if (r.isNull("avviso")) "" else r.optString("avviso")
            if (w.isEmpty()) { Dia.close(); Player.say("Rete salvata", true) } else { msg = "Rete salvata, ma $w"; over = true }
        } catch (e: PbError) { msg = PureBit.text(e); over = true } catch (e: IOException) { msg = PureBit.text(e); over = true }
    }
    LaunchedEffect(Unit) {
        try { PureBit.post("/api/rete", *what.toTypedArray()) } catch (e: PbError) { msg = PureBit.text(e); over = true; return@LaunchedEffect } catch (e: IOException) { /* la risposta puo' perdersi: il cambio e' in corso */ }
        msg = "Cerco il player" + (ip?.let { " su $it" } ?: "") + "…"
        val places = listOfNotNull(ip, "$name.local", old?.host).distinct()
        val end = android.os.SystemClock.elapsedRealtime() + 105_000
        delay(3000)
        while (android.os.SystemClock.elapsedRealtime() < end) {
            for (h in places) {
                val r = withContext(Dispatchers.IO) { try { PureBit.call("/api/stato", null, 6000, at(h)).optJSONObject("rete") } catch (e: Exception) { null } }
                if (r?.optJSONObject("attesa")?.optBoolean("attiva", true) == true) { keep(r.str("ip").substringBefore('/').ifBlank { h }); return@LaunchedEffect }
            }
            delay(2000)
        }
        msg = "Non l'ho ritrovato: il player torna da solo alla rete di prima entro 2 minuti."; over = true
    }
    AlertDialog(onDismissRequest = { }, title = { Text("Cambio di rete") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(msg); if (!over) LinearProgressIndicator(Modifier.fillMaxWidth()) } },
        confirmButton = { if (over) TextButton({ Dia.close(); X.again() }) { Text("Chiudi") } })
}

// ── sistema ───────────────────────────────────────────────

private fun ago(s: Int): String { val g = s / 86400; val h = s / 3600 % 24; val m = s / 60 % 60; return if (g > 0) "$g g $h h" else if (h > 0) "$h h $m min" else "$m min" }
private val STEPS = mapOf("scarico" to ("Scarico i pacchetti…" to 0.15f), "installo" to ("Installo…" to 0.45f), "riavvio" to ("Il player si riavvia…" to 0.75f), "provo" to ("Controllo che sia ancora bit perfect…" to 0.9f))

@Composable
private fun Sys(x: JSONObject) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var log by remember { mutableStateOf<String?>(null) }
    fun work(k: String, f: suspend () -> Unit) { busy = k; scope.launch { try { f() } catch (e: PbError) { Player.say(PureBit.text(e)) } catch (e: IOException) { Player.say(PureBit.text(e)) } finally { busy = "" } } }
    val power = x.str("corrente")
    Card {
        CRow("Temperatura", null, if (x.isNull("temperatura")) "?" else "${x.optInt("temperatura")} °C", pal.sub)
        CRow("Alimentazione", if (power == "regolare") "Nessun calo di tensione dall'accensione" else if (power.isNotBlank()) "La tensione è scesa troppo: controlla alimentatore e cavo" else null, if (power.isBlank()) "Non letta" else if (power == "e' calata") "È calata" else power.replaceFirstChar { it.uppercase() }, if (power == "regolare" || power.isBlank()) pal.sub else BAD)
        CRow("Acceso da", null, ago(x.optInt("acceso")), pal.sub)
        CRow("Blocchi del DAC", "Dall'ultima accensione. Tocca per i dettagli", "${x.optInt("errori_dac")}", if (x.optInt("errori_dac") > 0) BAD else pal.sub, onClick = { Section.now = "aud" })
    }
    H("Servizi")
    Card { x.optJSONObject("servizi")?.let { s -> s.keys().forEach { k -> val v = s.str(k); CRow(k, null, if (v == "active") "Attivo" else if (k == "Deezer" && x.str("deezer") == "scollegato") "Da collegare" else "Fermo", if (v == "active") pal.sub else BAD) } } }
    Btns { Btn(if (log == null) "Mostra registro" else "Aggiorna registro", busy = if (busy == "log") "Leggo…" else null) { work("log") { log = PureBit.get("/api/registro", 30_000).str("righe").ifBlank { "Vuoto" } } } }
    log?.let { Text(it, color = pal.text, fontSize = 11.5.sp, lineHeight = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.padding(horizontal = 14.dp)) }

    H("Aggiornamenti")
    val g = x.optJSONObject("aggiornamento") ?: JSONObject()
    Card { CRow("Versione installata", g.str("esito"), x.str("versione"), pal.sub) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) Dia.ask("Installare ${nameOf(ctx, u)}?", "La musica si ferma per circa un minuto. Le configurazioni restano.", "Installa") {
        work("file") { val v = withContext(Dispatchers.IO) { upload(ctx, u) }; Dia.show { Installing(v) } }
    } }
    Btns {
        if (g.optBoolean("chiave")) Btn("Cerca aggiornamenti", main = true, busy = if (busy == "agg") "Cerco…" else null) { work("agg") {
            val r = PureBit.post("/api/aggiorna/cerca")
            if (!r.optBoolean("nuova")) Player.say("Hai già l'ultima versione", true)
            else Dia.ask("Installare la ${r.str("versione")}?", "La musica si ferma per circa un minuto. Le configurazioni restano.", "Installa") { work("agg") { val v = PureBit.post("/api/aggiorna/installa", wait = 300_000).str("versione"); Dia.show { Installing(v) } } }
        } }
        Btn("Installa da file", main = !g.optBoolean("chiave"), busy = if (busy == "file") "Carico…" else null) { pickFile.launch(arrayOf("*/*")) }
        Btn(if (g.optBoolean("chiave")) "Cambia chiave GitHub" else "Aggiungi chiave GitHub") { Dia.show { GitKey() } }
    }
    Hint("Se la versione nuova non parte, torna da sola quella di prima.")

    H("Raspberry Pi OS")
    val o = x.optJSONObject("so") ?: JSONObject(); val step = o.str("fase")
    Card {
        CRow(o.str("nome").ifBlank { "Sistema" }, "Kernel ${o.str("nucleo")}")
        when {
            step == "fatto" -> { val miss = o.optJSONArray("manca").strings()
                CRow("Ultimo aggiornamento", (if (o.optInt("quanti") > 0) "${o.optInt("quanti")} pacchetti, " else "") + java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.ITALY).format(java.util.Date(o.optLong("quando") * 1000)) + if (miss.isEmpty()) "" else ". Non risponde: ${miss.joinToString(", ")}",
                    if (o.optBoolean("perfetto")) "Bit perfect" else "Prova non superata", if (o.optBoolean("perfetto")) OKC else BAD) }
            step in STEPS -> CRow("Aggiornamento in corso", STEPS[step]!!.first, "Mostra", onClick = { Dia.show { Upgrading() } })
        }
    }
    if (step == "errore") Hint(o.str("messaggio"), BAD)
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) work("bak") {
        withContext(Dispatchers.IO) { val b = PureBit.call("/api/backup").toString(1); ctx.contentResolver.openOutputStream(u)?.use { it.write(b.toByteArray()) } ?: throw IOException("file") }; Player.say("Backup salvato", true)
    } }
    Btns { Btn("Cerca aggiornamenti di sistema", busy = if (busy == "so") "Cerco, può volerci un minuto…" else null) { work("so") {
        val r = PureBit.post("/api/so/cerca", wait = 900_000)
        if (r.optInt("quanti") == 0) Player.say("Raspberry Pi OS è già aggiornato", true)
        else Dia.ask("Aggiornare Raspberry Pi OS?", "${r.optInt("quanti")} pacchetti" + (if (r.str("peso").isBlank()) "" else ", ${r.str("peso")} da scaricare") + (if (r.optBoolean("nucleo")) ", kernel compreso" else "") +
            ".\n\nLa musica si ferma, il player si riavvia e alla fine controlla da solo di essere ancora bit perfect. Può volerci un quarto d'ora: non togliere corrente.\n\nDa qui non si torna indietro da soli: se qualcosa va storto si riscrive la SD e si ripristina il backup. Se non l'hai fatto, salvalo prima, qui sotto.", "Aggiorna") { act(null, "/api/so/installa") { Dia.show { Upgrading() } } }
    } } }

    H("Protezione della SD")
    val safe = o.optBoolean("protetta")
    Card { CSwitch("SD in sola lettura", "Puoi togliere corrente senza spegnere. Le configurazioni si salvano comunque", safe) { on ->
        Dia.ask(if (on) "Proteggere la SD?" else "Togliere la protezione?", if (on) "Il sistema resta in sola lettura: niente registri e niente file a metà se manca la corrente. Configurazioni, radio e coda si salvano ancora sulla SD.\n\nIl registro invece si azzera a ogni avvio. Serve un riavvio." else "Il sistema torna scrivibile. Serve un riavvio.", "Riavvia ora") {
            PureBit.act("Riavvio…") { PureBit.post("/api/protezione", "attiva" to on); PureBit.post("/api/spegni", "riavvia" to true) }
        }
    } }
    if (safe != o.optBoolean("protetta_ora")) Hint(if (safe) "Si attiva al prossimo riavvio." else "Si disattiva al prossimo riavvio.")

    H("Backup"); Hint("Contiene cartelle, radio, tasti, display e aspetto. Le password no.")
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) Dia.ask("Ripristinare il backup?", "Sostituisce cartelle, tasti, radio, display e aspetto. L'indirizzo di rete non cambia. Le password vanno reinserite.", "Ripristina", true) { work("rip") {
        withContext(Dispatchers.IO) {
            val t = ctx.contentResolver.openInputStream(u)?.use { it.readBytes() } ?: throw PbError("non riesco ad aprire il file")
            val j = if (t.size > 4 shl 20) null else try { JSONObject(t.toString(Charsets.UTF_8)) } catch (e: org.json.JSONException) { null }
            PureBit.call("/api/ripristina", j ?: throw PbError("non è un backup di pure-bit"), 120_000)
        }
        Player.say("Backup ripristinato", true); X.again()
    } } }
    Btns { Btn("Salva backup", busy = if (busy == "bak") "Salvo…" else null) { saveFile.launch("pure-bit-backup.json") }; Btn("Ripristina", busy = if (busy == "rip") "Ripristino…" else null) { openFile.launch(arrayOf("application/json", "text/*", "application/octet-stream")) } }

    H("Player")
    Btns {
        Btn("Riavvia", red = true) { Dia.ask("Riavviare il player?", "La musica si ferma per circa un minuto.", "Riavvia", true) { PureBit.act("Riavvio…") { PureBit.post("/api/spegni", "riavvia" to true) } } }
        Btn("Spegni", red = true) { Dia.ask("Spegnere il player?", "Per riaccenderlo dovrai togliere e ridare corrente.", "Spegni", true) { PureBit.act("Spengo…") { PureBit.post("/api/spegni", "riavvia" to false) } } }
    }
}

private fun nameOf(ctx: Context, u: Uri): String = try { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } } catch (e: Exception) { null } ?: "il file scelto"

/** Manda il file di aggiornamento al player; torna la versione che contiene. */
private fun upload(ctx: Context, u: Uri): String {
    val f = java.io.File(ctx.cacheDir, "pure-bit.agg")
    try {
        ctx.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { i.copyTo(it) } } ?: throw PbError("non riesco ad aprire il file")
        val c = Player.local(80, "/api/aggiorna/file")
        try {
            c.requestMethod = "PUT"; c.doOutput = true; c.connectTimeout = 5000; c.readTimeout = 90_000; c.setFixedLengthStreamingMode(f.length()); c.setRequestProperty("Content-Type", "application/octet-stream")
            f.inputStream().use { i -> c.outputStream.use { i.copyTo(it) } }
            return PureBit.answer(c).str("versione")
        } finally { c.disconnect() }
    } finally { f.delete() }
}

@Composable
private fun GitKey() {
    var k by remember { mutableStateOf("") }
    Form("Chiave di GitHub", "Salva", "Provo…", { null }, { PureBit.post("/api/aggiorna/chiave", "chiave" to k.trim()); "Fatto" }) {
        Text("Una chiave «fine-grained» in sola lettura sui contenuti del solo repo pure-bit. Lasciala vuota per toglierla.", color = pal.sub, fontSize = 13.sp); Field(k, { k = it }, "Chiave", true)
    }
}

/** Aggiornamento di pure-bit: si aspetta che il player torni a dire com'e' andata. */
@Composable
private fun Installing(v: String) {
    var p by remember { mutableStateOf(0.05f) }; var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        while (true) {
            delay(2500); val s = (android.os.SystemClock.elapsedRealtime() - t0) / 1000f; p = (0.05f + s / 100).coerceAtMost(0.95f)
            val e = try { PureBit.get("/api/stato", 6000).optJSONObject("aggiornamento")?.str("esito") } catch (e: PbError) { null } catch (e: IOException) { null }
            if (e != null && s > 8 && !e.startsWith("installo")) { Dia.close(); Player.say(e, e.startsWith("aggiornato")); X.again(); return@LaunchedEffect }
            if (s > 420) { late = true; return@LaunchedEffect }
        }
    }
    AlertDialog(onDismissRequest = { }, title = { Text("Installo la $v") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(if (late) "Ci sta mettendo troppo. Riprova tra qualche minuto." else "La musica si ferma. Non togliere corrente."); LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) } },
        confirmButton = { if (late) TextButton(Dia::close) { Text("Chiudi") } })
}

/** Aggiornamento di Raspberry Pi OS: continua sul player anche chiudendo l'app. */
@Composable
private fun Upgrading() {
    var t by remember { mutableStateOf("Scarico i pacchetti…" to 0.04f) }
    LaunchedEffect(Unit) {
        var down = 0
        while (true) {
            delay(3000)
            val o = try { PureBit.get("/api/stato", 8000).optJSONObject("so") } catch (e: PbError) { null } catch (e: IOException) { null }
            if (o == null) { if (++down == 3) t = STEPS["riavvio"]!!; if (down > 120) t = "Il player non torna da troppo tempo. Prova a togliere e ridare corrente." to 0.75f; continue }
            down = 0
            val f = o.str("fase")
            if (f == "fatto" || f == "errore") { Dia.close(); Player.say(if (f == "errore") o.str("messaggio") else if (o.optBoolean("perfetto")) "Aggiornato: è ancora bit perfect" else "Aggiornato, ma la prova bit perfect non è passata", f == "fatto" && o.optBoolean("perfetto")); X.again(); return@LaunchedEffect }
            STEPS[f]?.let { t = it }
        }
    }
    AlertDialog(onDismissRequest = Dia::close, title = { Text("Aggiorno Raspberry Pi OS") }, text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(t.first); LinearProgressIndicator(progress = { t.second }, modifier = Modifier.fillMaxWidth()); Text("Continua anche se chiudi l'app. Non togliere corrente.", color = pal.sub, fontSize = 13.sp) } },
        confirmButton = { TextButton(Dia::close) { Text("Chiudi") } })
}
