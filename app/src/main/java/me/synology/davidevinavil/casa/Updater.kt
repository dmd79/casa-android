package me.synology.davidevinavil.casa

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Aggiornamento dell'app Casa dal relay (relay 2.4.0).
 *
 * Davide mette la versione nuova in /share/casa/Casa.apk di Home Assistant; il
 * relay ne da' l'impronta SHA-256 (/_app/info) e il file (/_app/casa.apk), solo
 * a chi ha un account. L'app confronta l'impronta con quella del proprio APK
 * installato: diversa = c'e' una versione nuova. Niente numeri di versione da
 * ricordare: basta sostituire il file.
 *
 * Controllo automatico una volta al giorno all'apertura (barra in alto, con ×
 * torna il giorno dopo) e a mano da Altro → Aggiornamento app. L'installazione
 * la fa Android (schermata "Aggiorna"); la prima volta chiede di consentire a
 * Casa di installare app. L'installazione passa dal PackageInstaller di
 * sistema; il numero di versione cresce a ogni build di GitHub.
 */
object Upd {
    sealed class St {
        object Idle : St()
        object Checking : St()
        object Latest : St()
        data class Avail(val date: Long, val size: Long) : St()
        data class Down(val got: Long, val tot: Long) : St()
        data class Err(val msg: String) : St()
    }

    val st = MutableStateFlow<St>(St.Idle)
    /** Barra in alto: versione nuova e non nascosta oggi. */
    val banner = MutableStateFlow(false)
    private var info: JSONObject? = null
    fun hasInfo() = info != null
    /** File scaricato, in attesa del permesso "installa app" dalle impostazioni. */
    private var pending: File? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("upd", Context.MODE_PRIVATE)
    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
    fun day(t: Long): String = SimpleDateFormat("dd/MM/yyyy", Locale.ITALY).format(Date(t))

    fun installed(ctx: Context): Long = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
    } catch (e: Exception) { 0L }

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Impronta dell'APK installato (ricalcolata solo dopo un aggiornamento). */
    private fun selfHash(ctx: Context): String {
        val p = prefs(ctx)
        val at = installed(ctx)
        if (p.getLong("selfAt", -1) == at) p.getString("self", null)?.let { return it }
        val h = sha(File(ctx.applicationInfo.sourceDir))
        p.edit().putLong("selfAt", at).putString("self", h).apply()
        return h
    }

    private fun conn(path: String): HttpURLConnection =
        (URL(Relay.api() + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            // il relay 2.6.0, al controllo, scarica prima da GitHub la versione nuova
            readTimeout = 50000
            setRequestProperty("Cache-Control", "no-store")
            setRequestProperty("Connection", "close")
            Relay.cookie()?.let { if (it.isNotBlank()) setRequestProperty("Cookie", it) }
        }

    /** Controllo: manual = da Altro (mostra anche "ultima versione" ed errori). */
    suspend fun check(ctx: Context, manual: Boolean) = withContext(Dispatchers.IO) {
        if (st.value is St.Down) return@withContext
        if (manual) st.value = St.Checking
        try {
            val c = conn("/_app/info")
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            val j = JSONObject(body.ifBlank { "{}" })
            if (!j.optBoolean("ok")) {
                st.value = if (manual) St.Err(if (code == 401) "entra con il tuo account per controllare" else "nessuna versione sul relay") else St.Idle
                return@withContext
            }
            prefs(ctx).edit().putString("checked", today()).apply()
            if (j.optString("sha256") == selfHash(ctx)) { info = null; st.value = St.Latest; banner.value = false; return@withContext }
            info = j
            st.value = St.Avail(j.optLong("date"), j.optLong("size"))
            banner.value = prefs(ctx).getString("hide", "") != today()
        } catch (e: Exception) {
            st.value = if (manual) St.Err("relay non raggiungibile, riprova") else St.Idle
        }
    }

    /** All'apertura: una volta al giorno, in silenzio. */
    suspend fun auto(ctx: Context) {
        if (prefs(ctx).getString("checked", "") == today() && st.value !is St.Avail) return
        check(ctx, false)
    }

    /** × sulla barra: torna domani. */
    fun hide(ctx: Context) {
        prefs(ctx).edit().putString("hide", today()).apply()
        banner.value = false
    }

    /** Scarica Casa.apk dal relay, ne controlla l'impronta e lo passa ad Android. */
    suspend fun update(act: Activity) {
        val want = info?.optString("sha256") ?: return
        val f = withContext(Dispatchers.IO) {
            try {
                val dir = File(act.cacheDir, "upd").apply { mkdirs() }
                val f = File(dir, "Casa.apk")
                val c = conn("/_app/casa.apk")
                if (c.responseCode != 200) { c.disconnect(); throw Exception("download") }
                val tot = c.contentLengthLong.takeIf { it > 0 } ?: info?.optLong("size") ?: 0L
                var got = 0L
                st.value = St.Down(0, tot)
                c.inputStream.use { i -> f.outputStream().use { o ->
                    val b = ByteArray(64 * 1024)
                    while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); got += n; st.value = St.Down(got, tot) }
                } }
                c.disconnect()
                if (sha(f) != want) throw Exception("impronta")
                f
            } catch (e: Exception) {
                st.value = St.Err("download non riuscito, riprova")
                null
            }
        } ?: return
        st.value = St.Avail(info?.optLong("date") ?: 0, info?.optLong("size") ?: 0)
        install(act, f)
    }

    private fun install(act: Activity, f: File) {
        // prima volta: "Consenti da questa fonte" nelle impostazioni, poi si riprende (resume)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.packageManager.canRequestPackageInstalls()) {
            pending = f
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            return
        }
        pending = null
        // Installatore di sistema direttamente (PackageInstaller): niente scelta
        // dell'app con cui aprire il file, che con un installatore diverso
        // impostato come predefinito falliva ("App non installata").
        try {
            val pi = act.packageManager.packageInstaller
            val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
            pi.openSession(id).use { s ->
                s.openWrite("Casa.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                listen(act.applicationContext)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                s.commit(PendingIntent.getBroadcast(act, id, Intent(DONE).setPackage(act.packageName), flags).intentSender)
            }
        } catch (e: Exception) {
            st.value = St.Err("installazione non riuscita")
        }
    }

    private const val DONE = "me.synology.davidevinavil.casa.UPD_DONE"
    private var rcv: BroadcastReceiver? = null

    /** Esito dell'installatore: conferma dell'utente (schermata "Aggiorna") o errore. */
    private fun listen(app: Context) {
        if (rcv != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val x: Intent? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                        x?.let { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(it) }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {}   // l'app si riavvia aggiornata
                    PackageInstaller.STATUS_FAILURE_ABORTED -> st.value = St.Err("aggiornamento annullato")
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        st.value = St.Err("versione sul relay non installabile (più vecchia o firmata diversamente)")
                    else -> st.value = St.Err("installazione non riuscita" +
                        (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { ": $it" } ?: ""))
                }
            }
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(DONE), ContextCompat.RECEIVER_NOT_EXPORTED)
        rcv = r
    }

    /** Ritorno nell'app: dopo il permesso si installa il file gia' scaricato. */
    fun resume(act: Activity) {
        val f = pending ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !act.packageManager.canRequestPackageInstalls()) { pending = null; return }
        if (f.exists()) install(act, f) else pending = null
    }
}

/** Barra in basso (sopra quella delle pagine): versione nuova, Aggiorna / ×, poi l'avanzamento. */
@Composable
fun UpdBanner(act: Activity, modifier: Modifier = Modifier) {
    val show by Upd.banner.collectAsState()
    val u by Upd.st.collectAsState()
    val scope = rememberCoroutineScope()
    val down = u as? Upd.St.Down
    if (!show && down == null) return
    if (down == null && u !is Upd.St.Avail && u !is Upd.St.Err) return
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth().clip(shape)
            .background(pal.sel).border(BW, pal.accent, shape).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SvgIcon(Icons.download, pal.accent, 22.dp)
        Column(Modifier.weight(1f)) {
            when {
                down != null -> {
                    Text("Scarico l'aggiornamento…", color = pal.accent, fontSize = 15.sp)
                    val mb = { b: Long -> "%.1f".format(java.util.Locale.ITALY, b / 1048576.0) }
                    Text(if (down.tot > 0) "${mb(down.got)} di ${mb(down.tot)} MB" else "${mb(down.got)} MB", color = pal.muted, fontSize = 12.sp)
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(pal.border)) {
                        val f = if (down.tot > 0) (down.got.toFloat() / down.tot).coerceIn(0f, 1f) else 0f
                        Box(Modifier.fillMaxWidth(f).height(5.dp).background(pal.accent))
                    }
                }
                u is Upd.St.Err -> {
                    Text("Aggiornamento dell'app", color = pal.accent, fontSize = 15.sp)
                    Text((u as Upd.St.Err).msg, color = pal.bad, fontSize = 12.sp)
                }
                else -> {
                    Text("Aggiornamento dell'app", color = pal.accent, fontSize = 15.sp)
                    Text("versione del " + Upd.day((u as Upd.St.Avail).date), color = pal.muted, fontSize = 12.sp)
                }
            }
        }
        if (down == null) {
            if (u is Upd.St.Avail || (u is Upd.St.Err && Upd.hasInfo())) Text(if (u is Upd.St.Err) "Riprova" else "Aggiorna", color = pal.onAccent, fontSize = 14.sp,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(pal.accent)
                    .clickable { scope.launch { Upd.update(act) } }.padding(horizontal = 14.dp, vertical = 8.dp))
            Text("×", color = pal.muted, fontSize = 22.sp,
                modifier = Modifier.clickable { Upd.hide(act) }.padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}
