package me.synology.davidevinavil.mpd

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Numero da 1 a top: cursore, meno e piu' (tenuti premuti scorrono), e scritto da tastiera.
 * Il cursore ha corsa quadratica: i valori bassi, che sono i piu' usati, si scelgono con precisione.
 */
@Composable
fun NumberRow(title: String, value: Int, top: Int, key: Any, set: (Int) -> Unit) {
    var asked by remember(key) { mutableStateOf<Int?>(null) }   // chiesto e non ancora confermato
    var touch by remember(key) { mutableStateOf(false) }
    LaunchedEffect(value, touch) { if (!touch && value == asked) asked = null }
    LaunchedEffect(asked, touch) { if (asked != null && !touch) { delay(4000); asked = null } }
    val now = asked ?: value
    val live by rememberUpdatedState(now)
    val send by rememberUpdatedState(set)
    var bad by remember(key) { mutableStateOf(false) }
    fun move(d: Int) { bad = false; asked = ((asked ?: live) + d).coerceIn(1, top) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = pal.text, fontSize = 16.sp, modifier = Modifier.weight(1f))
            NumberField(title, now, top, key, bad, { bad = it }) { asked = it; set(it) }
        }
        if (bad) Text("Scrivi un numero da 1 a $top", color = Color(0xFFD0402B), fontSize = 13.sp, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StepButton(Icons.Filled.Remove, "Diminuisci", { move(-it) }) { on -> touch = on; if (!on) send(asked ?: live) }
            Slider(sqrt(now / top.toFloat()), { touch = true; bad = false; asked = Math.round(top * it * it).coerceIn(1, top) }, Modifier.weight(1f).padding(horizontal = 10.dp),
                onValueChangeFinished = { touch = false; send(asked ?: live) })
            StepButton(Icons.Filled.Add, "Aumenta", { move(it) }) { on -> touch = on; if (!on) send(asked ?: live) }
        }
    }
}

@Composable
private fun NumberField(title: String, now: Int, top: Int, key: Any, bad: Boolean, setBad: (Boolean) -> Unit, set: (Int) -> Unit) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()   // con una tastiera vera il rilascio di Invio finirebbe sulla freccia indietro
    var on by remember(key) { mutableStateOf(false) }
    var t by remember(key) { mutableStateOf(TextFieldValue("$now")) }
    LaunchedEffect(now, on) { if (!on) t = TextFieldValue("$now") }
    // tutto selezionato, cosi' quello che si scrive sostituisce; dopo il tocco, che altrimenti mette il cursore dove cade il dito
    LaunchedEffect(on) { if (on) { delay(120); t = t.copy(selection = TextRange(0, t.text.length)) } }
    fun good() = t.text.toIntOrNull()?.takeIf { it in 1..top }
    BasicTextField(t, { n -> if (n.text.length <= 4 && n.text.all(Char::isDigit)) { t = n; setBad(false) } },
        Modifier.width(76.dp).semantics { contentDescription = title }.onFocusChanged { f ->
            if (f.isFocused && !on) on = true
            // toccando altrove vale quello che c'e' scritto, se e' giusto
            if (!f.isFocused && on) { on = false; good()?.let { if (it != now) set(it) }; setBad(false) }
        },
        singleLine = true, textStyle = TextStyle(color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center), cursorBrush = SolidColor(pal.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (good() != null) scope.launch { delay(200); focus.clearFocus() } else setBad(true) }),
        decorationBox = { inner -> Box(Modifier.border(if (on) 2.dp else 1.dp, if (bad) Color(0xFFD0402B) else if (on) pal.accent else pal.sub, RoundedCornerShape(8.dp)).padding(vertical = 9.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) { inner() } })
}

/** Un tocco vale 1; tenuto premuto scorre, dopo un po' di 5 in 5. touching(false) = dito alzato, si puo' mandare. */
@Composable
private fun StepButton(icon: ImageVector, desc: String, move: (Int) -> Unit, touching: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val m by rememberUpdatedState(move)
    val touch by rememberUpdatedState(touching)
    Box(Modifier.size(44.dp).clip(CircleShape).border(1.dp, pal.sub, CircleShape)
        .semantics { contentDescription = desc; role = Role.Button; onClick { m(1); touch(false); true } }
        .pointerInput(Unit) {
            detectTapGestures(onPress = {
                var held = 0
                val run = scope.launch { delay(400); touch(true); while (true) { m(if (held < 25) 1 else 5); held++; delay(70) } }
                val up = tryAwaitRelease()
                run.cancel()
                if (held == 0 && up) m(1)
                if (held > 0 || up) touch(false)
            })
        }, contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(24.dp), tint = pal.accent) }
}
