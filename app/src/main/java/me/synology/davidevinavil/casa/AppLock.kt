package me.synology.davidevinavil.casa

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Blocco dell'app (Altro → Blocco app), facoltativo e per telefono.
 *
 * Con il blocco acceso, all'apertura (o tornando dopo 1 o 5 minuti) la
 * schermata e' coperta finche' non si sblocca con lo sblocco del telefono:
 * impronta o volto, altrimenti PIN o sequenza (BiometricPrompt di sistema;
 * prima di Android 11 la conferma delle credenziali del telefono). Riquadri
 * rapidi, widget e Bluetooth dei cancelli non passano da qui.
 * "A ogni apertura" lascia 5 secondi: tornando dal selettore di file o dal
 * permesso di un'altra schermata non si richiude subito.
 */
object AppLock {
    /** Modi: "off", "0" (a ogni apertura), "60", "300" (secondi in secondo piano). */
    val MODES = listOf(
        "off" to ("Spento" to "l'app si apre subito"),
        "0" to ("A ogni apertura" to "anche tornando dopo pochi secondi"),
        "60" to ("Dopo 1 minuto" to "se resta chiusa o in secondo piano per più di 1 minuto"),
        "300" to ("Dopo 5 minuti" to "se resta chiusa o in secondo piano per più di 5 minuti"),
    )

    val locked = MutableStateFlow(false)
    private var bgAt = 0L
    private var started = false
    /** Finestra di sblocco aperta: le sue pause non contano come uscita dall'app. */
    var prompting = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("clima", Context.MODE_PRIVATE)
    fun mode(ctx: Context): String = prefs(ctx).getString("lock", "off") ?: "off"
    fun label(ctx: Context): String = MODES.firstOrNull { it.first == mode(ctx) }?.second?.first?.lowercase() ?: "spento"

    /** Il telefono ha uno sblocco (PIN, sequenza, password): senza, il blocco non si accende. */
    fun canLock(ctx: Context): Boolean =
        ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun setMode(act: Activity, m: String) {
        prefs(act).edit().putString("lock", m).apply()
        recents(act)
        if (m == "off") locked.value = false
    }

    /** Anteprima nelle app recenti nascosta col blocco acceso (Android 13 e successivi). */
    fun recents(act: Activity) {
        if (Build.VERSION.SDK_INT >= 33) act.setRecentsScreenshotEnabled(mode(act) == "off")
    }

    fun onStop(act: Activity) {
        if (prompting) return
        bgAt = SystemClock.elapsedRealtime()
        // "a ogni apertura": la copertura c'e' gia' quando si torna
        if (mode(act) == "0") locked.value = true
    }

    fun onStart(act: Activity, ask: () -> Unit) {
        if (prompting) return
        val m = mode(act)
        if (m == "off") { locked.value = false; started = true; return }
        val wait = (m.toLongOrNull() ?: 0L).coerceAtLeast(5L) * 1000
        val need = !started || bgAt == 0L || SystemClock.elapsedRealtime() - bgAt >= wait
        started = true
        // la finestra di sblocco a schermata gia' visibile
        if (need) { locked.value = true; act.window.decorView.post { ask() } } else locked.value = false
    }

    fun unlocked() { prompting = false; locked.value = false }

    /** Finestra di sistema per lo sblocco. */
    fun prompt(act: Activity, credential: (android.content.Intent) -> Unit) {
        if (prompting) return
        if (!canLock(act)) { unlocked(); return }
        prompting = true
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                BiometricPrompt.Builder(act).setTitle("Sblocca Casa")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build()
                    .authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) = unlocked()
                        override fun onAuthenticationError(code: Int, msg: CharSequence) { prompting = false }
                    })
                return
            } catch (e: Exception) { prompting = false }
        }
        @Suppress("DEPRECATION")
        val i = act.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent("Sblocca Casa", null)
        if (i == null) { unlocked(); return }
        prompting = true
        credential(i)
    }
}

/** Copertura sopra tutta l'app finche' e' bloccata. */
@Composable
fun LockOverlay(onUnlock: () -> Unit) {
    val l by AppLock.locked.collectAsState()
    if (!l) return
    val none = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(pal.bg).clickable(interactionSource = none, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(84.dp).clip(CircleShape).border(2.dp, pal.accent, CircleShape), contentAlignment = Alignment.Center) {
                SvgIcon(Icons.lock, pal.accent, 40.dp)
            }
            Text("Casa è bloccata", color = pal.text, fontSize = 19.sp)
            Text("Impronta, volto, PIN o sequenza: lo sblocco del telefono", color = pal.muted, fontSize = 13.sp,
                textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 48.dp))
            Text("Sblocca", color = pal.accent, fontSize = 15.sp,
                modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, pal.border, RoundedCornerShape(18.dp))
                    .clickable { onUnlock() }.padding(horizontal = 18.dp, vertical = 9.dp))
        }
    }
}
