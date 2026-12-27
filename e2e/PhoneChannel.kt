package me.synology.davidevinavil.mpd
// solo per la prova: al posto del Bluetooth, un collegamento TCP con tel.py
class Pipe(val inp: java.io.InputStream, val out: java.io.OutputStream, val close: () -> Unit)
private fun dial(): java.net.Socket { val s = java.net.Socket(); s.connect(java.net.InetSocketAddress("10.0.2.2", 6613), 4000); return s }
fun phoneChannel(ctx: android.content.Context): Pipe {
    val s = try { dial() } catch (e: java.io.IOException) { throw Absent() }
    return Pipe(s.getInputStream(), s.getOutputStream()) { s.close() }
}
fun phoneNear(ctx: android.content.Context): Boolean = try { dial().close(); true } catch (e: Exception) { false }
// come quella vera: nel filo principale darebbe errore, e varrebbe "non lo so"
fun phoneGone(ctx: android.content.Context): Boolean = try { dial().close(); false } catch (e: java.io.IOException) { true } catch (e: Exception) { false }
