package me.synology.davidevinavil.mpd

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Piu' collegamenti di rete dentro un solo canale tra orologio e telefono.
 * L'orologio apre (open), il telefono si collega al player (dial) e i dati
 * passano nei due versi. Senza Android: si prova anche sul PC.
 * Pezzo: tipo (1 byte), numero del collegamento (4), lunghezza (4), dati.
 * File uguale nell'app del telefono e dell'orologio.
 */
class Mux(inp: InputStream, out: OutputStream, private val dial: ((String, Int) -> Socket)? = null) {
    private companion object { const val HELLO = 0; const val OPEN = 1; const val DATA = 2; const val CLOSE = 3; const val MAX = 8192 }

    private val i = DataInputStream(inp.buffered(16384))
    private val o = DataOutputStream(out.buffered(16384))
    private val all = ConcurrentHashMap<Int, One>()
    private val next = AtomicInteger(1)
    private val hello = CountDownLatch(1)
    private val dead = AtomicBoolean(false)
    /** perche' l'ultimo collegamento non e' riuscito, detto dall'altra parte */
    @Volatile var error: String? = null; private set

    private fun send(type: Int, id: Int, b: ByteArray = ByteArray(0), n: Int = b.size) = synchronized(o) {
        o.writeByte(type); o.writeInt(id); o.writeInt(n); o.write(b, 0, n); o.flush()
    }

    /** Un collegamento: quello che arriva dall'altra parte aspetta in coda, cosi' uno lento non ferma gli altri. */
    private inner class One(val id: Int) {
        private val q = LinkedBlockingQueue<ByteArray>()
        private val end = ByteArray(0)
        @Volatile private var s: Socket? = null
        private val shut = AtomicBoolean(false)

        fun put(b: ByteArray) { if (b.isNotEmpty()) q.put(b) }
        fun finish() { q.put(end) }

        fun start(sock: Socket) {
            s = sock
            if (shut.get()) { close(); return }
            sock.tcpNoDelay = true
            thread(isDaemon = true, name = "mux-in-$id") {
                try { val f = sock.getOutputStream(); while (true) { val b = q.take(); if (b === end) break; f.write(b); if (q.isEmpty()) f.flush() } } catch (e: Exception) { }
                close()
            }
            thread(isDaemon = true, name = "mux-out-$id") {
                try { val f = sock.getInputStream(); val b = ByteArray(MAX); while (true) { val n = f.read(b); if (n < 0) break; if (n > 0) send(DATA, id, b, n) } } catch (e: Exception) { }
                bye()
            }
        }

        /** Finito da questa parte: si avvisa l'altra (una volta sola) e si chiude. */
        fun bye(why: String = "") {
            if (all.remove(id) != null) try { send(CLOSE, id, why.toByteArray()) } catch (e: IOException) { }
            close()
        }
        fun close() { shut.set(true); try { s?.close() } catch (e: Exception) { }; q.put(end) }
    }

    /** Un collegamento locale da portare di la'. */
    fun open(host: String, port: Int, sock: Socket) {
        if (dead.get()) { sock.close(); return }
        val x = One(next.getAndIncrement()); all[x.id] = x
        try { send(OPEN, x.id, "$host\n$port".toByteArray()); x.start(sock) } catch (e: IOException) { x.bye(); close() }
    }

    /** Si presenta e aspetta risposta: se manca, di la' non c'e' nessuno. */
    fun greet(ms: Long): Boolean = try { send(HELLO, 0); hello.await(ms, TimeUnit.MILLISECONDS) && !dead.get() } catch (e: IOException) { false }

    /** Legge finche' il canale e' aperto. */
    fun loop() {
        try {
            while (!dead.get()) {
                val type = i.readByte().toInt(); val id = i.readInt(); val n = i.readInt()
                if (n < 0 || n > MAX * 2) throw IOException("dati non validi")
                val b = ByteArray(n).also { i.readFully(it) }
                when (type) {
                    HELLO -> if (dial != null) send(HELLO, 0) else hello.countDown()
                    OPEN -> if (dial != null) {
                        val x = One(id); all[id] = x
                        val (h, p) = String(b).split('\n')
                        thread(isDaemon = true, name = "mux-dial-$id") { try { x.start(dial.invoke(h, p.toInt())) } catch (e: Exception) { x.bye(e.message ?: e.javaClass.simpleName) } }
                    }
                    DATA -> all[id]?.put(b)
                    CLOSE -> { if (n > 0) error = String(b); all.remove(id)?.finish() }
                }
            }
        } catch (e: Exception) { } finally { close() }
    }

    fun close() {
        if (!dead.compareAndSet(false, true)) return
        hello.countDown()
        all.values.toList().forEach { it.close() }; all.clear()
        try { o.close() } catch (e: Exception) { }
        try { i.close() } catch (e: Exception) { }
    }
}
