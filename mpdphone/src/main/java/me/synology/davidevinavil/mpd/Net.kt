package me.synology.davidevinavil.mpd

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL

/**
 * La rete di casa. Android, se il Wi-Fi va male per un momento o non ha internet,
 * manda i collegamenti nuovi sulla rete mobile: quelli gia' aperti con MPD restano
 * in piedi, ma il ponte Deezer non si raggiunge piu'. Qui si chiede il Wi-Fi.
 */
object Net {
    /** Il Wi-Fi (o il cavo); se non c'e', la rete scelta dal sistema. Null = nessuna rete. */
    @Suppress("DEPRECATION")
    fun home(ctx: Context): Network? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        fun lan(n: Network?) = n != null && cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } == true
        val now = cm.activeNetwork
        // una VPN accesa la si rispetta: passa da li' come il resto del telefono
        if (now == null || lan(now) || cm.getNetworkCapabilities(now)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return now ?: cm.allNetworks.firstOrNull(::lan)
        return cm.allNetworks.firstOrNull(::lan) ?: now
    }

    fun http(ctx: Context, u: URL): HttpURLConnection = (home(ctx)?.openConnection(u) ?: u.openConnection()) as HttpURLConnection
}
