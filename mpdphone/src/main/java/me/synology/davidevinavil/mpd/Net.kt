package me.synology.davidevinavil.mpd

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.UnknownHostException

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

    /** Fuori casa: niente Wi-Fi, cavo o VPN, cioe' solo rete mobile o nessuna rete. */
    fun away(ctx: Context): Boolean {
        val c = home(ctx)?.let { ctx.getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(it) } ?: return true
        return listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET, NetworkCapabilities.TRANSPORT_VPN).none { c.hasTransport(it) }
    }

    /** Il player e' in casa e il telefono no: inutile provare. Solo indirizzi gia' noti, nessuna ricerca in rete. */
    fun outside(ctx: Context, host: String): Boolean {
        if (!away(ctx)) return false
        val ip = if (host.matches(Regex("[0-9.]+"))) host else ctx.getSharedPreferences("mpd", Context.MODE_PRIVATE).getString("ip:$host", null) ?: return host.endsWith(".local") || '.' !in host
        return try { InetAddress.getByName(ip).isSiteLocalAddress } catch (e: UnknownHostException) { false }
    }

    /** Le strade possibili, la migliore per prima: Wi-Fi (o cavo), poi quella scelta dal sistema (anche una VPN). */
    @Suppress("DEPRECATION")
    private fun ways(ctx: Context): List<Network> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val wifi = cm.allNetworks.filter { n -> cm.getNetworkCapabilities(n)?.let { (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
        return (listOfNotNull(home(ctx)) + wifi + listOfNotNull(cm.activeNetwork)).distinct()
    }

    /** miss = tentativi andati male finora: a ogni errore si passa alla strada successiva, e si resta su quella che va. */
    fun http(ctx: Context, u: URL, miss: Int = 0): HttpURLConnection = (ways(ctx).let { if (it.isEmpty()) null else it[miss % it.size] }?.openConnection(u) ?: u.openConnection()) as HttpURLConnection

    /** Indirizzo del player; se adesso il nome non si trova, quello usato l'ultima volta. */
    fun find(ctx: Context, host: String): InetAddress {
        val p = ctx.getSharedPreferences("mpd", Context.MODE_PRIVATE)
        return try {
            val n = home(ctx)
            numeric(host) { n?.getAllByName(it) ?: InetAddress.getAllByName(it) }.also { p.edit().putString("ip:$host", it.hostAddress).apply() }
        } catch (e: UnknownHostException) { InetAddress.getByName(p.getString("ip:$host", null) ?: throw e) }
    }
}
