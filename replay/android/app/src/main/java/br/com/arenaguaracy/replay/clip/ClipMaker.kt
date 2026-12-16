package br.com.arenaguaracy.replay.clip

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import br.com.arenaguaracy.replay.record.SegmentRecorder
import com.google.common.collect.ImmutableList
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Monta o lance: junta os pedaços dos últimos N segundos, reduz para a
 * altura escolhida (padrão 480p, leve para TV Box), aplica a faixa de
 * patrocinadores e gera um MP4 H.264, além da miniatura JPEG.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class ClipMaker(private val context: Context, private val log: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    class Result(val video: File, val thumb: File)

    fun make(
        recorder: SegmentRecorder, pressMs: Long, seconds: Int, outHeight: Int,
        sponsorBar: (Int) -> Bitmap?, sourceSize: Pair<Int, Int>, outDir: File, name: String,
    ): Result? {
        // espera o vídeo até o momento do botão estar gravado (máx. 12 s)
        val deadline = System.currentTimeMillis() + 12_000
        while (!recorder.hasClosedUntil(pressMs) && System.currentTimeMillis() < deadline) {
            Thread.sleep(250)
            if (System.currentTimeMillis() - pressMs > 3_000) recorder.forceCloseIfCovers(pressMs)
        }
        val from = pressMs - seconds * 1000L
        val segs = recorder.lock(from, pressMs)
        try {
            if (segs.isEmpty()) { log("Sem vídeo gravado para esse momento"); return null }
            outDir.mkdirs()
            val out = File(outDir, "$name.mp4")
            val thumb = File(outDir, "$name.jpg")

            val (sw, sh) = sourceSize
            val h = outHeight.coerceAtMost(sh).let { it - it % 2 }
            val w = (h.toLong() * sw / sh).toInt().let { it - it % 2 }
            val effects = mutableListOf<androidx.media3.common.Effect>(
                Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT),
            )
            sponsorBar(w)?.let { bar ->
                val settings = OverlaySettings.Builder()
                    .setOverlayFrameAnchor(0f, 1f)      // borda de cima da faixa
                    .setBackgroundFrameAnchor(0f, 1f)   // no topo do vídeo
                    .build()
                effects.add(OverlayEffect(ImmutableList.of<TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(bar, settings))))
            }
            val fx = Effects(emptyList(), effects)
            val items = segs.map { s ->
                val start = (from - s.startMs).coerceAtLeast(0)
                val end = (pressMs.coerceAtMost(s.endMs) - s.startMs).coerceAtLeast(start + 100)
                val mi = MediaItem.Builder().setUri(Uri.fromFile(s.file))
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build(),
                    ).build()
                EditedMediaItem.Builder(mi).setRemoveAudio(true).setEffects(fx).build()
            }
            val composition = Composition.Builder(EditedMediaItemSequence(items)).build()

            val latch = CountDownLatch(1)
            var error: String? = null
            main.post {
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(if (h <= 480) 1_800_000 else 3_500_000).build())
                            .build(),
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { latch.countDown() }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            error = exportException.message ?: "erro ${exportException.errorCode}"
                            latch.countDown()
                        }
                    })
                    .build()
                transformer.start(composition, out.absolutePath)
            }
            if (!latch.await(180, TimeUnit.SECONDS)) { log("Tempo esgotado ao montar o lance"); return null }
            if (error != null || !out.exists() || out.length() == 0L) { log("Falha ao montar o lance: $error"); out.delete(); return null }

            makeThumb(out, thumb)
            return Result(out, thumb)
        } finally {
            recorder.unlock(segs)
        }
    }

    private fun makeThumb(video: File, thumb: File) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val bmp = r.getFrameAtTime(durMs * 1000 * 3 / 4, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return
            thumb.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (e: Exception) {
            log("Miniatura não gerada: ${e.message}")
        } finally {
            runCatching { r.release() }
        }
    }
}
