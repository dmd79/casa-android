package me.synology.davidevinavil.mpd

import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Testo del brano in corso: il verso cantato e' in evidenza e al centro; un tocco su un verso ci va. */
@Composable
fun LyricsScreen(nav: Nav) {
    val song = Player.song
    val st = Player.status
    val key = song?.let { it.file + "|" + it.title }
    var found by remember(key) { mutableStateOf<Lyrics.Found?>(null) }
    var msg by remember(key) { mutableStateOf<String?>("cerco il testo…") }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(key, again) {
        if (song == null) { msg = "nessun brano"; return@LaunchedEffect }
        msg = "cerco il testo…"
        try { found = Lyrics.of(song, if (Player.stream) 0 else song.secs.takeIf { it > 0 } ?: Player.status.duration.toInt(), Player::web); msg = if (found == null) "testo non trovato" else null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { msg = "testo non raggiungibile: controlla internet" }
    }
    var sheet by remember { mutableStateOf(false) }
    if (sheet) OptionsSheet(Sheet.LYRICS) { sheet = false }
    val view = LocalView.current
    val on = found != null && st.going
    DisposableEffect(on) { view.keepScreenOn = on; onDispose { view.keepScreenOn = false } }
    var now by remember { mutableStateOf(0.0) }
    LaunchedEffect(st) { while (true) { now = Player.now(); if (!st.playing) break; delay(200) } }

    val fg = pal.text; val dim = pal.text.copy(alpha = 0.42f)
    Box(Modifier.fillMaxSize().background(pal.bg)) {
        Column(Modifier.fillMaxSize()) {
            StageHead(nav, fg)
            if (song != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (Conf.cover) Thumb(song, 92.dp, 12.dp, large = true)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(song.title, color = fg, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(song.sub, color = pal.sub, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { DeezerTag(); Text(quality() ?: "", color = pal.sub, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    Lamp(fg)
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) { detectTapGestures(onLongPress = { sheet = true }) }) {
                if (Conf.lySpec) {
                    val bars = rememberBars(if (Conf.spType > 4) 2 else Conf.spBars); Luck.turn(song?.let { it.file + it.id })
                    val w = minOf(maxWidth - 20.dp, maxHeight * 2)
                    Canvas(Modifier.align(Alignment.BottomCenter).size(w, w / 2).alpha(0.45f)) { spectrum(bars, true) }
                }
                val big = floatArrayOf(0.78f, 1f, 1.28f, 1.6f)[Conf.lySize]; val side = if (Conf.lyCenter) TextAlign.Center else TextAlign.Start
                val f = found
                val lines = f?.lines.orEmpty().takeIf { !Player.stream }.orEmpty()   // di una radio non si sa a che punto e' il brano
                if (f == null) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(msg ?: "", color = dim, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
                    if (msg?.startsWith("testo non raggiungibile") == true) TextButton(onClick = { again++ }) { Text("Riprova", color = fg) }
                } else {
                    val list = rememberLazyListState()
                    val rows = remember(f) { if (lines.isEmpty()) f.plain.lines() else emptyList() }
                    val cur = if (lines.isEmpty()) Lyrics.guess(rows.size, now, st.duration) else Lyrics.at(lines, now)
                    // chi scorre a mano resta dov'e' per qualche secondo, poi si torna al verso in corso
                    var auto by remember { mutableStateOf(false) }
                    var hand by remember { mutableStateOf(0L) }
                    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress && !auto) hand = SystemClock.elapsedRealtime() }
                    LaunchedEffect(cur, hand, key) {
                        if (cur < 0) return@LaunchedEffect
                        val left = hand + 4000 - SystemClock.elapsedRealtime()
                        if (hand > 0 && left > 0) delay(left)
                        auto = true
                        try { list.animateScrollToItem(cur) } finally { auto = false }
                    }
                    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = maxHeight * 0.32f, bottom = maxHeight * 0.5f)) {
                        if (lines.isEmpty()) itemsIndexed(rows) { _, t -> Text(t, Modifier.fillMaxWidth(), color = fg, fontSize = 24.sp * big, lineHeight = 34.sp * big, textAlign = side) }
                        else itemsIndexed(lines) { i, l ->
                            Text(l.text.ifBlank { "♪" }, Modifier.fillMaxWidth().press("Vai a questo verso", { if (st.duration > 0) { hand = 0; Player.seekTo(l.ms / 1000.0 + 0.05) } }, { sheet = true }).padding(vertical = 10.dp),
                                color = if (i == cur) fg else dim, fontSize = (if (i == cur) 34.sp else 24.sp) * big, lineHeight = (if (i == cur) 41.sp else 31.sp) * big, textAlign = side,
                                fontWeight = if (i == cur) FontWeight.Bold else FontWeight.Normal)
                        }
                        item { Text("testo da ${f.from}" + if (lines.isEmpty()) " · senza tempi: scorre in modo indicativo" else "", color = dim, fontSize = 12.sp, modifier = Modifier.padding(top = 18.dp)) }
                    }
                }
            }
            DzPills(fg)
        }
    }
}
