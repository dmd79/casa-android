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
        if (e.path != "/casa/ping") return
        val ctx = applicationContext
        Api.prefs(ctx).edit().putLong("push_t", System.currentTimeMillis()).apply()   // per le impostazioni
        // le pagine aperte rileggono subito il loro dispositivo
        android.os.Handler(android.os.Looper.getMainLooper()).post { S.tick.value++ }
        GateTile.bg.launch {
            S.load(ctx, withGates = true)
            Rooms.load(ctx, S.devs.value)
            Comp.refresh(ctx)
            TK.refreshAll(ctx)
            GateTile.refresh(ctx)
        }
    }

    override fun onDataChanged(ev: DataEventBuffer) {
        ev.forEach { e ->
            val item = e.dataItem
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
