package br.com.arenaguaracy.replay.rtsp

/** Leitor de bits para SPS (Exp-Golomb), removendo bytes de prevenção 00 00 03. */
class BitReader(nal: ByteArray, skipBytes: Int) {
    private val data: ByteArray
    private var pos = 0 // em bits

    init {
        val out = java.io.ByteArrayOutputStream(nal.size)
        var zeros = 0
        for (i in skipBytes until nal.size) {
            val b = nal[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) { zeros = 0; continue }
            zeros = if (b == 0) zeros + 1 else 0
            out.write(b)
        }
        data = out.toByteArray()
    }

    fun bit(): Int {
        if (pos >= data.size * 8) throw IllegalStateException("SPS truncado")
        val v = (data[pos ushr 3].toInt() shr (7 - (pos and 7))) and 1
        pos++
        return v
    }
    fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
    fun skip(n: Int) { repeat(n) { bit() } }
    fun ue(): Int {
        var zeros = 0
        while (bit() == 0) { zeros++; if (zeros > 31) throw IllegalStateException("ue inválido") }
        return ((1L shl zeros) - 1 + bits(zeros)).toInt()
    }
    fun se(): Int { val k = ue(); return if (k and 1 == 1) (k + 1) / 2 else -(k / 2) }
}

object SpsParser {
    /** Retorna (largura, altura) a partir do SPS. */
    fun size(codec: Codec, sps: ByteArray): Pair<Int, Int> =
        if (codec == Codec.H264) h264(sps) else h265(sps)

    private fun cropUnits(chroma: Int): Pair<Int, Int> = when (chroma) {
        1 -> 2 to 2
        2 -> 2 to 1
        else -> 1 to 1
    }

    private fun h264(sps: ByteArray): Pair<Int, Int> {
        val r = BitReader(sps, 1)
        val profile = r.bits(8); r.skip(8); r.skip(8) // constraints, level
        r.ue() // sps id
        var chroma = 1
        if (profile in setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chroma = r.ue()
            if (chroma == 3) r.skip(1)
            r.ue(); r.ue(); r.skip(1)
            if (r.bit() == 1) {
                val lists = if (chroma != 3) 8 else 12
                for (i in 0 until lists) if (r.bit() == 1) skipScalingList(r, if (i < 6) 16 else 64)
            }
        }
        r.ue() // log2_max_frame_num
        when (r.ue()) {
            0 -> r.ue()
            1 -> { r.skip(1); r.se(); r.se(); repeat(r.ue()) { r.se() } }
        }
        r.ue(); r.skip(1)
        val wMbs = r.ue() + 1
        val hMap = r.ue() + 1
        val frameMbsOnly = r.bit()
        if (frameMbsOnly == 0) r.skip(1)
        r.skip(1)
        var cl = 0; var cr = 0; var ct = 0; var cb = 0
        if (r.bit() == 1) { cl = r.ue(); cr = r.ue(); ct = r.ue(); cb = r.ue() }
        val (sw, sh) = if (chroma == 0) 1 to 1 else cropUnits(chroma)
        val cropX = sw
        val cropY = sh * (2 - frameMbsOnly)
        val w = wMbs * 16 - (cl + cr) * cropX
        val h = (2 - frameMbsOnly) * hMap * 16 - (ct + cb) * cropY
        return w to h
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var last = 8; var next = 8
        for (j in 0 until size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            last = if (next == 0) last else next
        }
    }

    private fun h265(sps: ByteArray): Pair<Int, Int> {
        val r = BitReader(sps, 2)
        r.skip(4)
        val maxSub = r.bits(3)
        r.skip(1)
        // profile_tier_level
        r.skip(88); r.skip(8)
        val profPresent = IntArray(maxSub); val levPresent = IntArray(maxSub)
        for (i in 0 until maxSub) { profPresent[i] = r.bit(); levPresent[i] = r.bit() }
        if (maxSub > 0) for (i in maxSub until 8) r.skip(2)
        for (i in 0 until maxSub) { if (profPresent[i] == 1) r.skip(88); if (levPresent[i] == 1) r.skip(8) }
        r.ue() // sps id
        val chroma = r.ue()
        if (chroma == 3) r.skip(1)
        var w = r.ue(); var h = r.ue()
        if (r.bit() == 1) {
            val (sw, sh) = cropUnits(chroma)
            val l = r.ue(); val rt = r.ue(); val t = r.ue(); val b = r.ue()
            w -= (l + rt) * sw; h -= (t + b) * sh
        }
        return w to h
    }
}

object B64 {
    private val table = IntArray(256) { -1 }.also { t ->
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".forEachIndexed { i, c -> t[c.code] = i }
        t['-'.code] = 62; t['_'.code] = 63
    }
    fun decode(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var buf = 0; var n = 0
        for (c in s) {
            val v = if (c.code < 256) table[c.code] else -1
            if (v < 0) continue
            buf = (buf shl 6) or v; n += 6
            if (n >= 8) { n -= 8; out.write((buf shr n) and 0xFF) }
        }
        return out.toByteArray()
    }
    fun encode(b: ByteArray): String {
        val a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder()
        var i = 0
        while (i < b.size) {
            val b0 = b[i].toInt() and 0xFF
            val b1 = if (i + 1 < b.size) b[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < b.size) b[i + 2].toInt() and 0xFF else 0
            sb.append(a[b0 shr 2]); sb.append(a[((b0 and 3) shl 4) or (b1 shr 4)])
            sb.append(if (i + 1 < b.size) a[((b1 and 15) shl 2) or (b2 shr 6)] else '=')
            sb.append(if (i + 2 < b.size) a[b2 and 63] else '=')
            i += 3
        }
        return sb.toString()
    }
}
