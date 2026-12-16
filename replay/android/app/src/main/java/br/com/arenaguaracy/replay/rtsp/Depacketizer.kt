package br.com.arenaguaracy.replay.rtsp

/**
 * Remonta quadros H.264/H.265 a partir de pacotes RTP (RFC 6184 / RFC 7798).
 * Em caso de perda de pacotes, descarta quadros até o próximo quadro-chave,
 * para que a gravação nunca tenha imagem corrompida.
 */
class Depacketizer(private val codec: Codec, private val sink: (AccessUnit) -> Unit, private val onParamSet: (ByteArray) -> Unit) {
    private var curTs = -1L
    private val nals = ArrayList<ByteArray>()
    private var fu: java.io.ByteArrayOutputStream? = null
    private var lastSeq = -1
    private var waitKey = true
    private var damaged = false

    fun onPacket(payload: ByteArray, off: Int, len: Int, timestamp: Long, marker: Boolean, seq: Int) {
        if (lastSeq >= 0 && seq != ((lastSeq + 1) and 0xFFFF)) {
            damaged = true; fu = null
        }
        lastSeq = seq
        if (curTs >= 0 && timestamp != curTs) flush()
        curTs = timestamp
        if (codec == Codec.H264) h264(payload, off, len) else h265(payload, off, len)
        if (marker) flush()
    }

    private fun addNal(n: ByteArray) {
        if (n.isEmpty()) return
        val t = NalTypes.type(codec, n)
        if (NalTypes.isParamSet(codec, t)) { onParamSet(n); return }
        if (NalTypes.isAud(codec, t)) return
        nals.add(n)
    }

    private fun h264(p: ByteArray, off: Int, len: Int) {
        if (len < 1) return
        when (val type = p[off].toInt() and 0x1F) {
            in 1..23 -> addNal(p.copyOfRange(off, off + len))
            24 -> { // STAP-A
                var i = off + 1
                while (i + 2 <= off + len) {
                    val sz = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF); i += 2
                    if (sz == 0 || i + sz > off + len) break
                    addNal(p.copyOfRange(i, i + sz)); i += sz
                }
            }
            28 -> { // FU-A
                if (len < 2) return
                val ind = p[off].toInt() and 0xFF
                val hdr = p[off + 1].toInt() and 0xFF
                if (hdr and 0x80 != 0) {
                    fu = java.io.ByteArrayOutputStream(len * 8).also { it.write((ind and 0xE0) or (hdr and 0x1F)) }
                }
                val f = fu ?: return
                f.write(p, off + 2, len - 2)
                if (hdr and 0x40 != 0) { addNal(f.toByteArray()); fu = null }
            }
            else -> if (type != 0) Unit
        }
    }

    private fun h265(p: ByteArray, off: Int, len: Int) {
        if (len < 2) return
        when (val type = (p[off].toInt() shr 1) and 0x3F) {
            48 -> { // AP
                var i = off + 2
                while (i + 2 <= off + len) {
                    val sz = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF); i += 2
                    if (sz == 0 || i + sz > off + len) break
                    addNal(p.copyOfRange(i, i + sz)); i += sz
                }
            }
            49 -> { // FU
                if (len < 3) return
                val h = p[off + 2].toInt() and 0xFF
                if (h and 0x80 != 0) {
                    fu = java.io.ByteArrayOutputStream(len * 8).also {
                        it.write((p[off].toInt() and 0x81) or ((h and 0x3F) shl 1))
                        it.write(p[off + 1].toInt() and 0xFF)
                    }
                }
                val f = fu ?: return
                f.write(p, off + 3, len - 3)
                if (h and 0x40 != 0) { addNal(f.toByteArray()); fu = null }
            }
            else -> if (type < 48) addNal(p.copyOfRange(off, off + len))
        }
    }

    private fun flush() {
        if (nals.isEmpty()) { damaged = false; return }
        val key = nals.any { NalTypes.isKey(codec, NalTypes.type(codec, it)) }
        if (damaged) waitKey = true
        if (waitKey && key && !damaged) waitKey = false
        if (!waitKey) sink(AccessUnit(ArrayList(nals), curTs, key, System.currentTimeMillis()))
        nals.clear()
        damaged = false
    }
}
