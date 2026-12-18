package br.com.arenaguaracy.replay.clip

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Faixa de patrocinadores no topo do vídeo (como no app da quadra).
 * Logos baixados do painel e guardados em cache no aparelho.
 */
class SponsorBar(private val cacheDir: File, private val log: (String) -> Unit) {
    @Volatile private var logos: List<Bitmap> = emptyList()
    private val bars = HashMap<Int, Bitmap>()

    /** Baixa os logos (URLs públicas). Mantém os anteriores se falhar. */
    fun update(urls: List<String>) {
        cacheDir.mkdirs()
        val list = ArrayList<Bitmap>()
        for ((i, u) in urls.withIndex()) {
            val f = File(cacheDir, "logo_$i")
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 15000
                if (c.responseCode == 200) c.inputStream.use { inp -> f.outputStream().use { inp.copyTo(it) } }
                c.disconnect()
            } catch (e: Exception) { log("Logo não baixado: ${e.message}") }
            BitmapFactory.decodeFile(f.absolutePath)?.let { list.add(clean(it)) }
        }
        cacheDir.listFiles()?.filter { it.name.startsWith("logo_") && (it.name.removePrefix("logo_").toIntOrNull() ?: 0) >= urls.size }?.forEach { it.delete() }
        synchronized(bars) { bars.clear(); logos = list }
    }

    /** Tira o fundo branco/transparente das bordas e corta as sobras (só o símbolo). */
    private fun clean(src: Bitmap): Bitmap = try {
        // limita o tamanho para o processamento ser rápido
        val b = if (src.height > 300) Bitmap.createScaledBitmap(src, src.width * 300 / src.height, 300, true) else src
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val r = LogoCleaner.clean(px, w, h)
        Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888)
    } catch (e: Exception) { log("Logo: ${e.message}"); src }

    /** Faixa com a largura do vídeo. Sem patrocinadores: só a marca Arena Replay. */
    fun bar(width: Int): Bitmap = synchronized(bars) {
        bars.getOrPut(width) { draw(width) }
    }

    private fun draw(width: Int): Bitmap {
        val h = (width * 0.085f).toInt().coerceAtLeast(36).let { it - it % 2 }
        val bmp = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.argb(150, 11, 37, 69))
        val pad = h * 0.12f
        // marca à esquerda
        val brand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = h * 0.36f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(18, 183, 106) }
        c.drawCircle(pad + h * 0.3f, h / 2f, h * 0.3f, green)
        val tri = android.graphics.Path().apply {
            val cx = pad + h * 0.3f; val cy = h / 2f; val r = h * 0.14f
            moveTo(cx - r * 0.7f, cy - r); lineTo(cx + r, cy); lineTo(cx - r * 0.7f, cy + r); close()
        }
        c.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val brandX = pad + h * 0.7f
        c.drawText("ARENA REPLAY", brandX, h / 2f + brand.textSize * 0.35f, brand)
        val brandEnd = brandX + brand.measureText("ARENA REPLAY") + pad * 2

        val ls = logos
        if (ls.isNotEmpty()) {
            val slot = (width - brandEnd - pad) / ls.size
            ls.forEachIndexed { i, logo ->
                val boxH = h - pad * 2
                val maxW = slot - pad
                val scale = minOf(boxH / logo.height, maxW / logo.width)
                val lw = logo.width * scale; val lh = logo.height * scale
                val x = brandEnd + i * slot + (slot - lw) / 2
                val y = (h - lh) / 2
                c.drawBitmap(logo, null, RectF(x, y, x + lw, y + lh), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
        return bmp
    }
}
