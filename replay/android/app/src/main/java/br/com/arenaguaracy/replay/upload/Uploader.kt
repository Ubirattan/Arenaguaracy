package br.com.arenaguaracy.replay.upload

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fila de envio dos lances. Cada lance vira um arquivo .json na pasta da fila;
 * se a internet cair, tenta de novo até conseguir. Nada se perde ao reiniciar.
 */
class Uploader(
    private val queueDir: File,
    private val server: () -> String,
    private val token: () -> String,
    private val log: (String) -> Unit,
) {
    @Volatile private var running = true
    @Volatile var pending = 0; private set
    @Volatile var sent = 0; private set
    private val lock = Object()

    init { queueDir.mkdirs() }

    fun enqueue(video: File, thumb: File, camera: String, recordedAtIso: String) {
        val job = JSONObject().put("video", video.absolutePath).put("thumb", thumb.absolutePath)
            .put("camera", camera).put("recorded_at", recordedAtIso)
        File(queueDir, "${System.currentTimeMillis()}-$camera.json").writeText(job.toString())
        synchronized(lock) { lock.notifyAll() }
    }

    fun stop() { running = false; synchronized(lock) { lock.notifyAll() } }

    fun loop() {
        var backoff = 5_000L
        while (running) {
            val jobs = queueDir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()
            pending = jobs.size
            if (jobs.isEmpty() || server().isBlank() || token().isBlank()) {
                synchronized(lock) { lock.wait(15_000) }; continue
            }
            var ok = true
            for (f in jobs) {
                if (!running) return
                ok = process(f)
                if (!ok) break
            }
            if (ok) backoff = 5_000L
            else { synchronized(lock) { lock.wait(backoff) }; backoff = (backoff * 2).coerceAtMost(300_000L) }
        }
    }

    private fun process(f: File): Boolean {
        val job = runCatching { JSONObject(f.readText()) }.getOrElse { f.delete(); return true }
        val video = File(job.getString("video"))
        val thumb = File(job.getString("thumb"))
        if (!video.exists()) { f.delete(); return true }
        return try {
            if (!job.has("clip_id")) {
                val r = api(JSONObject().put("action", "start").put("camera_label", job.getString("camera"))
                    .put("recorded_at", job.getString("recorded_at")))
                job.put("clip_id", r.getString("clip_id")).put("video_url", r.getString("video_upload_url"))
                    .put("thumb_url", r.getString("thumb_upload_url"))
                f.writeText(job.toString())
            }
            val vOk = put(job.getString("video_url"), video, "video/mp4")
            val tOk = !thumb.exists() || put(job.getString("thumb_url"), thumb, "image/jpeg")
            if (!vOk || !tOk) {
                // URL vencida ou recusada: marca erro e recomeça com URL nova
                runCatching { api(JSONObject().put("action", "fail").put("clip_id", job.getString("clip_id"))) }
                job.remove("clip_id"); f.writeText(job.toString())
                return false
            }
            api(JSONObject().put("action", "done").put("clip_id", job.getString("clip_id")).put("size_bytes", video.length()))
            video.delete(); thumb.delete(); f.delete()
            sent++
            log("Lance enviado (câmera ${job.getString("camera")})")
            true
        } catch (e: Exception) {
            log("Envio pendente: ${e.message}")
            false
        }
    }

    fun api(body: JSONObject): JSONObject {
        val url = server().trimEnd('/') + "/functions/v1/replay-ingest"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-device-token", token())
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (code !in 200..299) throw IOException(json.optString("error", "HTTP $code"))
            return json
        } finally { c.disconnect() }
    }

    /** true = enviado (ou já existia); false = URL recusada (precisa de nova). */
    private fun put(url: String, file: File, type: String): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "PUT"; c.doOutput = true
            c.connectTimeout = 15_000; c.readTimeout = 120_000
            c.setRequestProperty("Content-Type", type)
            c.setFixedLengthStreamingMode(file.length())
            c.outputStream.use { out -> file.inputStream().use { it.copyTo(out, 64 * 1024) } }
            val code = c.responseCode
            if (code in 200..299) return true
            val err = c.errorStream?.bufferedReader()?.readText() ?: ""
            if (code in 400..499 && Regex("exist|Duplicate", RegexOption.IGNORE_CASE).containsMatchIn(err)) return true
            if (code in 400..499) { log("Envio recusado ($code): ${err.take(120)}"); return false }
            throw IOException("Servidor respondeu $code")
        } finally { c.disconnect() }
    }
}
