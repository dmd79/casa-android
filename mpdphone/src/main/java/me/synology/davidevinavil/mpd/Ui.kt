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

/** Colori dell'app: chiaro (barra blu, fondo bianco) o scuro. */
data class Pal(
    val bar: Color, val onBar: Color, val onBar2: Color, val bg: Color, val head: Color, val text: Color, val sub: Color,
    val line: Color, val card: Color, val mini: Color, val accent: Color, val now: Color, val dark: Boolean,
)

val LIGHT = Pal(Color(0xFF0B3F86), Color.White, Color(0xFFC9D6EE), Color.White, Color(0xFFF6F7FB), Color(0xFF1B1D1F), Color(0xFF6B7177),
    Color(0xFFE2E4E7), Color(0xFFC9CED6), Color(0xFFDDE3F0), Color(0xFF0B3F86), Color(0xFFF5A524), false)
val DARK = Pal(Color(0xFF1B2430), Color(0xFFE8EAEB), Color(0xFF9AA3A8), Color(0xFF121416), Color(0xFF181B1E), Color(0xFFE8EAEB), Color(0xFF9AA3A8),
    Color(0xFF262A2E), Color(0xFF2E353B), Color(0xFF26303D), Color(0xFF7FB0FF), Color(0xFFF5A524), true)

val LocalPal = staticCompositionLocalOf { LIGHT }
val pal: Pal @Composable get() = LocalPal.current

@Composable
fun MpdTheme(content: @Composable () -> Unit) {
    val dark = when (Conf.theme) { Theme.SYSTEM -> isSystemInDarkTheme(); Theme.LIGHT -> false; Theme.DARK -> true }
    val p = if (dark) DARK else LIGHT
    val cs = if (dark) darkColorScheme(primary = p.accent, background = p.bg, surface = p.bg, onSurface = p.text, onBackground = p.text)
        else lightColorScheme(primary = p.accent, background = p.bg, surface = p.bg, onSurface = p.text, onBackground = p.text)
    CompositionLocalProvider(LocalPal provides p) { MaterialTheme(colorScheme = cs, content = content) }
}

/** Barra in alto: indietro (o niente), titolo con sottotitolo, azioni. */
@Composable
fun Bar(title: String, sub: String? = null, onBack: (() -> Unit)? = null, onTitle: (() -> Unit)? = null, bg: Color = pal.bar, fg: Color = pal.onBar,
        actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(bg).statusBarsPadding().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) BackIcon(fg, onBack) else Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1f).then(if (onTitle != null) Modifier.clickable(onClick = onTitle) else Modifier).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(title, color = fg, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, color = if (bg == pal.bar) pal.onBar2 else fg.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1)
            }
            if (onTitle != null) Icon(Icons.Filled.ArrowDropDown, null, tint = fg)
        }
        actions()
        GearIcon(fg)
    }
}

/** Freccia indietro: tenuta premuta porta alla pagina principale. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun BackIcon(tint: Color = pal.onBar, onBack: () -> Unit) {
    val nav = LocalNav.current
    val h = androidx.compose.ui.platform.LocalHapticFeedback.current
    Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).combinedClickable(onLongClickLabel = "Pagina principale",
        onLongClick = { h.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); nav.home() }, onClick = onBack), contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = tint)
    }
}

/** Impostazioni da ogni pagina, tranne che dalle impostazioni stesse. */
@Composable
fun GearIcon(tint: Color = pal.onBar) {
    val nav = LocalNav.current
    if (!nav.inSettings) BarIcon(androidx.compose.material.icons.Icons.Filled.Settings, "Impostazioni", tint) { nav.go("settings") }
}

@Composable
fun BarIcon(icon: ImageVector, desc: String, tint: Color = pal.onBar, onClick: () -> Unit) = IconButton(onClick = onClick) { Icon(icon, desc, tint = tint) }

/** Pulsante che apre il testo della canzone. */
@Composable
fun TextPill(tint: Color, onClick: () -> Unit) = Box(Modifier.height(48.dp).clickable(onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
    Text("Testo", Modifier.clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 6.dp), color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

/** Copertina di un brano (miniatura); nota se manca, radio per gli stream. */
@Composable
fun Thumb(s: Song, size: Dp, round: Dp = 4.dp, large: Boolean = false) {
    LaunchedEffect(s.file, Conf.cover) { Art.want(s, large) }
    val k = Art.key(s.file)
    val b = if (Conf.cover) (if (large) Art.big[k] ?: Art.small[k] else Art.small[k]) else null
    Box(Modifier.size(size).clip(RoundedCornerShape(round)).background(pal.line), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(if (s.stream) Icons.Filled.Radio else Icons.Filled.MusicNote, null, Modifier.size(size / 2.2f), tint = pal.sub)
    }
}

/** Copertina di una cartella (primo disco dentro), altrimenti l'icona della cartella. */
@Composable
fun DirThumb(path: String, size: Dp) {
    LaunchedEffect(path, Conf.cover) { Art.wantDir(path) }
    val b = if (Conf.cover) Art.small[path.trim('/')] else null
    Box(Modifier.size(size).clip(RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.Folder, null, Modifier.size(size * 0.7f), tint = pal.sub)
    }
}

/** Riga di elenco con riga sottile sotto; tocco e, se c'e', tieni premuto. */
@Composable
fun ListRow(onClick: () -> Unit, onHold: (() -> Unit)? = null, bar: Color? = null, content: @Composable RowScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onHold)) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(bar ?: Color.Transparent))
            content()
        }
        HorizontalDivider(color = pal.line, thickness = 0.5.dp)
    }
}

/** Testo a due righe: titolo e sottotitolo. */
@Composable
fun RowScope.Two(title: String, sub: String?, bold: Boolean = false) {
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
        Text(title, color = pal.text, fontSize = if (bold) 17.sp else 16.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!sub.isNullOrBlank()) Text(sub, color = pal.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Scheda con bordo sottile (home). */
@Composable
fun CardBox(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).clip(RoundedCornerShape(16.dp)).border(0.8.dp, pal.card, RoundedCornerShape(16.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp)) { content() }
}

/** Comandi: stop, indietro, play/pausa, avanti, regolazioni. */
@Composable
fun Controls(tint: Color, onTune: () -> Unit) {
    val st = Player.status
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { Player.stopPlay() }) { Icon(Icons.Filled.Stop, "Stop", tint = tint) }
        IconButton(onClick = { Player.prev() }) { Icon(Icons.Filled.SkipPrevious, "Precedente", tint = tint) }
        IconButton(onClick = { Player.toggle() }) { Icon(if (st.going) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play o pausa", tint = tint, modifier = Modifier.size(32.dp)) }
        IconButton(onClick = { Player.next() }) { Icon(Icons.Filled.SkipNext, "Successivo", tint = tint) }
        IconButton(onClick = onTune) { Icon(Icons.Filled.Tune, "Volume e opzioni", tint = tint) }
    }
}

/** Barra dei comandi che resta in basso su ogni pagina (tranne la riproduzione). */
@Composable
fun MiniBar(onOpen: () -> Unit, onTune: () -> Unit) {
    val s = Player.song
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).shadow(6.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(pal.mini)
        .padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s?.title ?: (Player.info ?: "fermo"), color = pal.accent, fontSize = 15.sp, maxLines = 1,
            modifier = Modifier.weight(1f).clickable(onClick = onOpen).padding(horizontal = 10.dp, vertical = 10.dp).basicMarquee(Int.MAX_VALUE))
        Box(Modifier.weight(2.6f)) { Controls(pal.text, onTune) }
    }
}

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
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = st, containerColor = if (pal.dark) Color(0xFF1F2329) else Color(0xFFF3F5FA)) {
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
            acts.forEach { a ->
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
            }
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

/** Volume, casuale e ripeti. */
@Composable
fun TuneDialog(onDismiss: () -> Unit) {
    val st = Player.status
    var v by remember { mutableFloatStateOf((Player.volAsk ?: st.volume ?: 0).toFloat()) }
    val dz = Deezer.active
    val now = Deezer.track
    ActionSheet(if (dz) "Opzioni" else "Volume ${v.toInt()}", Player.song?.title, { Icon(Icons.Filled.Tune, null, tint = pal.accent, modifier = Modifier.size(28.dp)) }, listOf(
        Act(Icons.Filled.Shuffle, if (st.random) "Casuale: sì" else "Casuale: no", "ordine dei brani in coda", main = st.random) { Player.random() },
        Act(if (st.repeat && st.single) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            if (!st.repeat) "Ripeti: no" else if (st.single) "Ripeti: brano" else "Ripeti: coda", "tocca per cambiare", main = st.repeat) { Player.repeat() },
    ) + if (now == null) emptyList() else listOf(
        Act(androidx.compose.material.icons.Icons.Filled.AutoAwesome, "Avvia mix", "brani simili, a partire da questo") { Player.deezer("Mix avviato") { Deezer.mix(now) } },
        Act(androidx.compose.material.icons.Icons.Filled.LibraryAdd, "Aggiungi a playlist", "una di quelle create da te") { DzAdd.what = now to (Player.song?.title ?: "") },
    ), onDismiss, extra = if (dz) null else ({
        if (st.volume == null) Text("questo player non ha il volume", color = pal.sub)
        else Slider(v, { v = it; Player.volume(it.toInt()) }, valueRange = 0f..100f)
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
fun DeezerTag() { if (Deezer.active) Text("Deezer", color = Color(0xFF3C3489), fontSize = 12.sp, fontWeight = FontWeight.Medium,
    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFFDCD9FA)).padding(horizontal = 9.dp, vertical = 1.dp)) }
