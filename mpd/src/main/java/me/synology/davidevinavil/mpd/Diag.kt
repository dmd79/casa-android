package me.synology.davidevinavil.mpd

import android.content.Context

/**
 * Registro dell'orologio (ultime 150 righe): quando l'app chiede il Wi-Fi,
 * per cosa e per quanto lo tiene. Si legge dall'app MPD del telefono
 * (Impostazioni > Registro orologio) con i messaggi /mpd/diag/get e clear.
 */
object Diag {
    private val fmt = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ITALY)
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("diag", Context.MODE_PRIVATE)
    @Synchronized fun log(ctx: Context, s: String) {
        try {
            val p = p(ctx)
            val l = (p.getString("l", "") ?: "").split('\n').filter { it.isNotBlank() }.takeLast(149) + (fmt.format(java.util.Date()) + "  " + s)
            p.edit().putString("l", l.joinToString("\n")).apply()
        } catch (e: Exception) { }
    }
    fun text(ctx: Context) = (p(ctx).getString("l", "") ?: "").split('\n').filter { it.isNotBlank() }.reversed().joinToString("\n").ifEmpty { "registro vuoto" }
    fun clear(ctx: Context) = p(ctx).edit().remove("l").apply()

    /** "45 s", "12 min", "1 h 05 min". */
    fun dur(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min"
            else -> "${s / 3600} h %02d min".format(s % 3600 / 60)
        }
    }
}
