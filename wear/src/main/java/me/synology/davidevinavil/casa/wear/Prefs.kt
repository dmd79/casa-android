package me.synology.davidevinavil.casa.wear

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Vibrazione all'esito di un comando (si puo' spegnere nelle impostazioni). */
object Haptic {
    fun on(ctx: Context) = Api.prefs(ctx).getBoolean("vib", true)

    /** null = comando riuscito (una vibrazione breve), altrimenti fallito (due). */
    fun result(ctx: Context, err: String?) {
        if (!on(ctx)) return
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            v.vibrate(if (err == null) VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
                else VibrationEffect.createWaveform(longArrayOf(0, 60, 90, 60), -1))
        } catch (e: Exception) { }
    }
}

/** Elementi della pagina principale: quali mostrare e in che ordine. */
object HomeList {
    /** cambia a ogni salvataggio: la pagina principale si ridisegna */
    val ver = androidx.compose.runtime.mutableStateOf(0)

    // chiavi: "g:<accesso>" per gli accessi, "t" termostati, "a" clima, "s" sensori
    fun order(ctx: Context): List<String> = try {
        org.json.JSONArray(Api.prefs(ctx).getString("hl_ord", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }
    } catch (e: Exception) { emptyList() }

    fun hidden(ctx: Context): Set<String> = Api.prefs(ctx).getStringSet("hl_hide", emptySet())!!.toSet()

    /** [all] nell'ordine scelto (i nuovi in fondo, nell'ordine di arrivo). */
    fun sort(ctx: Context, all: List<String>): List<String> {
        val o = order(ctx)
        return all.sortedBy { o.indexOf(it).let { i -> if (i < 0) 1000 + all.indexOf(it) else i } }
    }

    fun save(ctx: Context, ord: List<String>, hide: Set<String>) {
        Api.prefs(ctx).edit().putString("hl_ord", org.json.JSONArray(ord).toString()).putStringSet("hl_hide", hide).apply()
        ver.value++
    }
}
