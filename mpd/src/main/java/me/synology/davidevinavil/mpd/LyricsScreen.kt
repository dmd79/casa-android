package me.synology.davidevinavil.mpd

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Testo del brano in corso, con il verso cantato al centro; si scorre con il dito o la corona. */
@Composable
fun LyricsScreen() {
    val song = Player.song
    val st = Player.status
    val key = song?.let { it.file + "|" + it.title }
    var found by remember(key) { mutableStateOf<Lyrics.Found?>(null) }
    var msg by remember(key) { mutableStateOf("cerco il testo…") }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(key, again) {
        if (song == null) { msg = "nessun brano"; return@LaunchedEffect }
        msg = "cerco il testo…"
        try { found = Lyrics.of(song, if (song.stream && !Deezer.active) 0 else song.secs.takeIf { it > 0 } ?: Player.status.duration.toInt(), Player::web); if (found == null) msg = "testo non trovato" }
        catch (e: CancellationException) { throw e } catch (e: Exception) { msg = "testo non raggiungibile" }
    }
    val f = found
    val lines = f?.lines.orEmpty().takeIf { song?.stream != true || song.id?.startsWith("d") == true }.orEmpty()
    // schermo acceso solo mentre si segue il testo
    val view = LocalView.current
    val on = f != null && st.going
    DisposableEffect(on) { view.keepScreenOn = on; onDispose { view.keepScreenOn = false } }
    var now by remember { mutableStateOf(0.0) }
    LaunchedEffect(st) { while (true) { now = Player.now(); if (!st.playing) break; delay(200) } }
    val rows = remember(f) { if (f == null || lines.isNotEmpty()) emptyList() else f.plain.lines() }
    val cur = if (lines.isEmpty()) Lyrics.guess(rows.size, now, st.duration) else Lyrics.at(lines, now)
    val list = rememberScalingLazyListState(1)
    var auto by remember { mutableStateOf(false) }
    var hand by remember { mutableStateOf(0L) }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress && !auto) hand = SystemClock.elapsedRealtime() }
    LaunchedEffect(cur, hand, key) {
        if (cur < 0) return@LaunchedEffect
        val left = hand + 4000 - SystemClock.elapsedRealtime()
        if (hand > 0 && left > 0) delay(left)
        auto = true
        try { list.animateScrollToItem(cur + 1) } finally { auto = false }   // la voce 0 e' il titolo della pagina
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Page(song?.title?.let { if (it.length > 22) it.take(21) + "…" else it } ?: "Testo", list) {
            if (f == null) {
                item { Info(msg) }
                if (msg == "testo non raggiungibile") item { Item("Riprova", center = true) { again++ } }
            } else {
                if (lines.isEmpty()) itemsIndexed(rows) { _, t -> Text(t, Modifier.fillMaxWidth().padding(horizontal = 10.dp), fontSize = 18.sp, lineHeight = 24.sp, textAlign = TextAlign.Center) }
                else itemsIndexed(lines) { i, l ->
                    Text(l.text.ifBlank { "♪" }, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), fontSize = if (i == cur) 25.sp else 17.sp, lineHeight = if (i == cur) 30.sp else 22.sp, textAlign = TextAlign.Center,
                        color = if (i == cur) TEAL else GREY, fontWeight = if (i == cur) FontWeight.Bold else FontWeight.Normal)
                }
                item { Info("testo da ${f.from}" + if (lines.isEmpty()) ", senza tempi" else "") }
            }
        }
    }
}
