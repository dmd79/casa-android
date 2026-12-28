import me.synology.davidevinavil.mpd.Mux
import java.net.*
import kotlin.concurrent.thread
// lato telefono della prova; con "prova": trasferimenti insieme e verifica dei dati
fun side(l: ServerSocket, wait: Long) { while (true) { val s = l.accept(); println("canale"); thread { Mux(s.getInputStream(), object : java.io.OutputStream() { val o = s.getOutputStream(); override fun write(b: Int) = o.write(b); override fun write(b: ByteArray, a: Int, n: Int) { if (wait > 0) Thread.sleep(wait); o.write(b, a, n) } }) { h, p -> try { Socket().apply { connect(InetSocketAddress(if (h == "10.0.2.2") "127.0.0.1" else h, p), 4000) } } catch (e: Exception) { throw java.io.IOException("il telefono non raggiunge $h:$p") } }.loop(); println("fine canale") } } }
fun main(a: Array<String>) {
    if (a.isEmpty()) { side(ServerSocket(6613), 15); return }
    val l = ServerSocket(0); thread(isDaemon = true) { side(l, 0) }
    val eco = ServerSocket(0); thread(isDaemon = true) { while (true) { val s = eco.accept(); thread(isDaemon = true) { val b = ByteArray(5000); while (true) { val n = s.getInputStream().read(b); if (n < 0) break; s.getOutputStream().write(b, 0, n) }; s.close() } } }
    val t = Socket("127.0.0.1", l.localPort); val m = Mux(t.getInputStream(), t.getOutputStream()); thread(isDaemon = true) { m.loop() }
    println(if (m.greet(3000)) "ok   saluto" else "FAIL saluto")
    val inl = ServerSocket(0); var port = eco.localPort; thread(isDaemon = true) { while (true) { val x = inl.accept(); m.open("127.0.0.1", port, x) } }
    var good = 0
    (1..12).map { k -> thread { val s = Socket("127.0.0.1", inl.localPort); val d = ByteArray(700_000) { (it * k % 251).toByte() }; val r = java.io.ByteArrayOutputStream(); val w = thread { s.getOutputStream().write(d) }
        val b = ByteArray(9000); while (r.size() < d.size) { val n = s.getInputStream().read(b); if (n < 0) break; r.write(b, 0, n) }; w.join(); s.close(); if (r.toByteArray().contentEquals(d)) synchronized(m) { good++ } } }.forEach { it.join() }
    println((if (good == 12) "ok   " else "FAIL ") + "12 insieme, 700 kB ciascuno: $good")
    port = 9; val s = Socket("127.0.0.1", inl.localPort); s.soTimeout = 5000; val e = try { s.getInputStream().read() } catch (x: Exception) { -2 }; println((if (e == -1) "ok   " else "FAIL ") + "porta chiusa: $e ${m.error}")
    t.close(); Thread.sleep(300); val z = Socket("127.0.0.1", inl.localPort); z.soTimeout = 3000; println((if (try { z.getInputStream().read() } catch (x: SocketException) { -1 } catch (x: Exception) { -2 } == -1) "ok   " else "FAIL ") + "canale caduto")
    val q = ServerSocket(0); val u = Socket("127.0.0.1", q.localPort); val m2 = Mux(u.getInputStream(), u.getOutputStream()); thread(isDaemon = true) { m2.loop() }; println(if (!m2.greet(1000)) "ok   nessuno risponde" else "FAIL nessuno risponde")
    System.exit(0)
}
