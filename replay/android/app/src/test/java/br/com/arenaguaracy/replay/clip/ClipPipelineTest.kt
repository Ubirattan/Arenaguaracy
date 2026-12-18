package br.com.arenaguaracy.replay.clip

import br.com.arenaguaracy.replay.record.Segment
import br.com.arenaguaracy.replay.record.SegmentStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ClipPipelineTest {

    /**
     * Gravador de mentira, igual ao de verdade em escala menor: fecha um pedaço
     * a cada [segMs] e apaga os pedaços mais velhos que [keepMs] que não
     * estiverem travados.
     */
    private class FakeRecorder(val segMs: Long, val keepMs: Long) : SegmentStore {
        val segments = ArrayList<Segment>()
        val deleted: MutableSet<Segment> = Collections.synchronizedSet(HashSet())
        @Volatile var running = true
        @Volatile var lockCalls = 0
        @Volatile var unlockCalls = 0
        private val t = Thread {
            var start = System.currentTimeMillis()
            while (running) {
                Thread.sleep(segMs)
                val end = System.currentTimeMillis()
                synchronized(this) {
                    segments.add(Segment(File("$start.mp4"), start).apply { endMs = end; closed = true })
                    prune()
                }
                start = end
            }
        }.apply { isDaemon = true; start() }

        private fun prune() {
            val limit = System.currentTimeMillis() - keepMs
            val it = segments.iterator()
            while (it.hasNext()) {
                val s = it.next()
                if (s.endMs < limit && s.locks == 0) { deleted.add(s); it.remove() }
            }
        }

        @Synchronized override fun hasClosedUntil(ms: Long) = segments.any { it.closed && it.endMs >= ms }
        override fun forceCloseIfCovers(ms: Long) {}
        @Synchronized override fun lock(from: Long, to: Long): List<Segment> {
            lockCalls++
            return segments.filter { it.endMs >= from && it.startMs <= to }.sortedBy { it.startMs }.onEach { it.locks++ }
        }
        @Synchronized override fun unlock(list: List<Segment>) { unlockCalls++; list.forEach { it.locks-- }; prune() }
        @Synchronized fun totalLocks() = segments.sumOf { it.locks }
        fun stop() { running = false; t.join() }
    }

    /** Quanto do intervalo [from, press] os pedaços cobrem, em ms. */
    private fun covered(r: ClipPipeline.Reservation): Long {
        val first = r.segments.minOf { it.startMs }.coerceAtLeast(r.fromMs)
        val last = r.segments.maxOf { it.endMs }.coerceAtMost(r.pressMs)
        return last - first
    }

    @Test
    fun variosApertosSeguidosComMontagemLentaGeramLancesCompletos() {
        // Escala: lance de 1 s, gravador guarda só 1,5 s, cada montagem leva 0,8 s.
        // Com 5 apertos seguidos, o último espera ~3,2 s na fila — bem mais que
        // o gravador guarda. Antes da correção, esses lances saíam cortados.
        val rec = FakeRecorder(segMs = 100, keepMs = 1_500)
        Thread.sleep(1_300) // vídeo suficiente gravado
        val results = Collections.synchronizedList(ArrayList<Pair<Long, Boolean>>())
        val done = CountDownLatch(5)
        val p = ClipPipeline(maxPending = 8, log = {}, build = { r ->
            Thread.sleep(800) // montagem lenta
            val intact = r.segments.none { it in rec.deleted }
            results.add(covered(r) to intact)
            done.countDown()
        })
        repeat(5) {
            assertTrue(p.submit(rec, "A", System.currentTimeMillis(), seconds = 1))
            Thread.sleep(150)
        }
        assertTrue("lances não terminaram", done.await(20, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertEquals(5, results.size)
        for ((cov, intact) in results) {
            assertTrue("pedaço apagado antes da montagem", intact)
            assertTrue("lance curto: ${cov} ms", cov >= 900)
        }
        assertEquals(0, p.inFlight)
        assertEquals(0, rec.totalLocks())
        p.shutdown(); rec.stop()
    }

    @Test
    fun filaCheiaRecusaETudoEDestravadoAoEncerrar() {
        val rec = FakeRecorder(segMs = 100, keepMs = 1_500)
        Thread.sleep(1_200)
        val started = CountDownLatch(1)
        val block = CountDownLatch(1)
        val p = ClipPipeline(maxPending = 3, log = {}, build = { started.countDown(); block.await() })
        val now = System.currentTimeMillis()
        assertTrue(p.submit(rec, "A", now, 1))
        assertTrue(p.submit(rec, "B", now, 1))
        assertTrue(p.submit(rec, "A", now, 1))
        assertFalse("devia recusar com a fila cheia", p.submit(rec, "B", now, 1))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        Thread.sleep(300) // os outros dois já reservados, esperando a vez
        assertEquals(3, p.inFlight)
        assertTrue(rec.totalLocks() > 0)
        p.shutdown() // interrompe a montagem e destrava os que estavam na fila
        Thread.sleep(300)
        assertEquals(0, p.inFlight)
        assertEquals(0, rec.totalLocks())
        assertEquals(rec.lockCalls, rec.unlockCalls)
        assertFalse(p.submit(rec, "A", System.currentTimeMillis(), 1))
        rec.stop()
    }

    @Test
    fun semVideoNaoTravaNada() {
        val rec = FakeRecorder(segMs = 100, keepMs = 1_500)
        var t = 0L
        val p = ClipPipeline(8, {}, {}, clock = { t }, sleep = { t += it })
        // momento muito antigo: nada gravado
        assertEquals(null, p.reserve(rec, "A", pressMs = 1_000, seconds = 1))
        assertEquals(0, rec.totalLocks())
        p.shutdown(); rec.stop()
    }

    @Test
    fun debounceIgnoraApertosRepetidosDaMesmaCamera() {
        val d = PressDebouncer(5_000)
        assertTrue(d.accept("A", 10_000))
        assertFalse(d.accept("A", 10_300))   // repetição da placa
        assertFalse(d.accept("A", 14_900))
        assertTrue(d.accept("B", 10_400))    // outra câmera não é afetada
        assertTrue(d.accept("A", 15_000))    // passou o intervalo
        assertFalse(d.accept("A", 16_000))
    }
}
