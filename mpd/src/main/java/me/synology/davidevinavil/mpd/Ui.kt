@file:OptIn(androidx.wear.compose.foundation.ExperimentalWearFoundationApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package me.synology.davidevinavil.mpd

import android.app.RemoteInput
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rememberActiveFocusRequester
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.input.RemoteInputIntentHelper

val TEAL = Color(0xFF5DCAA5)
val TEAL_D = Color(0xFF085041)
val INK = Color(0xFF04342C)
val BG2 = Color(0xFF2C2C2C)
val GREY = Color(0xFFB3B3B3)
val RED = Color(0xFFF09595)

/** Scatti della corona, con vibrazione se attiva. step torna false se non c'e' niente da fare. */
@Composable
fun Modifier.crown(step: (Int) -> Boolean): Modifier {
    val hap = LocalHapticFeedback.current
    val fr = rememberActiveFocusRequester()
    val f by rememberUpdatedState(step)
    var acc by remember { mutableStateOf(0f) }
    return this.onRotaryScrollEvent { e ->
        acc += e.verticalScrollPixels
        val n = (acc / 48f).toInt()
        if (n != 0) { acc -= n * 48f; if (f(n) && Conf.vibra) hap.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        true
    }.focusRequester(fr).focusable()
}

/**
 * Pressione lunga recepita: una vibrazione netta, chiesta direttamente al motorino.
 * Quella "di tocco" del sistema si perde se la pagina cambia subito, o se nell'orologio e' spenta.
 */
private fun buzz(ctx: android.content.Context, ms: Long = 60, force: Int = 255) {
    try {
        val v = (if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            else @Suppress("DEPRECATION") ctx.getSystemService(android.os.Vibrator::class.java)) ?: return
        val e = android.os.VibrationEffect.createOneShot(ms, force)
        if (android.os.Build.VERSION.SDK_INT >= 33) v.vibrate(e, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_MEDIA)) else v.vibrate(e)
    } catch (e: Exception) { }
}

/** Pulsante tondo; onHold = azione tenendolo premuto (con vibrazione se attiva). */
@Composable
fun Round(@DrawableRes icon: Int, desc: String, size: Dp, bg: Color = BG2, fg: Color = Color.White, alpha: Float = 1f, holdDesc: String? = null, onHold: (() -> Unit)? = null, feel: Boolean = false, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tap = if (onHold == null) Modifier.clickable(role = Role.Button, onClickLabel = desc) { if (feel && Conf.vibra) buzz(ctx, 25, 160); onClick() }
        else Modifier.combinedClickable(role = Role.Button, onClickLabel = desc, onLongClickLabel = holdDesc,
            onLongClick = { if (Conf.vibra) buzz(ctx); onHold() }, onClick = onClick)
    Box(Modifier.size(size).clip(CircleShape).background(bg.copy(alpha = alpha)).then(tap), Alignment.Center) {
        Icon(painterResource(icon), desc, Modifier.size(size * 0.5f), tint = fg)
    }
}

/** Voce di elenco: icona, testo, eventuale seconda riga e valore a destra. now = in riproduzione (verde pieno). */
@Composable
fun Item(text: String, sub: String? = null, @DrawableRes icon: Int? = null, value: String? = null, on: Boolean = false, center: Boolean = false, tint: Color = Color.White, now: Boolean = false,
         onHold: (() -> Unit)? = null, lead: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val fg = if (now) INK else tint
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // voce scelta: un colpetto; la pressione lunga vibra piu' forte
    val pick = { if (Conf.vibra) buzz(ctx, 25, 160); onClick() }
    // tenendo premuto si vibra subito, col dito ancora giu', e parte l'azione in piu' (es. cartella → sostituisci
    // / in cima / in fondo). Dove non c'e' vale la scelta normale: se no si vibrerebbe solo al rilascio
    val tap = Modifier.combinedClickable(role = Role.Button, onClick = pick, onLongClick = { if (Conf.vibra) buzz(ctx); (onHold ?: onClick)() })
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(if (now) TEAL else if (on) TEAL_D else BG2).then(tap).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (lead != null) { lead(); Spacer(Modifier.width(10.dp)) }
        else if (icon != null) { Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (now) INK else if (on) TEAL else tint); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(text, Modifier.fillMaxWidth().then(if (now) Modifier.basicMarquee(Int.MAX_VALUE) else Modifier), fontSize = 14.sp, color = fg, fontWeight = if (now) FontWeight.Medium else FontWeight.Normal,
                maxLines = if (sub == null && !now) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = if (center) TextAlign.Center else TextAlign.Start)
            if (!sub.isNullOrBlank()) Text(sub, fontSize = 11.sp, color = if (now) INK else GREY, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), fontSize = 12.sp, color = if (now) INK else TEAL, maxLines = 1)
    }
}

@Composable
fun Info(text: String, color: Color = GREY) = Text(text, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 12.sp, color = color, textAlign = TextAlign.Center)

/** Pagina a elenco: titolo e voci; scorre con il dito e con la corona. */
@Composable
fun Page(title: String, state: ScalingLazyListState = rememberScalingLazyListState(initialCenterItemIndex = 2), content: ScalingLazyListScope.() -> Unit) {
    Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = state) }) {
        ScalingLazyColumn(Modifier.fillMaxSize(), state = state) {
            item { Text(title, Modifier.padding(bottom = 4.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium) }
            content()
        }
    }
}

/** Avviso breve sopra qualunque pagina. */
@Composable
fun Noted(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        content()
        Player.note?.let {
            Text(it, Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp, start = 34.dp, end = 34.dp).clip(RoundedCornerShape(14.dp)).background(if (Player.noteOk) TEAL_D else Color(0xFF712B13)).padding(horizontal = 12.dp, vertical = 6.dp),
                fontSize = 12.sp, color = Color(0xFFFAECE7), textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Testo libero con la tastiera (o la voce) dell'orologio. */
@Composable
fun rememberTextInput(label: String, done: (String) -> Unit): () -> Unit {
    val cb by rememberUpdatedState(done)
    val l = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.let { RemoteInput.getResultsFromIntent(it)?.getCharSequence("t")?.toString()?.replace("\n", " ")?.trim()?.let(cb) }
    }
    return {
        val i = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(i, listOf(RemoteInput.Builder("t").setLabel(label).build()))
        try { l.launch(i) } catch (e: Exception) { Player.say("tastiera non disponibile") }
    }
}

/** Chiede il permesso delle notifiche; se Android non lo mostra piu', apre le impostazioni dell'app. */
@Composable
fun rememberAskNotify(): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val first = !Conf.asked
    val l = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) Player.live()
        else if (!first) try { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))) } catch (e: Exception) { }
    }
    return { if (android.os.Build.VERSION.SDK_INT >= 33) l.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}
