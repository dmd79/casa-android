@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package me.synology.davidevinavil.mpd

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Pezzi dell'interfaccia uguali alla pagina web di pure-bit.

val FILL = Color(0xFF3584E4)
val OKC: Color @Composable get() = if (pal.dark) Color(0xFF5DCAA5) else Color(0xFF14774F)
val BAD: Color @Composable get() = if (pal.dark) Color(0xFFFF938C) else Color(0xFFC01C28)

class Tab(val id: String, val name: String, val icon: ImageVector)
val TABS = listOf(Tab("queue", "In coda", Ic.queue), Tab("dz", "Deezer", Ic.headphones), Tab("files:", "Cartelle", Ic.folder), Tab("lists", "Playlist", Ic.list),
    Tab("radio", "Radio", Ic.speaker), Tab("search", "Cerca", Ic.search), Tab("settings", "Impostazioni", Ic.gear))

/** Le sezioni, in alto. */
@Composable
fun Tabs(nav: Nav) = Column(Modifier.background(pal.head).statusBarsPadding()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 3.dp)) {
        TABS.filter { it.id == nav.tab || it.id !in Conf.hidden && (it.id != "dz" || Deezer.shown || PureBit.on) }.forEach { t ->
            val on = t.id == nav.tab
            Column(Modifier.weight(if (t.name.length > 9) 1.45f else 1f).clip(RoundedCornerShape(8.dp)).background(if (on) pal.btn else Color.Transparent).clickable { if (t.id == "settings" && nav.top == "settings") Section.inside = false; nav.go(t.id) }.padding(vertical = 7.dp)
                .semantics(mergeDescendants = true) { selected = on; role = Role.Tab }, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(t.icon, null, Modifier.size(19.dp), tint = pal.text)
                Text(t.name, color = pal.text, fontSize = 11.5.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
    HorizontalDivider(color = pal.line)
}

@Composable
fun Ib(icon: ImageVector, desc: String, tint: Color = pal.text, size: Dp = 42.dp, enabled: Boolean = true, big: Dp = 19.dp, onClick: () -> Unit) =
    Box(Modifier.size(size).clip(CircleShape).clickable(enabled, onClickLabel = desc, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f), contentAlignment = Alignment.Center) { Icon(icon, desc, Modifier.size(big), tint = tint) }

/** Cursore sottile per la posizione nel brano. */
@Composable
fun Thin(value: Float, top: Float, enabled: Boolean, label: String, change: (Float) -> Unit, done: () -> Unit) {
    val ch by rememberUpdatedState(change); val dn by rememberUpdatedState(done)
    val fill = FILL; val rest = pal.text.copy(alpha = 0.15f); val knob = if (pal.dark) Color(0xFFD2D2D2) else Color.White; val edge = Color(0x40000000)
    Canvas(Modifier.fillMaxWidth().height(30.dp).alpha(if (enabled) 1f else 0.4f)
        .semantics { contentDescription = label; progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value, 0f..top); setProgress { if (enabled) { ch(it); dn() }; enabled } }
        .pointerInput(enabled, top) {
            if (!enabled) return@pointerInput
            fun at(x: Float): Float { val r = 10.dp.toPx(); return ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f) * top }
            awaitEachGesture {
                val d = awaitFirstDown(); d.consume(); ch(at(d.position.x))
                drag(d.id) { it.consume(); ch(at(it.position.x)) }
                dn()
            }
        }) {
        val r = 10.dp.toPx(); val h = 4.dp.toPx(); val w = size.width - 2 * r; val x = r + w * (value / top).coerceIn(0f, 1f); val y = size.height / 2
        drawRoundRect(rest, Offset(r, y - h / 2), Size(w, h), CornerRadius(h)); drawRoundRect(fill, Offset(r, y - h / 2), Size(x - r, h), CornerRadius(h))
        drawCircle(edge, r + 0.8.dp.toPx(), Offset(x, y + 0.6.dp.toPx())); drawCircle(knob, r, Offset(x, y))
    }
}

/** Barra del brano, in basso su ogni pagina: posizione, titolo e comandi. */
@Composable
fun PlayBar(nav: Nav) {
    val song = Player.song; val st = Player.status
    var pos by remember { mutableFloatStateOf(0f) }
    var hold by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var views by remember { mutableStateOf(false) }
    LaunchedEffect(st, hold) { while (!hold) { pos = Player.now().toFloat(); delay(500) } }
    val hap = LocalHapticFeedback.current
    fun buzz() = hap.performHapticFeedback(HapticFeedbackType.LongPress)
    val open: () -> Unit = { if (nav.stage == "now") Conf.spMode(if (Conf.spMode == SpMode.COVER) SpMode.BOTH else SpMode.COVER) else nav.go("now") }
    Column(Modifier.fillMaxWidth().background(pal.pop)) {
        HorizontalDivider(color = pal.line)
        Column(Modifier.navigationBarsPadding().padding(horizontal = 10.dp).padding(bottom = 6.dp)) {
            Thin(pos, st.duration.toFloat().coerceAtLeast(1f), st.duration > 0 && !PureBit.ready, "Posizione nel brano", { hold = true; pos = it }) { Player.seekTo(pos.toDouble()); hold = false }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).combinedClickable(onClickLabel = "Copertina o spettro", onClick = open, onLongClickLabel = "Opzioni", onLongClick = { buzz(); more = true }), verticalAlignment = Alignment.CenterVertically) {
                if (Conf.cover) { if (song != null) Thumb(song, 44.dp, 6.dp) else Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(pal.btn), contentAlignment = Alignment.Center) { Icon(Ic.note, null, Modifier.size(20.dp), tint = pal.sub) } }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(song?.title ?: (Player.info ?: "Nessun brano"), color = pal.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (Player.off && song != null) OFF else song?.sub?.ifBlank { null } ?: if (song == null && Player.info == null) "La coda è vuota" else "", color = if (Player.off) BAD else pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (song != null) Text(mmss(pos.toDouble()) + if (st.duration > 0) " / " + mmss(st.duration) else "", color = pal.sub, fontSize = 13.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Ib(Ic.prev, "Precedente") { Player.prev() }
                // tenendo premuto (se scelto in Impostazioni): stop
                Box(Modifier.size(44.dp).clip(CircleShape).background(FILL).combinedClickable(role = Role.Button, onClick = { Player.toggle() }, onLongClick = if (Conf.stopHold) ({ buzz(); Player.stopPlay() }) else null), contentAlignment = Alignment.Center) {
                    Icon(if (st.going) Ic.pause else Ic.play, "Play o pausa", Modifier.size(19.dp), tint = Color.White)
                }
                Ib(Ic.stop, "Stop", enabled = st.state != "stop") { Player.stopPlay() }
                Ib(Ic.next, "Successivo") { Player.next() }
                Spacer(Modifier.weight(1f))
                val txt = nav.stage == "lyrics"
                Text("Testo", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (txt) pal.sel else pal.btn)
                    .clickable { if (txt) nav.back() else nav.go("lyrics") }.padding(horizontal = 12.dp, vertical = 10.dp))
                Ib(Ic.queue, "Vai alla coda", size = 40.dp) { nav.go("queue") }
                Box { Ib(Ic.view, "Vista", size = 40.dp) { views = true }
                    Menu(views, { views = false }, listOf("Elenco" to { nav.close() }) + SpMode.entries.map { m -> m.label to { Conf.spMode(m); nav.go("now") } } + listOf("Testo" to { nav.go("lyrics") })) }
                Ib(Ic.more, "Altro", size = 40.dp) { more = true }
            }
        }
    }
    if (more) TuneDialog(nav) { more = false }
}

/** Gruppo di pulsanti uniti. */
@Composable
fun Seg(tint: Color, scroll: Boolean = false, content: @Composable RowScope.() -> Unit) =
    Row((if (scroll) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier).clip(RoundedCornerShape(6.dp)).background(tint.copy(alpha = 0.1f)), content = content)

@Composable
fun SegItem(on: Boolean, desc: String?, tint: Color, onClick: () -> Unit, content: @Composable () -> Unit) =
    Box(Modifier.height(42.dp).background(if (on) tint.copy(alpha = 0.3f) else Color.Transparent).clickable(role = Role.Tab, onClick = onClick).semantics { if (desc != null) contentDescription = desc; selected = on }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { content() }

/** In alto nel player: torna agli elenchi, e le viste. */
@Composable
fun StageHead(nav: Nav, tint: Color) = Row(Modifier.fillMaxWidth().statusBarsPadding().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
    Ib(Ic.down, "Torna agli elenchi", tint) { nav.close() }
    Spacer(Modifier.weight(1f))
    Seg(tint) {
        val now = nav.stage == "now"
        listOf(SpMode.COVER to Ic.cover, SpMode.BOTH to Ic.both, SpMode.OVER to Ic.over, SpMode.ONLY to Ic.only).forEach { (m, i) -> SegItem(now && Conf.spMode == m, m.label, tint, { Conf.spMode(m); nav.go("now") }) { Icon(i, null, Modifier.size(19.dp), tint = tint) } }
        SegItem(!now, "Testo della canzone", tint, { nav.go("lyrics") }) { Text("Testo", color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
    }
}

/** Mix e playlist del brano di Deezer in corso, sempre in vista nel player. */
@Composable
fun DzPills(tint: Color) {
    val id = Player.dzId ?: return
    val title = Player.song?.title ?: ""
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(Ic.shuffle, "Avvia mix", tint, Modifier.weight(1f)) { Player.deezer("Mix avviato") { Deezer.mix(id) } }
        Pill(Ic.add, "Playlist", tint, Modifier.weight(1f)) { DzAdd.what = id to title }
    }
}

@Composable
fun Pill(icon: ImageVector?, text: String, tint: Color = pal.text, m: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) {
    val c = if (main) Color.White else tint
    Row(m.heightIn(min = 42.dp).clip(RoundedCornerShape(21.dp)).background(if (main) FILL else tint.copy(alpha = 0.13f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(17.dp), tint = c); Spacer(Modifier.width(8.dp)) }
        Text(text, color = c, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Spia bit perfect; toccandola, il percorso della musica. */
@Composable
fun Lamp(tint: Color, m: Modifier = Modifier) {
    val o = PureBit.ora ?: return
    val ok = o.perfect ?: return
    if (o.song == null) return
    val c = if (ok) (if (tint == Color.White) Color(0xFF5DCAA5) else OKC) else tint.copy(alpha = 0.65f)
    Row(m.clip(RoundedCornerShape(6.dp)).clickable { Dia.show { PathDialog() } }.padding(horizontal = 4.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(c))
        Text(if (ok) "Bit perfect" else "Non bit perfect: ${o.why}", color = c, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 7.dp))
    }
}

/** I passaggi fino al DAC. */
fun steps(o: Ora): List<Pair<String, String>> = listOf(
    (if (o.deezer) "Deezer" else if (o.song?.optBoolean("radio") == true) "Radio" else "File") to o.audio.ifBlank { "fermo" },
    (if (o.deezer) "pleezer" else "MPD") to if (o.fixed || o.deezer) "volume escluso" else "volume ${Player.status.volume ?: 0}%",
    "Uscita diretta" to (o.out?.str("formato") ?: "ferma"),
    "DAC USB" to (o.out?.let { khz(it.optInt("frequenza")) } ?: "fermo"))

fun khz(hz: Int): String = java.text.NumberFormat.getInstance(java.util.Locale.ITALY).format(hz / 1000.0) + " kHz"

@Composable
private fun PathDialog() = AlertDialog(onDismissRequest = Dia::close, title = { Text("Percorso della musica") }, text = {
    Column {
        PureBit.ora?.let { o ->
            steps(o).forEach { (a, b) -> Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) { Text(a, color = pal.text, modifier = Modifier.weight(1f)); Text(b, color = pal.sub) } }
            Text(if (o.perfect == true) "Bit perfect: i campioni arrivano al DAC come sono nel file" else if (o.perfect == false) "Non bit perfect: ${o.why}" else "Fermo", color = if (o.perfect == true) OKC else pal.sub, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}, confirmButton = { TextButton(Dia::close) { Text("Chiudi") } })

// ── impostazioni ──────────────────────────────────────────

@Composable
fun H(t: String) = Text(t, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp))
@Composable
fun Hint(t: String, color: Color = pal.sub) = Text(t, color = color, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp))

/** Scheda che raccoglie le righe. */
@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(pal.box), content = content)

/** Riga di una scheda: titolo, spiegazione e, a destra, valore o comando. */
@Composable
fun CRow(title: String, sub: String? = null, value: String? = null, color: Color = pal.text, onClick: (() -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null) = Column {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = pal.text, fontSize = 15.5.sp)
            if (!sub.isNullOrBlank()) Text(sub, color = pal.sub, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
        }
        if (value != null) Text(value, color = if (onClick != null && color == pal.text) pal.accent else color, fontSize = 15.sp, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 185.dp))
        end?.invoke(this)
    }
    HorizontalDivider(color = pal.line)
}

@Composable
fun CSwitch(title: String, sub: String?, on: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) = CRow(title, sub, onClick = { if (enabled) set(!on) }) {
    androidx.compose.material3.Switch(on, { set(it) }, enabled = enabled, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = FILL, checkedThumbColor = Color.White))
}

/** Riga che apre la scelta di una voce. */
@Composable
fun CPick(title: String, sub: String?, names: List<String>, now: Int, pick: (Int) -> Unit) = CRow(title, sub, names.getOrNull(now) ?: "", onClick = { Dia.show { Choose(title, names, now, Dia::close, pick) } })

@Composable
fun Btns(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Pulsante; con busy mostra cosa sta facendo e non si ripreme. */
@Composable
fun Btn(text: String, main: Boolean = false, red: Boolean = false, busy: String? = null, onClick: () -> Unit) =
    Text(busy ?: text, color = if (main) Color.White else if (red) BAD else pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        modifier = Modifier.alpha(if (busy == null) 1f else 0.5f).clip(RoundedCornerShape(6.dp)).background(if (main) FILL else pal.btn).clickable(busy == null, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp))

/** Finestra aperta sopra tutto, una alla volta. */
object Dia {
    var now by mutableStateOf<(@Composable () -> Unit)?>(null); private set
    fun show(c: @Composable () -> Unit) { now = c }
    fun close() { now = null }
    /** Conferma prima di fare. */
    fun ask(title: String, text: String?, ok: String, red: Boolean = false, f: () -> Unit) = show {
        AlertDialog(onDismissRequest = ::close, title = { Text(title) }, text = if (text == null) null else ({ Column(Modifier.verticalScroll(rememberScrollState())) { Text(text) } }),
            confirmButton = { TextButton({ close(); f() }) { Text(ok, color = if (red) BAD else pal.accent, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(::close) { Text("Annulla") } })
    }
}
