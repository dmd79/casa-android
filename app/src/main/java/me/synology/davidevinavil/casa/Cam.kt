package me.synology.davidevinavil.casa

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

/**
 * Telecamere: la pagina Telecamere del relay (/frigate/_casa/cam), in una
 * WebView sua. Cambiando scheda il live resta li' (si ferma soltanto); dopo
 * qualche minuto lontano si chiude, per non consumare dati in rete mobile.
 * Il video a schermo intero va in orizzontale senza barre; le esportazioni
 * si scaricano in Download.
 */
class CamWeb(private val act: Activity) {
    private var view: WebView? = null
    private var full: View? = null
    private var fullCb: WebChromeClient.CustomViewCallback? = null
    private var oldOrient = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    /** Pagina caricata (live aperto o ricordato). */
    var loaded = false
        private set

    val web: WebView get() = view ?: make().also { view = it }

    /**
     * Punto della cronologia da cui e' cominciata questa visita: indietro
     * torna fra le pagine di Frigate solo fino a qui, poi alla scheda di prima
     * (prima, aperta una telecamera dalla Plancia, indietro portava a quella
     * aperta la volta precedente).
     */
    private var entry = 0
    /**
     * Telecamera aperta dal suo riquadro (Plancia): indietro torna subito alla
     * scheda di prima. Mentre il live si collega Frigate aggiunge da solo
     * pagine alla cronologia, e indietro le ripercorreva (serviva premerlo due
     * volte se l'immagine non era ancora arrivata).
     */
    var direct = false
        private set
    private fun idx(): Int = try { web.copyBackForwardList().currentIndex } catch (e: Exception) { -1 }
    private fun go(u: String) {
        entry = if (web.url == u) idx() else idx() + 1
        web.loadUrl(u)
    }

    /** Quando si e' lasciata la scheda (0 = aperta). */
    private var pausedAt = 0L

    fun open() {
        web.onResume()
        val away = if (pausedAt > 0) System.currentTimeMillis() - pausedAt else 0L
        pausedAt = 0
        // lontano poco: il video riprende; di piu': go2rtc nel frattempo ha
        // chiuso il live e il video restava fermo sull'ultima immagine, si ricarica
        if (loaded && away > RELOAD_MS) view?.reload() else view?.evaluateJavascript(RESUME, null)
        if (!loaded) { loaded = true; direct = false; go(START) }
    }

    /** Una telecamera sola (riquadro della Plancia): il suo live nella pagina del relay. */
    fun openAt(name: String) {
        if (full != null) hideFull()
        web.onResume()
        pausedAt = 0          // la telecamera si apre da capo: niente ricarica in open()
        loaded = true
        direct = true
        go("$START#$name")
    }

    /** Tocco su Telecamere nella barra: sempre tutte le camere, non l'ultima pagina aperta. */
    fun home() {
        if (full != null) hideFull()
        val w = view ?: return
        direct = false
        if (loaded && w.url != START) go(START) else entry = idx()
    }

    /** Scheda lasciata: si ferma il video, la pagina resta. */
    /**
     * Scheda lasciata (o app in secondo piano): audio e video si fermano
     * subito e il microfono si spegne. onPause della WebView non ferma l'audio
     * (col live in WebRTC, quello del microfono, continuava a sentirsi sulla
     * Plancia). Tornando il video riparte; il microfono si riaccende col suo tasto.
     */
    fun pause() {
        pausedAt = System.currentTimeMillis()
        view?.evaluateJavascript(PAUSE, null)
        view?.onPause()
    }

    /** Lontano da un po': si chiude il live (la prossima volta si ricarica). */
    fun close() {
        if (!loaded) return
        loaded = false
        view?.loadUrl("about:blank")
        view?.clearHistory()
    }

    /** Indietro: esce dallo schermo intero, poi indietro dentro Frigate. */
    fun back(): Boolean {
        if (full != null) { hideFull(); return true }
        val w = view ?: return false
        if (direct) return false
        if (w.canGoBack() && w.url?.startsWith(FRIGATE) == true && idx() > entry) {
            // non si torna sulla pagina vuota della chiusura
            val prev = w.copyBackForwardList().let { l -> l.getItemAtIndex(l.currentIndex - 1)?.url }
            if (prev != null && prev != "about:blank") { w.goBack(); return true }
        }
        return false
    }

    fun destroy() { view?.destroy(); view = null }

    /**
     * Microfono per la comunicazione bidirezionale di Frigate: la pagina lo
     * chiede, Android chiede il permesso all'utente (una volta), poi la
     * WebView lo riceve. [askMic] apre la richiesta di Android (MainActivity).
     */
    var askMic: () -> Unit = {}

    /** Scelta di un file per la pagina (MainActivity apre il selettore di Android). */
    var pickFile: (android.content.Intent) -> Unit = {}
    private var fileCb: ValueCallback<Array<Uri>>? = null
    fun fileResult(code: Int, data: android.content.Intent?) {
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(code, data))
        fileCb = null
    }
    private var micReq: PermissionRequest? = null

    /** Risposta alla richiesta di Android. */
    fun micResult(ok: Boolean) {
        val r = micReq ?: return
        micReq = null
        if (ok) r.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else r.deny()
    }

    private fun onMic(r: PermissionRequest) {
        val o = r.origin
        // solo Frigate passato dal relay, e solo il microfono
        if ("${o.scheme}://${o.authority}" != Relay.BASE || PermissionRequest.RESOURCE_AUDIO_CAPTURE !in r.resources) { r.deny(); return }
        if (ContextCompat.checkSelfPermission(act, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            r.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            micReq?.deny()
            micReq = r
            askMic()
        }
    }

    private fun hideFull() {
        val v = full ?: return
        (act.window.decorView as ViewGroup).removeView(v)
        full = null
        act.requestedOrientation = oldOrient
        WindowCompat.getInsetsController(act.window, act.window.decorView).show(WindowInsetsCompat.Type.systemBars())
        fullCb?.onCustomViewHidden()
        fullCb = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun make(): WebView = WebView(act).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // il live di Frigate parte da solo (senza audio finche' non lo si accende)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.textZoom = 100
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        setBackgroundColor(if (isNight(act)) 0xFF0D0D0D.toInt() else 0xFFF4F3EF.toInt())

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if ("${u.scheme}://${u.authority}" == Relay.BASE) {
                    // un video esportato non si apre nella WebView: si scarica
                    if (u.path?.startsWith("/frigate/exports/") == true) {
                        download(u.toString(), v.settings.userAgentString, null, "video/mp4"); return true
                    }
                    // foto a risoluzione piena delle impostazioni della camera
                    if (u.path?.startsWith("/frigate/_casa/snap/") == true) {
                        download(u.toString(), v.settings.userAgentString, null, "image/jpeg"); return true
                    }
                    return false
                }
                // link esterni: fuori dall'app
                try { act.startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                return true
            }

            override fun onPageFinished(v: WebView, url: String?) {
                CookieManager.getInstance().flush()
                v.evaluateJavascript(MIC_HOOK, null)
            }

            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                if (!r.isForMainFrame) return
                loaded = false
                v.loadDataWithBaseURL(null, offline(), "text/html", "utf-8", null)
            }
        }

        // Esportazioni (pagina Telecamere): "Scarica" salva il video in Download
        setDownloadListener { url, ua, cd, mime, _ -> download(url, ua, cd, mime) }

        webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(v: View, cb: CustomViewCallback) {
                if (full != null) { cb.onCustomViewHidden(); return }
                full = v; fullCb = cb
                v.setBackgroundColor(Color.BLACK)
                (act.window.decorView as ViewGroup).addView(v, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                oldOrient = act.requestedOrientation
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                WindowCompat.getInsetsController(act.window, act.window.decorView).apply {
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
            }

            override fun onHideCustomView() = hideFull()

            override fun onPermissionRequest(r: PermissionRequest) = onMic(r)

            // "Scegli un file audio" nelle impostazioni della camera
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try { pickFile(p.createIntent()); true } catch (e: Exception) { fileCb = null; false }
            }
        }
    }

    /**
     * Download col gestore di Android (notifica, cartella Download), coi
     * cookie del relay e di Frigate di questa WebView. Solo dal relay.
     */
    private fun download(url: String, ua: String?, cd: String?, mime: String?) {
        val u = Uri.parse(url)
        if ("${u.scheme}://${u.authority}" != Relay.BASE) return
        try {
            val name = URLUtil.guessFileName(url, cd, mime)
            val r = DownloadManager.Request(u)
                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                .setTitle(name)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            if (!ua.isNullOrEmpty()) r.addRequestHeader("User-Agent", ua)
            if (!mime.isNullOrEmpty()) r.setMimeType(mime)
            (act.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
            Toast.makeText(act, "Scarico $name in Download", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(act, "Download non riuscito", Toast.LENGTH_SHORT).show()
        }
    }

    private fun offline() = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{background:#0d0d0d;color:#f2f0eb;font-family:sans-serif;display:flex;flex-direction:column;align-items:center;justify-content:center;height:90vh;margin:0 24px;text-align:center}
p{color:#b3afa8;font-size:17px;line-height:1.5}button{margin-top:20px;border:0;border-radius:30px;padding:16px 40px;font-size:20px;background:#2fc0ff;color:#0d0d0d}</style></head>
<body><h2 style="font-weight:400">Telecamere non raggiungibili</h2><p>Controlla la connessione e che Frigate sia avviato.</p>
<button onclick="location.href='$START'">Riprova</button></body></html>"""

    companion object {
        /** Tiene da parte i microfoni aperti dalla pagina (comunicazione bidirezionale), per spegnerli uscendo. */
        private const val MIC_HOOK = "(function(){var m=navigator.mediaDevices;if(!m||m.__casa)return;m.__casa=1;window.__casaMic=[];var g=m.getUserMedia.bind(m);m.getUserMedia=function(c){return g(c).then(function(s){window.__casaMic.push(s);return s;});};})()"
        /** Uscendo: video in pausa e muti, microfoni spenti. */
        private const val PAUSE = "(function(){document.querySelectorAll('video,audio').forEach(function(v){try{if(v.dataset.casaM===undefined)v.dataset.casaM=v.muted?'1':'0';v.muted=true;v.pause();}catch(e){}});(window.__casaMic||[]).forEach(function(s){s.getTracks().forEach(function(t){t.stop();});});window.__casaMic=[];})()"
        /** Tornando: video di nuovo in riproduzione, con l'audio come prima. */
        private const val RESUME = "(function(){document.querySelectorAll('video,audio').forEach(function(v){try{if(v.dataset.casaM!==undefined){v.muted=v.dataset.casaM==='1';delete v.dataset.casaM;}var p=v.play();if(p&&p.catch)p.catch(function(){});}catch(e){}});})()"
        /** Pagina Telecamere del relay (tutte le camere; #camera = una sola). */
        val START = Relay.BASE + "/frigate/_casa/cam"
        /** Tutto quello che sta sotto Frigate (la pagina del relay e quella di Frigate). */
        val FRIGATE = Relay.BASE + "/frigate/"
        /** Lontano dalla scheda per piu' di cosi': il live si chiude. */
        const val KEEP_MS = 120_000L
        /** Lontano dalla scheda per piu' di cosi': tornando la pagina si ricarica. */
        const val RELOAD_MS = 20_000L
    }
}

@Composable
fun CamPane(cam: CamWeb, visible: Boolean) {
    // aperta: si carica (la prima volta) e riparte; lasciata: si ferma, e dopo
    // un po' si chiude
    LaunchedEffect(visible) {
        if (visible) cam.open()
        else if (cam.loaded) { cam.pause(); delay(CamWeb.KEEP_MS); cam.close() }
    }
    if (!visible && !cam.loaded) return
    // Nascosta va sotto alle altre: in Compose i tocchi vanno alla vista piu'
    // in alto anche se e' invisibile. Tornando con "indietro" dalle Telecamere
    // alla Plancia, la WebView delle telecamere (nascosta ma sopra) prendeva il
    // primo tocco e serviva toccare due volte.
    AndroidView(modifier = Modifier.fillMaxSize().zIndex(if (visible) 1f else -1f), factory = {
        (cam.web.parent as? ViewGroup)?.removeView(cam.web)
        Diag.watch(cam.web, "C")
        cam.web
    }, update = {
        it.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        // il fuoco a questa WebView (era della pagina): primo tocco subito valido
        if (visible && !it.hasFocus()) it.post { it.requestFocus() }
    })
}
