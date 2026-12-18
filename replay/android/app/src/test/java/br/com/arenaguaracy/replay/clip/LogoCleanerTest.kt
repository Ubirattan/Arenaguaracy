package br.com.arenaguaracy.replay.clip

import org.junit.Assert.assertEquals
import org.junit.Test

class LogoCleanerTest {
    private val W = 0xFFFFFFFF.toInt()      // branco
    private val G = 0xFF12B76A.toInt()      // verde (logo)
    private val T = 0x00000000              // transparente

    @Test fun removeFundoBrancoECorta() {
        // 6x5: fundo branco, logo verde 3x3 com um "furo" branco no meio que não toca a borda
        val w = 6; val h = 5
        val px = IntArray(w * h) { W }
        for (y in 1..3) for (x in 2..4) px[y * w + x] = G
        px[2 * w + 3] = W // branco interno (deve ficar)
        val r = LogoCleaner.clean(px, w, h)
        assertEquals(3, r.width); assertEquals(3, r.height)
        assertEquals(G, r.pixels[0])
        assertEquals(W, r.pixels[1 * 3 + 1]) // branco de dentro do logo mantido
    }

    @Test fun fundoTransparenteTambemCorta() {
        val w = 4; val h = 4
        val px = IntArray(w * h) { T }
        px[1 * w + 1] = G; px[2 * w + 2] = G
        val r = LogoCleaner.clean(px, w, h)
        assertEquals(2, r.width); assertEquals(2, r.height)
        assertEquals(T, r.pixels[1]) // canto vira transparente
    }

    @Test fun imagemTodaBrancaFicaComoEstava() {
        val px = IntArray(9) { W }
        val r = LogoCleaner.clean(px, 3, 3)
        assertEquals(3, r.width)
    }
}
