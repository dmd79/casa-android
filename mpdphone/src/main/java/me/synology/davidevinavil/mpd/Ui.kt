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
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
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
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = fg) } else Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1f).then(if (onTitle != null) Modifier.clickable(onClick = onTitle) else Modifier).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(title, color = fg, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, color = if (bg == pal.bar) pal.onBar2 else fg.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1)
            }
            if (onTitle != null) Icon(Icons.Filled.ArrowDropDown, null, tint = fg)
        }
        actions()
    }
}

@Composable
fun BarIcon(icon: ImageVector, desc: String, tint: Color = pal.onBar, onClick: () -> Unit) = IconButton(onClick = onClick) { Icon(icon, desc, tint = tint) }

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
        IconButton(onClick = { Player.toggle() }) { Icon(if (st.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play o pausa", tint = tint, modifier = Modifier.size(32.dp)) }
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

/** Dove va la musica scelta: sostituisci, all'inizio, in coda. */
@Composable
fun HowDialog(title: String, onPick: (How) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                listOf(How.REPLACE, How.START, How.END).forEach { h ->
                    Text(h.label, fontSize = 17.sp, color = pal.text, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(h) }.padding(vertical = 14.dp, horizontal = 8.dp))
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } })
}

/** Volume, casuale e ripeti. */
@Composable
fun TuneDialog(onDismiss: () -> Unit) {
    val st = Player.status
    var v by remember { mutableFloatStateOf((Player.volAsk ?: st.volume ?: 0).toFloat()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Volume ${v.toInt()}") }, text = {
        Column {
            if (st.volume == null) Text("questo player non ha il volume", color = pal.sub)
            else Slider(v, { v = it; Player.volume(it.toInt()) }, valueRange = 0f..100f)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { Player.random() }) { Icon(Icons.Filled.Shuffle, null, tint = if (st.random) pal.accent else pal.sub); Text(" Casuale", color = if (st.random) pal.accent else pal.sub) }
                TextButton(onClick = { Player.repeat() }) {
                    Icon(if (st.repeat && st.single) Icons.Filled.RepeatOne else Icons.Filled.Repeat, null, tint = if (st.repeat) pal.accent else pal.sub)
                    Text(if (!st.repeat) " Ripeti: no" else if (st.single) " Ripeti: brano" else " Ripeti: coda", color = if (st.repeat) pal.accent else pal.sub)
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } })
}

/** Menu a tendina con le voci date (per "tieni premuto" e per i tre puntini). */
@Composable
fun Menu(open: Boolean, onDismiss: () -> Unit, items: List<Pair<String, () -> Unit>>) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        items.forEach { (t, f) -> DropdownMenuItem(text = { Text(t) }, onClick = { onDismiss(); f() }) }
    }
}

fun mmss(s: Double): String { val t = s.toInt().coerceAtLeast(0); return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }
