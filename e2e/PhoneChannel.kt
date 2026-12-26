package me.synology.davidevinavil.mpd
// solo per la prova: al posto del Bluetooth, un collegamento TCP con M.kt
class Pipe(val inp: java.io.InputStream, val out: java.io.OutputStream, val close: () -> Unit)
fun phoneChannel(ctx: android.content.Context): Pipe {
    val s = java.net.Socket(); s.connect(java.net.InetSocketAddress("10.0.2.2", 6613), 4000)
    return Pipe(s.getInputStream(), s.getOutputStream()) { s.close() }
}
