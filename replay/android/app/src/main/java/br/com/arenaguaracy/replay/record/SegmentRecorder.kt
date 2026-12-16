package br.com.arenaguaracy.replay.record

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import br.com.arenaguaracy.replay.rtsp.AccessUnit
import br.com.arenaguaracy.replay.rtsp.Codec
import br.com.arenaguaracy.replay.rtsp.StreamListener
import java.io.File
import java.nio.ByteBuffer

/**
 * Grava a câmera sem parar em pedaços curtos (~2 s, sempre começando num
 * quadro-chave) e apaga os antigos. Assim há sempre os últimos segundos
 * disponíveis para montar o lance, sem reprocessar o vídeo.
 */
class SegmentRecorder(
    private val dir: File,
    private val keepMs: () -> Long,
    private val log: (String) -> Unit,
) : StreamListener {

    class Segment(val file: File, val startMs: Long) {
        @Volatile var endMs: Long = startMs
        @Volatile var closed = false
        var locks = 0
    }

    private val segments = ArrayList<Segment>()
    private var codec: Codec? = null
    private var params: List<ByteArray> = emptyList()
    private var width = 0
    private var height = 0

    private var muxer: MediaMuxer? = null
    private var track = -1
    private var current: Segment? = null
    private var firstTs = 0L
    private var lastPts = -1L
    private var samples = 0
    // desenrolar do relógio RTP (32 bits)
    private var tsBase = 0L
    private var lastRawTs = -1L

    @Volatile var lastFrameMs = 0L; private set
    @Volatile var videoInfo = ""; private set

    init { dir.mkdirs(); dir.listFiles()?.forEach { it.delete() } }

    @Synchronized
    override fun onConfig(codec: Codec, paramSets: List<ByteArray>, width: Int, height: Int) {
        val changed = codec != this.codec || width != this.width || height != this.height ||
            paramSets.size != params.size || paramSets.zip(params).any { (a, b) -> !a.contentEquals(b) }
        if (!changed) return
        closeCurrent()
        this.codec = codec; this.params = paramSets; this.width = width; this.height = height
        videoInfo = "${codec.name} ${width}x$height"
        log("Câmera: $videoInfo")
    }

    @Synchronized
    override fun onAccessUnit(au: AccessUnit) {
        lastFrameMs = au.arrivalMs
        val ts = unwrap(au.rtpTimestamp)
        val cur = current
        if (cur == null || (au.isKey && au.arrivalMs - cur.startMs >= SEGMENT_MS)) {
            if (cur != null) closeCurrent()
            if (!au.isKey) return
            if (!open(au.arrivalMs)) return
            firstTs = ts
        }
        val pts = (ts - firstTs) * 1_000_000L / 90_000L
        if (pts <= lastPts) return // quadro fora de ordem: ignora
        val data = au.toAnnexB()
        val info = MediaCodec.BufferInfo().apply {
            set(0, data.size, pts, if (au.isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        }
        try {
            muxer!!.writeSampleData(track, ByteBuffer.wrap(data), info)
            lastPts = pts; samples++
            current!!.endMs = au.arrivalMs
        } catch (e: Exception) {
            log("Erro ao gravar: ${e.message}")
            closeCurrent()
        }
    }

    private fun unwrap(raw: Long): Long {
        if (lastRawTs >= 0 && raw < lastRawTs && lastRawTs - raw > 0x80000000L) tsBase += 0x100000000L
        lastRawTs = raw
        return tsBase + raw
    }

    private fun open(startMs: Long): Boolean {
        val c = codec ?: return false
        val f = File(dir, "$startMs.mp4")
        return try {
            val fmt = MediaFormat.createVideoFormat(c.mime, width, height)
            fun withStart(b: ByteArray) = ByteArray(b.size + 4).also { it[3] = 1; System.arraycopy(b, 0, it, 4, b.size) }
            if (c == Codec.H264) {
                fmt.setByteBuffer("csd-0", ByteBuffer.wrap(withStart(params[0])))
                fmt.setByteBuffer("csd-1", ByteBuffer.wrap(withStart(params[1])))
            } else {
                val all = params.map(::withStart).reduce { a, b -> a + b }
                fmt.setByteBuffer("csd-0", ByteBuffer.wrap(all))
            }
            val m = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            track = m.addTrack(fmt)
            m.start()
            muxer = m
            current = Segment(f, startMs)
            lastPts = -1; samples = 0
            true
        } catch (e: Exception) {
            log("Não foi possível iniciar gravação: ${e.message}")
            f.delete(); muxer = null; current = null
            false
        }
    }

    @Synchronized
    fun closeCurrent() {
        val m = muxer ?: return
        val cur = current
        muxer = null; current = null
        try {
            m.stop()
            if (cur != null && samples > 0) { cur.closed = true; segments.add(cur) } else cur?.file?.delete()
        } catch (e: Exception) {
            cur?.file?.delete()
        } finally {
            runCatching { m.release() }
        }
        prune()
    }

    private fun prune() {
        val limit = System.currentTimeMillis() - keepMs()
        val it = segments.iterator()
        while (it.hasNext()) {
            val s = it.next()
            if (s.endMs < limit && s.locks == 0) { s.file.delete(); it.remove() }
        }
    }

    /** Fecha o pedaço atual se ele já cobre o momento pedido (para não esperar o próximo quadro-chave). */
    @Synchronized
    fun hasClosedUntil(ms: Long): Boolean = segments.any { it.closed && it.endMs >= ms }

    @Synchronized
    fun forceCloseIfCovers(ms: Long) { if ((current?.endMs ?: 0) >= ms) closeCurrent() }

    /** Pedaços que cobrem [from, to], travados contra apagamento até unlock(). */
    @Synchronized
    fun lock(from: Long, to: Long): List<Segment> {
        val list = segments.filter { it.closed && it.endMs >= from && it.startMs <= to }.sortedBy { it.startMs }
        list.forEach { it.locks++ }
        return list
    }

    @Synchronized
    fun unlock(list: List<Segment>) { list.forEach { it.locks-- }; prune() }

    companion object { const val SEGMENT_MS = 2000L }
}
