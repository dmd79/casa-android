@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colori dell'app, chiari o scuri: gli stessi della pagina web di pure-bit e dell'app per Ubuntu. */
data class Pal(
    val bar: Color, val onBar: Color, val onBar2: Color, val bg: Color, val head: Color, val text: Color, val sub: Color,
    val line: Color, val card: Color, val mini: Color, val accent: Color, val dark: Boolean,
    /** barra in basso, schede delle impostazioni, pulsanti, pulsante scelto */
    val pop: Color, val box: Color, val btn: Color, val sel: Color,
)

val LIGHT = Pal(Color(0xFFFAFAFA), Color(0xFF333338), Color(0xFF6B6B70), Color(0xFFFAFAFA), Color(0xFFF3F3F3), Color(0xFF333338), Color(0xFF6B6B70),
    Color(0x1F000006), Color(0x33000006), Color(0xFFE6E6E6), Color(0xFF1C65BD), false, Color.White, Color.White, Color(0x1A000006), Color(0x4D000006))
val DARK = Pal(Color(0xFF242424), Color.White, Color(0xFFA6A6A6), Color(0xFF242424), Color(0xFF2A2A2A), Color.White, Color(0xFFA6A6A6),
    Color(0x1FFFFFFF), Color(0x33FFFFFF), Color(0xFF3D3D3D), Color(0xFF78AEED), true, Color(0xFF303030), Color(0xFF363636), Color(0x1AFFFFFF), Color(0x4DFFFFFF))

val LocalPal = staticCompositionLocalOf { LIGHT }
val pal: Pal @Composable get() = LocalPal.current

@Composable
fun MpdTheme(content: @Composable () -> Unit) {
    val dark = when (Conf.theme) { Theme.SYSTEM -> isSystemInDarkTheme(); Theme.LIGHT -> false; Theme.DARK -> true }
    val p = if (dark) DARK else LIGHT
    val cs = if (dark) darkColorScheme(primary = p.accent, background = p.bg, surface = p.bg, surfaceContainerHigh = Color(0xFF383838), surfaceContainer = Color(0xFF383838), secondaryContainer = Color(0xFF3B4A5E), onSecondaryContainer = Color.White, onSurface = p.text, onBackground = p.text)
        else lightColorScheme(primary = p.accent, background = p.bg, surface = p.bg, surfaceContainerHigh = Color.White, surfaceContainer = Color.White, secondaryContainer = Color(0xFFD3E4F8), onSecondaryContainer = Color(0xFF123F78), onSurface = p.text, onBackground = p.text)
    CompositionLocalProvider(LocalPal provides p) { MaterialTheme(colorScheme = cs) { androidx.compose.material3.ProvideTextStyle(androidx.compose.ui.text.TextStyle(letterSpacing = 0.sp), content) } }
}

/** Titolo della pagina, al centro, con la freccia indietro e le azioni ai lati. */
@Composable
fun Bar(title: String, sub: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) =
    Box(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, color = pal.sub, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) Ib(Ic.back, "Indietro", onClick = onBack)
            Spacer(Modifier.weight(1f))
            actions()
        }
    }

@Composable
fun BarIcon(icon: ImageVector, desc: String, tint: Color = pal.onBar, onClick: () -> Unit) = Ib(icon, desc, tint, onClick = onClick)

/** Copertina di un brano (miniatura); nota se manca, radio per gli stream. */
@Composable
fun Thumb(s: Song, size: Dp, round: Dp = 6.dp, large: Boolean = false) {
    LaunchedEffect(s.file, Conf.cover) { Art.want(s, large) }
    val k = Art.key(s.file)
    val b = if (Conf.cover) (if (large) Art.big[k] ?: Art.small[k] else Art.small[k]) else null
    Box(Modifier.size(size).clip(RoundedCornerShape(round)).background(pal.btn), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(if (s.stream || s.file.endsWith("/radio")) Ic.speaker else Ic.note, null, Modifier.size(size / 2.2f), tint = pal.sub)
    }
}

/** Copertina di una cartella (primo disco dentro), altrimenti l'icona della cartella. */
@Composable
fun DirThumb(path: String, size: Dp) {
    LaunchedEffect(path, Conf.cover) { Art.wantDir(path) }
    val b = if (Conf.cover) Art.small[path.trim('/')] else null
    Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(pal.btn), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(Ic.folder, null, Modifier.size(size * 0.45f), tint = pal.sub)
    }
}

/** Riga di elenco: un tocco, e un menu tenendo premuto o dai tre puntini. */
@Composable
fun ListRow(onClick: () -> Unit, onHold: (() -> Unit)? = null, dots: Boolean = onHold != null, content: @Composable RowScope.() -> Unit) {
    val h = androidx.compose.ui.platform.LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(8.dp))
        .combinedClickable(onClick = onClick, onLongClickLabel = "Altre azioni", onLongClick = onHold?.let { f -> { h.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); f() } })
        .height(60.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        content()
        if (dots && onHold != null) Ib(Ic.more, "Altre azioni", onClick = onHold) else Spacer(Modifier.width(8.dp))
    }
}

/** Testo a due righe: titolo e sottotitolo; bold = il brano in corso. */
@Composable
fun RowScope.Two(title: String, sub: String?, bold: Boolean = false) {
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
        Text(title, color = if (bold) pal.accent else pal.text, fontSize = 15.5.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!sub.isNullOrBlank()) Text(sub, color = pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Secs(s: Int) { if (s > 0) Text(mmss(s.toDouble()), color = pal.sub, fontSize = 14.sp, modifier = Modifier.padding(end = 2.dp)) }

/** Voce di un pannello di scelta. */
data class Act(val icon: ImageVector, val title: String, val sub: String? = null, val main: Boolean = false, val red: Boolean = false, val run: () -> Unit)

/**
 * Pannello Material che sale dal basso: in alto cosa si sta scegliendo
 * (copertina, titolo, riga sotto), poi le voci con icona e spiegazione.
 * Si chiude toccando fuori o trascinandolo in giu'.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String, sub: String?, lead: (@Composable () -> Unit)?, acts: List<Act>, onDismiss: () -> Unit, extra: (@Composable () -> Unit)? = null) {
    val st = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val close: (() -> Unit) -> Unit = { f -> scope.launch { st.hide() }.invokeOnCompletion { onDismiss(); f() } }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = st, containerColor = if (pal.dark) Color(0xFF383838) else Color.White) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (lead != null) { lead(); Spacer(Modifier.width(14.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(title, color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!sub.isNullOrBlank()) Text(sub, color = pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            HorizontalDivider(color = pal.line, thickness = 0.5.dp)
            extra?.let { Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { it() } }
            Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState())) { acts.forEach { a ->
                Row(Modifier.fillMaxWidth().clickable { close(a.run) }.padding(horizontal = 22.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val bg = when { a.red -> Color(0x33D9534F); a.main -> if (pal.dark) Color(0xFF2A3A55) else Color(0xFFD8E2FF); else -> if (pal.dark) Color(0xFF2B2F35) else Color(0xFFE4E7EE) }
                    val fg = when { a.red -> Color(0xFFE5675F); a.main -> if (pal.dark) Color(0xFFA9C7FF) else Color(0xFF0B3F86); else -> if (pal.dark) Color(0xFFCFD6D8) else Color(0xFF3B4250) }
                    Box(Modifier.size(42.dp).clip(androidx.compose.foundation.shape.CircleShape).background(bg), contentAlignment = Alignment.Center) { Icon(a.icon, null, tint = fg, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(18.dp))
                    Column {
                        Text(a.title, color = if (a.red) Color(0xFFE5675F) else pal.text, fontSize = 16.sp)
                        if (a.sub != null) Text(a.sub, color = pal.sub, fontSize = 13.sp)
                    }
                }
            } }
        }
    }
}

/** Testi delle tre scelte: cosa entra in coda in ogni caso. */
data class HowText(val replace: String, val start: String, val end: String)
val FOLDER_TXT = HowText("la coda diventa questa cartella", "prima dei brani in coda", "dopo l'ultimo brano")
val SONG_IN_DIR_TXT = HowText("la cartella, da questo brano", "solo questo brano, prima della coda", "solo questo brano, dopo l'ultimo")
val SONG_TXT = HowText("la coda diventa questo brano", "prima dei brani in coda", "dopo l'ultimo brano")

/** Dove va la musica scelta: sostituisci, all'inizio, in coda. */
@Composable
fun HowDialog(title: String, sub: String?, lead: (@Composable () -> Unit)?, txt: HowText, onPick: (How) -> Unit, onDismiss: () -> Unit) =
    ActionSheet(title, sub, lead, listOf(
        Act(Icons.Filled.PlayArrow, "Sostituisci e suona", txt.replace, main = true) { onPick(How.REPLACE) },
        Act(Icons.Filled.VerticalAlignTop, "Aggiungi all'inizio", txt.start) { onPick(How.START) },
        Act(Icons.AutoMirrored.Filled.PlaylistAdd, "Aggiungi in coda", txt.end) { onPick(How.END) },
    ), onDismiss)

/** Tutto il resto: casuale, ripeti, avanti e indietro, Deezer, volume. */
@Composable
fun TuneDialog(nav: Nav, onDismiss: () -> Unit) {
    val st = Player.status
    var v by remember { mutableFloatStateOf((Player.volAsk ?: st.volume ?: 0).toFloat()) }
    val dz = Player.dzId
    val song = Player.song
    ActionSheet(song?.title ?: "Riproduzione", song?.sub, if (song == null) null else ({ Thumb(song, 52.dp, 8.dp) }), listOfNotNull(
        if (dz == null) null else Act(Ic.shuffle, "Avvia mix", "brani simili, a partire da questo", main = true) { Player.deezer("Mix avviato") { Deezer.mix(dz) } },
        if (dz == null) null else Act(Ic.add, "Aggiungi a playlist", "una di quelle create da te", main = true) { DzAdd.what = dz to (song?.title ?: "") },
        Act(Icons.Filled.Shuffle, if (st.random) "Casuale: sì" else "Casuale: no", "ordine dei brani in coda") { Player.random() },
        Act(if (st.repeat && st.single) Icons.Filled.RepeatOne else Icons.Filled.Repeat, if (!st.repeat) "Ripeti: no" else if (st.single) "Ripeti: brano" else "Ripeti: coda", "tocca per cambiare") { Player.repeat() },
        if (st.duration > 0) Act(Icons.Filled.FastForward, "Avanti di ${Conf.seek} secondi") { Player.seekBy(Conf.seek) } else null,
        if (st.duration > 0) Act(Icons.Filled.FastRewind, "Indietro di ${Conf.seek} secondi") { Player.seekBy(-Conf.seek) } else null,
        Act(Ic.gear, "Impostazioni") { nav.go("settings") },
    ), onDismiss, extra = if (Deezer.active || st.volume == null || PureBit.ora?.fixed == true) null else ({
        Column { Text("Volume ${v.toInt()}", color = pal.sub, fontSize = 13.sp); Slider(v, { v = it; Player.volume(it.toInt()) }, valueRange = 0f..100f) }
    }))
}

/** Menu a tendina con le voci date (per "tieni premuto" e per i tre puntini). */
@Composable
fun Menu(open: Boolean, onDismiss: () -> Unit, items: List<Pair<String, () -> Unit>>) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        items.forEach { (t, f) -> DropdownMenuItem(text = { Text(t) }, onClick = { onDismiss(); f() }) }
    }
}

fun mmss(s: Double): String { val t = s.toInt().coerceAtLeast(0); return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

/** Etichetta: chi sta suonando, quando non e' MPD. */
@Composable
fun DeezerTag() { if (Player.dzId != null) Text("Deezer", color = pal.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(FILL.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 2.dp)) }
