package me.synology.davidevinavil.casa.wear

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
 * Aggiornamento dell'app dell'orologio dal relay (relay 2.6.0), come quella
 * del telefono: il relay da' impronta e file di CasaWear.apk (/_app/info?w=1,
 * /_app/casawear.apk); impronta diversa da quella installata = versione nuova.
 * Controllo una volta al giorno aprendo l'app, e a mano in fondo all'elenco.
 * La prima volta l'orologio chiede di consentire a Casa di installare app.
 */
object Upd {
    /** testo sotto "Aggiornamento app"; avail = c'e' una versione nuova */
    val msg = mutableStateOf<String?>(null)
    val avail = mutableStateOf(false)
    val busy = mutableStateOf(false)
    // quando e' partito il lavoro in corso: oltre 3 minuti si considera bloccato e un tocco riparte da capo
    private var busyT = 0L
    // il lavoro gira fuori dalle schermate: uscendo da una pagina non resta a meta' (e bloccato)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    /** Da usare nei tocchi al posto di tap(): continua anche se si cambia pagina. */
    fun start(act: Activity) { scope.launch { try { tap(act) } catch (e: Exception) { busy.value = false; msg.value = "aggiornamento non riuscito, riprova" } } }
    private var want: String? = null
    /** conferma chiesta dal sistema: la apriamo dall'app (dal ricevitore Android 14+ la blocca) */
    private var confirm: Intent? = null
    private var confirmT = 0L
    private var act: java.lang.ref.WeakReference<Activity>? = null
    private var pending: File? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("upd", Context.MODE_PRIVATE)
    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun selfHash(ctx: Context): String {
        val p = prefs(ctx)
        val at = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L }
        if (p.getLong("selfAt", -1) == at) p.getString("self", null)?.let { return it }
        val h = sha(File(ctx.applicationInfo.sourceDir))
        p.edit().putLong("selfAt", at).putString("self", h).apply()
        return h
    }

    private fun conn(ctx: Context, path: String) = (URL(Api.base(ctx) + path).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000; readTimeout = 50000   // il relay prima scarica da GitHub
        setRequestProperty("Cache-Control", "no-store")
        Api.cookie(ctx).let { if (it.isNotBlank()) setRequestProperty("Cookie", it) }
    }

    suspend fun check(ctx: Context, manual: Boolean) = withContext(Dispatchers.IO) {
        if (busy.value && System.currentTimeMillis() - busyT > 180_000) busy.value = false
        if (busy.value) return@withContext
        if (manual) msg.value = "controllo…"
        try {
            val c = conn(ctx, "/_app/info?w=1")
            val code = c.responseCode
            val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            val j = JSONObject(body.ifBlank { "{}" })
            if (!j.optBoolean("ok")) {
                if (manual) msg.value = if (code == 401) "apri Casa sul telefono" else "nessuna versione sul relay"
                return@withContext
            }
            prefs(ctx).edit().putString("checked", today()).apply()
            if (j.optString("sha256") == selfHash(ctx)) { want = null; avail.value = false; msg.value = "ultima versione ✓"; return@withContext }
            want = j.optString("sha256")
            avail.value = true
            msg.value = "versione nuova: tocca per aggiornare"
        } catch (e: Exception) { if (manual) msg.value = "relay non raggiungibile" }
    }

    suspend fun auto(ctx: Context) {
        if (prefs(ctx).getString("checked", "") == today()) return
        check(ctx, false)
    }

    /** Tocco su "Aggiornamento app": controlla, oppure scarica e installa. */
    suspend fun tap(act: Activity) {
        this.act = java.lang.ref.WeakReference(act)
        // il sistema aspetta la conferma: un tocco la apre
        // (vale 2 minuti e una volta sola: una conferma vecchia non deve bloccare i tentativi dopo)
        val c = confirm
        confirm = null
        if (c != null && System.currentTimeMillis() - confirmT < 120_000) {
            try { act.startActivity(c); return } catch (e: Exception) { }
        }
        if (busy.value && System.currentTimeMillis() - busyT > 180_000) busy.value = false
        if (busy.value) return
        if (!avail.value || want == null) { check(act, true); return }
        busy.value = true; busyT = System.currentTimeMillis()
        // il file passa dal Wi-Fi dell'orologio se c'e' (dal Bluetooth del telefono e' lento)
        msg.value = "scarico…"
        val wf = Wifi.get(act, "aggiornamento app", 6000)
        val f = withContext(Dispatchers.IO) {
            try {
                val f = File(File(act.cacheDir, "upd").apply { mkdirs() }, "CasaWear.apk")
                val c = try { wf?.open(act, "/_app/casawear.apk", 6000, 50000)?.also { if (it.responseCode != 200) throw Exception() } } catch (e: Exception) { null }
                    ?: conn(act, "/_app/casawear.apk")
                if (c.responseCode != 200) throw Exception()
                val tot = c.contentLengthLong
                var got = 0L
                c.inputStream.use { i -> f.outputStream().use { o ->
                    val b = ByteArray(64 * 1024)
                    while (true) {
                        // a file completo ci si ferma (senza aspettare che il relay chiuda la connessione)
                        if (tot > 0 && got >= tot) break
                        val n = i.read(b, 0, if (tot > 0) minOf(b.size.toLong(), tot - got).toInt() else b.size); if (n < 0) break
                        o.write(b, 0, n); got += n
                        msg.value = if (tot > 0) "scarico… ${got * 100 / tot}%" else "scarico…"
                    }
                } }
                if (sha(f) != want) throw Exception()
                f
            } catch (e: Exception) { msg.value = "download non riuscito, riprova"; null }
            finally { wf?.release() }
        }
        if (f == null) { busy.value = false; return }
        msg.value = "controllo il file…"
        install(act, f)
    }

    private suspend fun install(act: Activity, f: File) {
        if (!act.packageManager.canRequestPackageInstalls()) {
            busy.value = false
            pending = f
            msg.value = "consenti a Casa di installare app, poi torna qui"
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))) }
            catch (e: Exception) { msg.value = "consenti l'installazione: Impostazioni → App → Casa" }
            return
        }
        pending = null
        msg.value = "installo…"
        busy.value = true; busyT = System.currentTimeMillis()
        val ok = withContext(Dispatchers.IO) {
            try {
                val pi = act.packageManager.packageInstaller
                // installazioni rimaste a meta' (un tentativo precedente bloccato): via, se no la nuova resta in coda
                pi.mySessions.forEach { try { pi.abandonSession(it.sessionId) } catch (e: Exception) { } }
                val sp = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(act.packageName)
                    // aggiornando se stessa non serve la conferma (dopo il primo aggiornamento fatto da qui)
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = pi.createSession(sp)
                pi.openSession(id).use { s ->
                    s.openWrite("CasaWear.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                    listen(act.applicationContext)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(act, id, Intent(DONE).setPackage(act.packageName), flags).intentSender)
                }
                true
            } catch (e: Exception) { false }
        }
        if (!ok) { msg.value = "installazione non riuscita, riprova"; busy.value = false; return }
        // se il sistema non risponde entro un minuto si sblocca tutto e si puo' riprovare
        kotlinx.coroutines.delay(60_000)
        if (busy.value && confirm == null) { busy.value = false; msg.value = "nessuna risposta dall'installazione: tocca per riprovare" }
    }

    /** Ritorno nell'app dopo il permesso: si installa il file gia' scaricato. */
    fun resume(act: Activity) {
        val f = pending ?: return
        if (!act.packageManager.canRequestPackageInstalls()) return
        if (f.exists()) kotlinx.coroutines.MainScope().launch { install(act, f) } else pending = null
    }

    private const val DONE = "me.synology.davidevinavil.casa.wear.UPD_DONE"
    private var rcv: BroadcastReceiver? = null

    private fun listen(app: Context) {
        if (rcv != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val x: Intent? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                        // si apre dalla schermata dell'app (in primo piano); se non si puo', un tocco su "Aggiornamento app"
                        confirm = x; confirmT = System.currentTimeMillis()
                        busy.value = false
                        msg.value = "tocca per confermare l'aggiornamento"
                        val a = act?.get()
                        if (x != null && a != null && !a.isFinishing) try { a.startActivity(x) } catch (e: Exception) { }
                    }
                    PackageInstaller.STATUS_SUCCESS -> { confirm = null; busy.value = false; msg.value = "aggiornata ✓" }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> { confirm = null; busy.value = false; msg.value = "aggiornamento annullato" }
                    else -> { confirm = null; busy.value = false; msg.value = "installazione non riuscita" + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { ": $it" } ?: "") }
                }
            }
        }
        ContextCompat.registerReceiver(app, r, IntentFilter(DONE), ContextCompat.RECEIVER_NOT_EXPORTED)
        rcv = r
    }
}
