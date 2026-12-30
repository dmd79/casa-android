@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun mmss(s: Double): String { val t = s.toInt(); return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

@Composable
private fun Arc(frac: Float, width: Float, start: Float, sweep: Float) = Canvas(Modifier.fillMaxSize().padding((width / 2 + 2).dp)) {
    val w = width.dp.toPx()
    drawArc(BG2, start, sweep, false, Offset.Zero, Size(size.width, size.height), style = Stroke(w, cap = StrokeCap.Round))
    if (frac > 0f) drawArc(TEAL, start, sweep * frac.coerceIn(0f, 1f), false, Offset.Zero, Size(size.width, size.height), style = Stroke(w, cap = StrokeCap.Round))
}

@Composable
fun PlayerScreen(nav: NavController) {
    if (Conf.server == null) { Welcome(nav); return }
    // il permesso della notifica fissa si chiede una volta sola, quando la musica suona
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ask = rememberAskNotify()
    val st = Player.status; val song = Player.song; val info = Player.info
    var turn by remember { mutableStateOf(0) }          // ultimo scatto: il volume resta in vista un momento
    var showVol by remember { mutableStateOf(false) }
    LaunchedEffect(turn) { if (turn > 0) { showVol = true; delay(1600); showVol = false } }
    // avanzamento con la corona: si apre toccando il tempo, si chiude da solo se non la si gira
    var seeking by remember { mutableStateOf(false) }
    var seekTurn by remember { mutableStateOf(0) }
    var seekSum by remember { mutableStateOf(0) }
    LaunchedEffect(seekTurn) { if (seekTurn > 0) { delay(3000); seeking = false; seekSum = 0 } }
    fun seek(n: Int): Boolean {
        val d = n * Conf.seek
        if (!Player.seek(d)) { Player.say("qui non si può avanzare"); return false }
        seekSum += d; seeking = true; seekTurn++
        return true
    }
    // tempo del brano e ora, una volta al secondo
    val tick by produceState(0, st, Player.at) { while (true) { delay(1000); value++ } }
    val now = remember(tick, st, Player.at) { Player.now() }
    val clock = remember(tick) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).crown { n ->
        // con Deezer il volume e' fisso: la corona manda avanti e indietro
        if (seeking) seek(n) else if (Deezer.active && Conf.crown == Crown.VOLUME) { if (info != null) false else seek(n) } else when (Conf.crown) {
            Crown.SEEK -> if (info != null) false else seek(n)
            Crown.VOLUME -> if (info != null) false else if (Player.volume(n * Conf.step)) { turn++; true } else { Player.say("il volume di questo player è fisso"); false }
            // un gesto = un brano, anche se la corona gira molto
            Crown.TRACK -> if (info != null || System.currentTimeMillis() - lastTrack < 700) false else { lastTrack = System.currentTimeMillis(); if (n > 0) Player.next() else Player.prev(); true }
            Crown.NONE -> false
        }
    }) {
        val k = maxWidth / 227.dp                       // misure pensate per il 45 mm
        val art = Player.art
        if (art != null) {
            Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)))
        }
        if (seeking && info == null && st.duration > 0) { SeekFace(seekSum) { seeking = false; seekSum = 0 }; return@BoxWithConstraints }
        if (showVol && Conf.crown == Crown.VOLUME && !Deezer.active) { Box(Modifier.fillMaxSize().background(Color.Black)); VolumeFace(); return@BoxWithConstraints }

        if (st.duration > 0) Arc((now / st.duration).toFloat(), 5f, -90f, 360f)
        Column(Modifier.fillMaxSize().padding(top = 18.dp * k), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clock, fontSize = 12.sp, color = GREY)
                if (Deezer.active) Text("Deezer", Modifier.padding(start = 6.dp).clip(CircleShape).background(Color(0xFF3C3489)).padding(horizontal = 7.dp), fontSize = 11.sp, color = Color(0xFFCECBF6))
            }
            Spacer(Modifier.height(4.dp * k))
            Text(song?.title ?: if (info == null) (if (st.len == 0) "Coda vuota" else "Fermo") else Conf.server?.label ?: "", Modifier.padding(horizontal = 34.dp * k).basicMarquee(Int.MAX_VALUE),
                fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            val err = st.error?.takeIf { info == null }
            Text(info ?: err ?: (if (st.state == "load") "carico…" else null) ?: song?.sub?.ifBlank { null } ?: Conf.server?.label ?: "", Modifier.padding(horizontal = 26.dp * k).then(if (info != null) Modifier else Modifier.basicMarquee(Int.MAX_VALUE)),
                fontSize = 12.sp, color = if (Player.failed && info != null || err != null) RED else GREY, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        val a = if (info == null) 1f else 0.45f
        Row(Modifier.align(Alignment.Center).offset(y = 2.dp * k), horizontalArrangement = Arrangement.spacedBy(10.dp * k), verticalAlignment = Alignment.CenterVertically) {
            Round(R.drawable.ic_prev, "Brano precedente", 48.dp * k, alpha = 0.85f * a) { Player.prev() }
            Round(if (!st.going) R.drawable.ic_play else R.drawable.ic_pause, if (st.going) "Pausa" else "Riproduci", 64.dp * k, TEAL, INK, a, "Ferma", { Player.stopPlay() }) { Player.toggle() }
            Round(R.drawable.ic_next, "Brano successivo", 48.dp * k, alpha = 0.85f * a) { Player.next() }
        }
        val canSeek = info == null && st.duration > 0 && st.state != "stop"
        // un tocco sul tempo: la corona manda avanti e indietro
        Text(if (info != null) "" else if (st.duration > 0) "${mmss(now)} / ${mmss(st.duration)}" else if (st.playing) mmss(now) else "",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 54.dp * k).clip(CircleShape).then(if (canSeek) Modifier.clickable(onClickLabel = "Avanti e indietro con la corona") { seekSum = 0; seeking = true; seekTurn++ } else Modifier).padding(horizontal = 18.dp * k, vertical = 5.dp * k),
            fontSize = 12.sp, color = if (canSeek) TEAL else GREY)
        // in basso seguono la curva: distanza dal centro + raggio del pulsante resta sotto 102,
        // l'arco del brano comincia a 106 (misure del 45 mm)
        val mix = Deezer.track
        val x = if (mix != null) 38f else 25f; val y = if (mix != null) 73.5f else 78f; val side = if (mix != null) 38 else 40
        Box(Modifier.align(Alignment.Center).offset((-x).dp * k, y.dp * k)) { Round(R.drawable.ic_queue, "Coda", side.dp * k, alpha = 0.85f) { nav.navigate("queue") } }
        // solo con Deezer: brani simili a quello in corso
        if (mix != null) Box(Modifier.align(Alignment.Center).offset(y = 85.dp * k)) { Round(R.drawable.ic_mix, "Avvia mix", 32.dp * k, Color(0xFF3C3489), Color(0xFFCECBF6), feel = true) { Player.deezer("mix avviato") { Deezer.mix(mix) } } }
        Box(Modifier.align(Alignment.Center).offset(x.dp * k, y.dp * k)) { Round(R.drawable.ic_menu, "Menu", side.dp * k, alpha = 0.85f) { nav.navigate("menu") } }
    }
}

private var lastTrack = 0L

/** Avanzamento: posizione, durata e di quanto ci si e' spostati. Un tocco chiude. */
@Composable
private fun SeekFace(sum: Int, close: () -> Unit) {
    val tot = Player.status.duration
    val tick by produceState(0) { while (true) { delay(500); value++ } }
    val pos = Player.seekAsk ?: remember(tick, Player.at) { Player.now() }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClickLabel = "Chiudi", onClick = close), Alignment.Center) {
        Arc((pos / tot).toFloat(), 12f, -90f, 360f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(if (sum < 0) R.drawable.ic_rewind else R.drawable.ic_forward), null, Modifier.size(24.dp), tint = TEAL)
            Text(mmss(pos), fontSize = 44.sp, fontWeight = FontWeight.Medium)
            Text("di ${mmss(tot)}", fontSize = 13.sp, color = GREY)
            Text(if (sum == 0) "gira la corona" else (if (sum > 0) "+" else "−") + kotlin.math.abs(sum) + " s", Modifier.padding(top = 4.dp), fontSize = 14.sp, color = TEAL)
        }
    }
}

@Composable
private fun VolumeFace() {
    val v = Player.volAsk ?: Player.status.volume
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Arc((v ?: 0) / 100f, 12f, 135f, 270f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_volume), null, Modifier.size(24.dp), tint = TEAL)
            Text(v?.toString() ?: "fisso", fontSize = if (v == null) 24.sp else 48.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Round(R.drawable.ic_minus, "Abbassa", 46.dp) { Player.volume(-Conf.step) }
                Round(R.drawable.ic_add, "Alza", 46.dp) { Player.volume(Conf.step) }
            }
        }
    }
}

@Composable
fun VolumeScreen() = Box(Modifier.fillMaxSize().background(Color.Black).crown { Player.volume(it * Conf.step) }) { VolumeFace() }

/** Primo avvio: nessun player configurato. */
@Composable
private fun Welcome(nav: NavController) = Page("MPD") {
    item { Info("Quale player vuoi comandare?") }
    item { Item("Cerca in rete", icon = R.drawable.ic_search) { nav.navigate("scan") } }
    item { Item("Aggiungi a mano", icon = R.drawable.ic_add) { Draft.new(); nav.navigate("server") } }
}
