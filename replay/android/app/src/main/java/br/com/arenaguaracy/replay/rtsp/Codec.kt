package br.com.arenaguaracy.replay.rtsp

enum class Codec(val mime: String) { H264("video/avc"), H265("video/hevc") }

/** Um quadro de vídeo completo (uma ou mais NAL units, sem start codes). */
class AccessUnit(
    val nals: List<ByteArray>,
    /** relógio RTP (90 kHz) */
    val rtpTimestamp: Long,
    val isKey: Boolean,
    /** momento (System.currentTimeMillis) em que o quadro chegou */
    val arrivalMs: Long,
) {
    /** Quadro em formato Annex-B (com start codes 00 00 00 01) */
    fun toAnnexB(): ByteArray {
        val size = nals.sumOf { it.size + 4 }
        val out = ByteArray(size)
        var p = 0
        for (n in nals) {
            out[p + 3] = 1; p += 4
            System.arraycopy(n, 0, out, p, n.size); p += n.size
        }
        return out
    }
}

interface StreamListener {
    /** Parâmetros do vídeo (SPS/PPS, e VPS no H.265), sem start codes */
    fun onConfig(codec: Codec, paramSets: List<ByteArray>, width: Int, height: Int)
    fun onAccessUnit(au: AccessUnit)
}

object NalTypes {
    fun type(codec: Codec, nal: ByteArray): Int =
        if (codec == Codec.H264) nal[0].toInt() and 0x1F else (nal[0].toInt() shr 1) and 0x3F

    fun isKey(codec: Codec, t: Int) = if (codec == Codec.H264) t == 5 else t in 16..21
    fun isParamSet(codec: Codec, t: Int) = if (codec == Codec.H264) t == 7 || t == 8 else t in 32..34
    fun isAud(codec: Codec, t: Int) = if (codec == Codec.H264) t == 9 else t == 35
}
