package br.com.arenaguaracy.replay.clip

import br.com.arenaguaracy.replay.record.Segment
import br.com.arenaguaracy.replay.record.SegmentStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fila dos lances.
 *
 * Logo depois do aperto, cada lance espera só o vídeo até o momento do botão
 * ficar gravado (poucos segundos) e já trava os pedaços. Só então entra na fila
 * de montagem, que é lenta (uma de cada vez). Assim o gravador não apaga o
 * começo do lance enquanto ele espera a vez.
 *
 * [maxPending] limita quantos lances podem estar reservados ao mesmo tempo
 * (cada um segura uns 20 s de vídeo no disco).
 */
class ClipPipeline(
    private val maxPending: Int,
    private val log: (String) -> Unit,
    private val build: (Reservation) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    /** Lance com os pedaços já travados. */
    class Reservation(
        val store: SegmentStore, val label: String,
        val pressMs: Long, val fromMs: Long, val segments: List<Segment>,
    )

    private val pending = AtomicInteger()
    private val reservers: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "reserva-lance").apply { isDaemon = true } }
    private val builder = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "monta-lance").apply { isDaemon = true }
    }

    /** Lances reservados ou montando agora. */
    val inFlight: Int get() = pending.get()

    /** Pede um lance. Devolve false se a fila está cheia ou encerrada. */
    fun submit(store: SegmentStore, label: String, pressMs: Long, seconds: Int): Boolean {
        if (pending.incrementAndGet() > maxPending) {
            pending.decrementAndGet()
            log("Fila de lances cheia ($maxPending): lance da câmera $label ignorado")
            return false
        }
        return try {
            reservers.execute { reserveAndQueue(store, label, pressMs, seconds) }
            true
        } catch (_: RejectedExecutionException) {
            pending.decrementAndGet(); false
        }
    }

    private fun reserveAndQueue(store: SegmentStore, label: String, pressMs: Long, seconds: Int) {
        val r = try {
            reserve(store, label, pressMs, seconds)
        } catch (_: InterruptedException) {
            null
        } catch (e: Exception) {
            log("Erro ao reservar lance da câmera $label: ${e.message}"); null
        }
        if (r == null) { pending.decrementAndGet(); return }
        val job = Job(r)
        try {
            builder.execute(job)
        } catch (_: RejectedExecutionException) {
            job.release()
        }
    }

    /** Espera o vídeo até [pressMs] estar gravado (máx. 12 s) e trava os pedaços. */
    fun reserve(store: SegmentStore, label: String, pressMs: Long, seconds: Int): Reservation? {
        val deadline = clock() + WAIT_MS
        while (!store.hasClosedUntil(pressMs) && clock() < deadline) {
            sleep(250)
            if (clock() - pressMs > FORCE_CLOSE_AFTER_MS) store.forceCloseIfCovers(pressMs)
        }
        val from = pressMs - seconds * 1000L
        val segs = store.lock(from, pressMs)
        if (segs.isEmpty()) {
            store.unlock(segs)
            log("Câmera $label: sem vídeo gravado para esse momento")
            return null
        }
        return Reservation(store, label, pressMs, from, segs)
    }

    private inner class Job(val r: Reservation) : Runnable {
        private val released = AtomicBoolean(false)
        override fun run() {
            try {
                build(r)
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                log("Erro ao montar lance da câmera ${r.label}: ${e.message}")
            } finally {
                release()
            }
        }
        fun release() {
            if (released.compareAndSet(false, true)) {
                r.store.unlock(r.segments)
                pending.decrementAndGet()
            }
        }
    }

    /** Encerra tudo e destrava os lances que não chegaram a ser montados. */
    fun shutdown() {
        reservers.shutdownNow()
        builder.shutdownNow().forEach { (it as? Job)?.release() }
    }

    companion object {
        const val WAIT_MS = 12_000L
        const val FORCE_CLOSE_AFTER_MS = 3_000L
    }
}

/** Ignora apertos repetidos do mesmo botão por [windowMs] (a placa original manda vários). */
class PressDebouncer(private val windowMs: Long) {
    private val last = HashMap<String, Long>()

    @Synchronized
    fun accept(key: String, nowMs: Long): Boolean {
        val prev = last[key]
        if (prev != null && nowMs - prev in 0 until windowMs) return false
        last[key] = nowMs
        return true
    }
}
