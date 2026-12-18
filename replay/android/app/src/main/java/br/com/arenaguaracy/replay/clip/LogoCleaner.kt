package br.com.arenaguaracy.replay.clip

/**
 * Deixa só o símbolo do patrocinador: o fundo branco (ou transparente) que encosta
 * nas bordas da imagem vira transparente e as sobras em volta são cortadas.
 * Partes brancas DENTRO do logo (que não tocam a borda pelo fundo) são mantidas.
 *
 * Trabalha com pixels ARGB (IntArray), para poder ser testado fora do Android.
 */
object LogoCleaner {
    class Result(val pixels: IntArray, val width: Int, val height: Int)

    private const val WHITE_MIN = 225 // r, g e b acima disso = "branco do fundo"
    private const val ALPHA_MIN = 40  // abaixo disso = transparente

    private fun isBackground(p: Int): Boolean {
        val a = p ushr 24
        if (a < ALPHA_MIN) return true
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        return r >= WHITE_MIN && g >= WHITE_MIN && b >= WHITE_MIN
    }

    fun clean(src: IntArray, w: Int, h: Int): Result {
        val px = src.copyOf()
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0; var tail = 0
        fun push(i: Int) { if (!seen[i] && isBackground(px[i])) { seen[i] = true; queue[tail++] = i } }
        for (x in 0 until w) { push(x); push((h - 1) * w + x) }
        for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
        while (head < tail) {
            val i = queue[head++]
            px[i] = 0
            val x = i % w; val y = i / w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        // recorte rente ao que sobrou
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((px[y * w + x] ushr 24) >= ALPHA_MIN) {
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
            }
        }
        if (maxX < 0) return Result(src, w, h) // imagem toda "fundo": mantém como veio
        val nw = maxX - minX + 1; val nh = maxY - minY + 1
        val out = IntArray(nw * nh)
        for (y in 0 until nh) System.arraycopy(px, (minY + y) * w + minX, out, y * nw, nw)
        return Result(out, nw, nh)
    }
}
