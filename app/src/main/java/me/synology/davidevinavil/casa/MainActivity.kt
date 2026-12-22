package me.synology.davidevinavil.casa

import android.content.Intent
import android.net.Uri
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as CasaApp
    private lateinit var web: WebView
    private lateinit var cam: CamWeb
    private val nav = WebNav()
    private val pane = MutableStateFlow(Pane.WEB)
    // permesso del microfono chiesto dalle Telecamere (parla di Frigate)
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { cam.micResult(it) }
    // file scelto dalla pagina Telecamere (messaggio da far suonare alla camera)
    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { cam.fileResult(it.resultCode, it.data) }
    // blocco dell'app (AppLock.kt): conferma PIN/sequenza prima di Android 11
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) AppLock.unlocked() else AppLock.prompting = false
    }
    private fun askUnlock() = AppLock.prompt(this) { unlock.launch(it) }

    // Tema scelto in Altro → Tema: chiaro o scuro anche se il telefono e'
    // impostato diversamente. Cambia la configurazione della schermata, cosi'
    // lo seguono l'app, le pagine del relay e Frigate (prefers-color-scheme).
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val night = when (base.getSharedPreferences("clima", Context.MODE_PRIVATE).getString("theme", "auto")) {
            "light" -> Configuration.UI_MODE_NIGHT_NO
            "dark" -> Configuration.UI_MODE_NIGHT_YES
            else -> return
        }
        applyOverrideConfiguration(Configuration().apply {
            uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.on.value = app.store.diag
        // barre di sistema come il tema del telefono (icone scure sul chiaro)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        handle(intent)
        web = makeWeb(this, app.store, nav)
        cam = CamWeb(this)
        cam.askMic = { mic.launch(android.Manifest.permission.RECORD_AUDIO) }
        cam.pickFile = { files.launch(it) }
        setContent {
            ClimaTheme {
                val p by pane.collectAsState()
                Root(app, web, cam, nav, p) {
                    // dalle Telecamere alle pagine: si controlla il primo tocco (TouchFix)
                    if (pane.value == Pane.CAM && it == Pane.WEB) TouchFix.armed = true
                    pane.value = it
                }
                DiagOverlay()   // Altro → Diagnosi tocchi
                LockOverlay(::askUnlock)   // Altro → Blocco app
            }
        }
    }

    // primo tocco dopo il ritorno dalle Telecamere: vedi TouchFix
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        Diag.touch("A", ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) { TouchFix.got = false; fwd = false }
        val r = super.dispatchTouchEvent(ev)
        if (fwd) {
            TouchFix.forward(web, ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) fwd = false
        } else if (ev.actionMasked == MotionEvent.ACTION_DOWN && TouchFix.armed) {
            TouchFix.armed = false
            if (!TouchFix.got && pane.value == Pane.WEB && TouchFix.inside(web, ev)) {
                Diag.log("F inoltro alla pagina")
                fwd = true
                TouchFix.forward(web, ev)
            }
        }
        // Un gesto annullato dal sistema (indietro dal bordo, home dal fondo)
        // lascia la vista Compose della pagina in uno stato per cui il tocco
        // dopo arriva all'app ma non alla WebView (diagnosi: A giu/su senza W).
        // Il tocco dopo un annullamento si controlla sempre.
        if (ev.actionMasked == MotionEvent.ACTION_CANCEL && pane.value == Pane.WEB) TouchFix.armed = true
        return r
    }
    private var fwd = false

    // Riaprendo l'app dopo un po' (o chiudendo la tendina) la finestra torna
    // in primo piano ma il fuoco puo' restare a Compose: il primo tocco sulla
    // pagina serviva solo a riprenderlo e non apriva niente. Si ridà il fuoco
    // alla WebView e si controlla il primo tocco come dopo le Telecamere.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !::web.isInitialized || pane.value != Pane.WEB) return
        Diag.log("R ripresa, fuoco pagina " + (if (web.hasFocus()) "si" else "no"))
        TouchFix.armed = true
        if (!web.hasFocus()) web.post { web.requestFocus() }
    }
    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (ev.keyCode == KeyEvent.KEYCODE_BACK) Diag.log("K indietro " + (if (ev.action == KeyEvent.ACTION_DOWN) "giu" else "su"))
        return super.dispatchKeyEvent(ev)
    }

    // da riquadro o widget non configurati: apre le Scorciatoie
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        if (i?.getStringExtra("tab") == "SCORC") pane.value = Pane.SCORC
        // dai widget: Sensori, Termostati, Clima, una telecamera
        when (i?.getStringExtra("tab")) {
            "SENS" -> pane.value = Pane.SENS
            "TERM" -> pane.value = Pane.TERM
            "CLIMI" -> pane.value = Pane.CLIMI
        }
        i?.getStringExtra("cam")?.let { c -> window.decorView.postDelayed({ nav.openCam(c) }, 400) }
        // QR del dispositivo: login con il codice gia' scritto, o la sua
        // pagina se e' gia' fra i dispositivi (lo decide il relay)
        linkPath(i)?.let { p ->
            pane.value = Pane.WEB
            if (::web.isInitialized) web.loadUrl(Relay.BASE + p) else nav.startPath = p
        }
    }

    /** Link del relay aperto da fuori: solo l'indirizzo di un dispositivo (/<codice>). */
    private fun linkPath(i: Intent?): String? {
        if (i?.action != Intent.ACTION_VIEW) return null
        val u = i.data ?: return null
        val base = Uri.parse(Relay.BASE)
        if (u.scheme != "https" || u.host != base.host || u.port != base.port) return null
        val code = u.path?.trim('/')?.lowercase() ?: return null
        return if (Regex("[a-z0-9]{8}").matches(code)) "/$code" else null
    }

    // aggiornamento dell'app dal relay (Updater.kt): controllo una volta al
    // giorno all'apertura; dopo il permesso "installa app" si riprende da qui
    private val ms = kotlinx.coroutines.MainScope()

    override fun onStart() {
        super.onStart()
        AppLock.recents(this)
        AppLock.onStart(this, ::askUnlock)
        W1.refreshAll(this)   // widget: valori nuovi aprendo l'app
        refreshWidgets2(this)
        WearSync.push(this)   // accesso dell'orologio
        Push.ensure(this)     // notifiche push: telefono registrato presso il relay
        Upd.resume(this)
        ms.launch { Upd.auto(this@MainActivity) }
        app.fg = true
        app.ble.resume()   // tornando in primo piano: ricollega subito il clima se serve
        if (::cam.isInitialized && pane.value == Pane.CAM) cam.open()
    }

    override fun onStop() {
        app.fg = false
        AppLock.onStop(this)
        WearSync.push(this)   // sessione magari rinnovata intanto
        if (::cam.isInitialized) cam.pause()   // in secondo piano il live si ferma
        super.onStop()
    }

    override fun onDestroy() {
        web.destroy()
        cam.destroy()
        super.onDestroy()
    }
}
