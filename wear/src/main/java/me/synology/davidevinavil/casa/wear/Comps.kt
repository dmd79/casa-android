package me.synology.davidevinavil.casa.wear

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import kotlinx.coroutines.launch

/**
 * Complicazioni del quadrante: Accesso (un tocco apre), Sensore, Termostato,
 * Clima (tocco: la sua pagina) e Accessi aperti. Per Accesso, Sensore,
 * Termostato e Clima si sceglie quale quando la si mette sul quadrante
 * (CompConfigActivity). Valori dall'ultima lettura; se vecchia si rilegge.
 */
abstract class CasaComp : SuspendingComplicationDataSourceService() {
    abstract val kind: Char   // g, s, t, a, o (aperti)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val ctx = applicationContext
        Comp.freshen(ctx)
        if (!Api.hasLogin(ctx)) return text(ctx, "Casa", "accedi", null, null)
        val p = Api.prefs(ctx)
        val gates = S.parseGates(p.getString("gates", null))
        val devs = Api.cachedList(ctx)
        val id = request.complicationInstanceId
        if (kind == 'o') {
            val n = gates.count { it.stato == "aperto" }
            // tutti chiusi: niente sul quadrante
            if (n == 0) return NoDataComplicationData()
            return text(ctx, if (n == 1) "1 aperto" else "$n aperti", null, R.drawable.g_cancello_o, open(ctx, "", id))
        }
        val all = homeItems(gates, devs).filter { it.key[0] == kind }
        val h = all.firstOrNull { it.key == p.getString("comp_$id", null) } ?: all.firstOrNull() ?: return NoDataComplicationData()
        val k = h.key.substring(2)
        return when (kind) {
            'g' -> {
                val g = gates.firstOrNull { it.key == k }
                // disegno aperto o chiuso, come lo stato
                text(ctx, g?.stato ?: h.label, if (g?.stato != null) h.label else null, gateRes(g?.azione ?: "", CasaTile.gateOpen(ctx, g)), tap(ctx, k, id))
            }
            't' -> {
                val d = devs?.firstOrNull { it.id == k }
                text(ctx, f1(d?.cur) + "°", h.label, if (d?.flame == true) R.drawable.t_flame else null, open(ctx, h.route, id))
            }
            'a' -> {
                val d = devs?.firstOrNull { it.id == k }
                val m = d?.mode?.lowercase().orEmpty().let { if (it == "heat_cool") "auto" else if (it == "fan_only") "fan" else it }
                val room = p.getString("room_$k", "")!!.split("|").getOrNull(0)?.toDoubleOrNull()
                text(ctx, f1(room ?: d?.cur) + "°", if (m.isBlank() || m == "off") "off" else acModeLabel(m).substringAfter(" ").lowercase(), null, open(ctx, h.route, id))
            }
            else -> {
                val d = devs?.firstOrNull { it.id == k }
                text(ctx, f1(d?.cur) + "°", d?.hum?.let { f1(it) + "%" } ?: h.label, null, open(ctx, "", id))
            }
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = when (kind) {
        'g' -> text(this, "chiuso", "Garage", R.drawable.g_garage, null)
        'o' -> text(this, "1 aperto", null, R.drawable.g_cancello, null)
        'a' -> text(this, "21,6°", "freddo", null, null)
        't' -> text(this, "22,4°", "Termostato", R.drawable.t_flame, null)
        else -> text(this, "4,2°", "88,1%", null, null)
    }

    private fun text(ctx: Context, t: String, title: String?, icon: Int?, tap: PendingIntent?): ComplicationData =
        ShortTextComplicationData.Builder(PlainComplicationText.Builder(t).build(), PlainComplicationText.Builder(listOfNotNull(title, t).joinToString(" ")).build())
            .apply { if (title != null) setTitle(PlainComplicationText.Builder(title).build()) }
            .apply { if (icon != null) setMonochromaticImage(MonochromaticImage.Builder(Icon.createWithResource(ctx, icon)).build()) }
            .apply { if (tap != null) setTapAction(tap) }
            .build()

    /** Tocco sull'accesso: apre subito (come il riquadro Accessi). */
    private fun tap(ctx: Context, key: String, id: Int) = PendingIntent.getActivity(ctx, 1000 + id,
        Intent(ctx, TapActivity::class.java).putExtra("k", key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun open(ctx: Context, route: String, id: Int) = PendingIntent.getActivity(ctx, 2000 + id,
        Intent(ctx, MainActivity::class.java).apply { if (route.isNotBlank()) putExtra("open", route) }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

class GateComp : CasaComp() { override val kind = 'g' }
class OpenComp : CasaComp() { override val kind = 'o' }
class SensComp : CasaComp() { override val kind = 's' }
class ThermoComp : CasaComp() { override val kind = 't' }
class AcComp : CasaComp() { override val kind = 'a' }

object Comp {
    private val all = listOf(GateComp::class.java, OpenComp::class.java, SensComp::class.java, ThermoComp::class.java, AcComp::class.java)

    // complicazioni tolte (non usate, e rileggevano dal relay di continuo): niente da aggiornare
    fun refresh(ctx: Context) {
        return
        for (c in all) try { ComplicationDataSourceUpdateRequester.create(ctx, ComponentName(ctx, c)).requestUpdateAll() } catch (e: Exception) { }
    }

    /**
     * Valori di piu' di 14 minuti: si rileggono (anche gli Accessi) e si ridisegna.
     * Cancelli e clima cambiati arrivano gia' con la notifica push, senza rete:
     * questa rilettura serve solo per le temperature (prima ogni minuto: batteria).
     */
    fun freshen(ctx: Context) {
        val p = Api.prefs(ctx)
        if (!Api.hasLogin(ctx) || System.currentTimeMillis() - p.getLong("comp_t", 0) < 14 * 60_000L) return
        p.edit().putLong("comp_t", System.currentTimeMillis()).apply()
        Urgent.run(ctx, "comp") {
            S.load(ctx, withGates = true)
            Rooms.load(ctx, S.devs.value)
            refresh(ctx)
            TK.refreshAll(ctx)
        }
    }
}

/** Scelta di quale accesso, sensore, termostato o clima mostra la complicazione. */
class CompConfigActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getIntExtra("android.support.wearable.complications.EXTRA_CONFIG_COMPLICATION_ID", -1)
        val comp: ComponentName? = if (android.os.Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra("android.support.wearable.complications.EXTRA_CONFIG_PROVIDER_COMPONENT", ComponentName::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra("android.support.wearable.complications.EXTRA_CONFIG_PROVIDER_COMPONENT")
        val kind = when (comp?.className?.substringAfterLast('.')) { "GateComp" -> 'g'; "SensComp" -> 's'; "ThermoComp" -> 't'; "AcComp" -> 'a'; else -> 'g' }
        val p = Api.prefs(this)
        val items = homeItems(S.parseGates(p.getString("gates", null)), Api.cachedList(this)).filter { it.key[0] == kind }
        setResult(RESULT_OK)   // senza scelta: il primo
        setContent {
            MaterialTheme {
                CenterScroll {
                    run { ListHeader { Text(when (kind) { 'g' -> "Quale accesso"; 's' -> "Quale sensore"; 't' -> "Quale termostato"; else -> "Quale clima" }) } }
                    if (items.isEmpty()) run { Text("Apri prima Casa sull'orologio", color = GREY) }
                    items.forEach { h ->
                        Chip(onClick = {
                            p.edit().putString("comp_$id", h.key).apply()
                            setResult(RESULT_OK)
                            Comp.refresh(applicationContext)
                            finish()
                        }, modifier = Modifier.fillMaxWidth(), label = { Text(h.label) }, colors = androidx.wear.compose.material.ChipDefaults.chipColors(backgroundColor = BG2))
                    }
                }
            }
        }
    }
}
