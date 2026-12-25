package me.synology.davidevinavil.casa.wear

import android.content.Context
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Accesso: la sessione del relay la manda l'app Casa del telefono
 * (WearSync.kt) con il Data Layer. Si salva e si aggiorna il riquadro.
 */
class AuthListener : WearableListenerService() {
    /** Avviso dal telefono (notifica push del relay): si rilegge e si ridisegna. */
    override fun onMessageReceived(e: com.google.android.gms.wearable.MessageEvent) {
        // registro comandi chiesto dal telefono (Altro → Avanzate → Registro orologio)
        if (e.path == "/casa/diag/get" || e.path == "/casa/diag/clear") {
            val c = applicationContext
            if (e.path == "/casa/diag/clear") Diag.clear(c)
            val txt = Diag.lines(c).joinToString("\n").toByteArray()
            try { com.google.android.gms.tasks.Tasks.await(com.google.android.gms.wearable.Wearable.getMessageClient(c).sendMessage(e.sourceNodeId, "/casa/diag", txt), 5, java.util.concurrent.TimeUnit.SECONDS) } catch (x: Exception) { }
            return
        }
        if (e.path != "/casa/ping") return
        val ctx = applicationContext
        Api.prefs(ctx).edit().putLong("push_t", System.currentTimeMillis()).apply()   // per le impostazioni
        // (relay 2.7.5) lo stato nuovo e' dentro l'avviso: si mostra subito, senza richiederlo al relay
        val applied = try { Live.apply(ctx, String(e.data)) } catch (x: Exception) { false }
        // le pagine aperte rileggono subito il loro dispositivo
        android.os.Handler(android.os.Looper.getMainLooper()).post { S.tick.value++ }
        // tutto prima di uscire da qui: appena finito il sistema puo' congelare l'app,
        // e un lavoro lasciato "in sottofondo" restava fermo fino all'apertura dell'app
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(15_000) {
                // stato non contenuto nell'avviso: lo si richiede al relay solo con l'app aperta
                // (a schermo spento ogni avviso accendeva la rete: si legge alla prossima apertura)
                if (!applied && S.fg.value) {
                    S.load(ctx, withGates = true)
                    Rooms.load(ctx, S.devs.value)
                }
                Comp.refresh(ctx)
                TK.refreshAll(ctx)
                GateTile.refresh(ctx)
            }
        }
    }

    override fun onDataChanged(ev: DataEventBuffer) {
        ev.forEach { e ->
            val item = e.dataItem
            // home organizzata dal telefono
            if (item.uri.path == "/casa/hcfg/p") HomeCfg.fromPhone(applicationContext, DataMapItem.fromDataItem(item).dataMap.getString("cfg"))
            if (item.uri.path == AuthSync.PATH) DataMapItem.fromDataItem(item).dataMap.let { m ->
                AuthSync.save(applicationContext, m.getString("ck"), m.getString("who"), m.getString("acs"), m.getString("pub"), m.getString("loc")) }
        }
    }
}

object AuthSync {
    const val PATH = "/casa/auth"

    fun save(ctx: Context, ck: String?, who: String?, acs: String? = null, pub: String? = null, loc: String? = null) {
        if (ck.isNullOrBlank()) return
        val p = Api.prefs(ctx)
        // indirizzi del relay scelti sul telefono
        if ((pub != null && pub != p.getString("pub", null)) || (loc != null && loc != p.getString("loc", null))) Api.setAddr(ctx, pub, loc)
        if (acs != null) p.edit().putString("acs", acs).apply()
        val changed = p.getString("ck", "") != ck
        p.edit().putString("ck", ck).putString("who", who ?: "").apply()
        if (changed) GateTile.refresh(ctx)
    }

    /** Legge l'ultimo accesso mandato dal telefono; se non c'e' lo chiede. */
    suspend fun pull(ctx: Context): Boolean {
        try {
            val items = Wearable.getDataClient(ctx).dataItems.await()
            try {
                items.forEach { if (it.uri.path == PATH) DataMapItem.fromDataItem(it).dataMap.let { m -> save(ctx, m.getString("ck"), m.getString("who"), m.getString("acs"), m.getString("pub"), m.getString("loc")) } }
            } finally { items.release() }
        } catch (e: Exception) { }
        return Api.hasLogin(ctx)
    }

    /** Chiede al telefono di rimandare la sessione (scaduta o mancante). */
    suspend fun ask(ctx: Context): Boolean = try {
        val nodes = Wearable.getNodeClient(ctx).connectedNodes.await()
        nodes.forEach { Wearable.getMessageClient(ctx).sendMessage(it.id, "/casa/need", null).await() }
        nodes.isNotEmpty()
    } catch (e: Exception) { false }
}

/** Stato arrivato con la notifica push: aggiorna subito elenco e accessi in memoria (riquadri compresi). */
object Live {
    fun apply(ctx: android.content.Context, raw: String): Boolean {
        if (raw.isBlank()) return false
        val o = org.json.JSONObject(raw)
        val d = o.optString("d").ifBlank { return false }
        val sumRaw = o.optString("s").ifBlank { return false }
        val s = org.json.JSONObject(sumRaw)
        val p = Api.prefs(ctx)
        // elenco: il riassunto di quel dispositivo sostituisce il vecchio
        val list = org.json.JSONArray(p.getString("list", "[]"))
        var found = false
        for (i in 0 until list.length()) {
            val x = list.optJSONObject(i) ?: continue
            if (x.optString("id") == d) { x.put("sum", s); x.put("online", true); found = true }
        }
        if (!found) return false
        val raw2 = list.toString()
        p.edit().putString("list", raw2).apply()
        val devs = Api.parseList(raw2)
        // accessi: stati per pulsante
        val gRaw = o.optString("g")
        if (gRaw.isNotBlank()) Diag.log(ctx, "push con stato accessi")
        val gates = if (gRaw.isNotBlank()) {
            val st = org.json.JSONObject(gRaw)
            val old = S.parseGates(p.getString("gates", null))
            val nl = old.map { g -> if (g.dev == d && st.has(g.azione)) g.copy(stato = st.optString(g.azione), online = true) else g }
            GateTile.store(ctx, nl); nl
        } else null
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            S.devs.value = devs
            if (gates != null) S.gates.value = gates
        }
        return true
    }
}
