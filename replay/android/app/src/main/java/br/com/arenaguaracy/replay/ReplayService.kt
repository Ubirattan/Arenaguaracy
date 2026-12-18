package br.com.arenaguaracy.replay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import br.com.arenaguaracy.replay.clip.ClipMaker
import br.com.arenaguaracy.replay.clip.ClipPipeline
import br.com.arenaguaracy.replay.clip.PressDebouncer
import br.com.arenaguaracy.replay.clip.SponsorBar
import br.com.arenaguaracy.replay.record.SegmentRecorder
import br.com.arenaguaracy.replay.rtsp.AccessUnit
import br.com.arenaguaracy.replay.rtsp.Codec
import br.com.arenaguaracy.replay.rtsp.RtspClient
import br.com.arenaguaracy.replay.rtsp.StreamListener
import br.com.arenaguaracy.replay.upload.Uploader
import br.com.arenaguaracy.replay.usb.SerialButtons
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Serviço que roda o tempo todo na TV Box:
 * grava as câmeras, escuta os botões, monta e envia os lances.
 */
class ReplayService : Service() {
    private lateinit var cfg: Config
    private val threads = ArrayList<Thread>()
    @Volatile private var alive = true
    private val cams = HashMap<String, Camera>()
    private lateinit var uploader: Uploader
    private lateinit var buttons: SerialButtons
    private lateinit var sponsors: SponsorBar
    private lateinit var clipMaker: ClipMaker
    private lateinit var pipeline: ClipPipeline
    private val debouncer = PressDebouncer(PRESS_GAP_MS)

    inner class Camera(val label: String) {
        val recorder = SegmentRecorder(File(filesDir, "segments/$label"), { (cfg.clipSeconds + 25) * 1000L }) { Status.log("Câmera $label: $it") }
        @Volatile var size: Pair<Int, Int>? = null
        @Volatile var client: RtspClient? = null
        @Volatile var frames = 0
        @Volatile var lastError = ""

        fun loop() {
            var wait = 2000L
            while (alive) {
                val url = cfg.camUrl(label)
                if (url.isBlank()) { Status.cameras[label] = "não configurada"; Thread.sleep(5000); continue }
                val c = RtspClient(url, cfg.camUser(label), cfg.camPass(label), object : StreamListener {
                    override fun onConfig(codec: Codec, paramSets: List<ByteArray>, width: Int, height: Int) {
                        size = width to height; recorder.onConfig(codec, paramSets, width, height)
                    }
                    override fun onAccessUnit(au: AccessUnit) { frames++; recorder.onAccessUnit(au); wait = 2000L }
                }) { Status.log("Câmera $label: $it") }
                client = c
                try {
                    Status.cameras[label] = "conectando..."
                    c.run()
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    if (alive) Status.log("Câmera $label: $lastError")
                } finally {
                    recorder.closeCurrent()
                }
                if (!alive) break
                Status.cameras[label] = "sem sinal: $lastError"
                Thread.sleep(wait); wait = (wait * 2).coerceAtMost(30_000)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        cfg = Config(this)
        startForeground(1, notification())
        Status.running = true
        Status.log("Arena Replay iniciado")

        sponsors = SponsorBar(File(filesDir, "sponsors")) { Status.log(it) }
        clipMaker = ClipMaker(this) { Status.log(it) }
        pipeline = ClipPipeline(MAX_PENDING_CLIPS, { Status.log(it) }, ::buildClip)
        uploader = Uploader(File(filesDir, "queue"), { cfg.serverUrl }, { cfg.deviceToken }) { Status.log(it) }
        buttons = SerialButtons(this, { cfg.baud }, ::onSerialLine) { Status.log(it) }

        for (label in Config.CAMERAS) cams[label] = Camera(label)
        cams.values.forEach { cam -> thread("cam-${cam.label}") { cam.loop() } }
        thread("upload") { uploader.loop() }
        thread("buttons") { buttons.loop() }
        thread("status") { statusLoop() }
    }

    private fun thread(name: String, body: () -> Unit) {
        val t = Thread({ try { body() } catch (_: InterruptedException) {} catch (e: Exception) { Status.log("Erro em $name: ${e.message}") } }, name)
        t.isDaemon = true; t.start(); threads.add(t)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_PRESS)?.let { requestClip(it, "tela") }
        return START_STICKY
    }

    override fun onDestroy() {
        alive = false
        Status.running = false
        cams.values.forEach { it.client?.stop() }
        uploader.stop(); buttons.stop()
        threads.forEach { it.interrupt() }
        pipeline.shutdown()
        super.onDestroy()
    }

    private fun onSerialLine(line: String) {
        if (line == "PING" || line.startsWith("ARENA_REPLAY") || line.startsWith("STATE")) return
        Status.learnTarget?.let { target ->
            cfg.setButtonPattern(target, line)
            Status.learnTarget = null
            Status.learned = "Botão $target = \"$line\""
            Status.log("Aprendido: botão da câmera $target = \"$line\"")
            return
        }
        // Configuração automática: os 2 primeiros botões diferentes viram A e B
        if (line.startsWith("PRESS ") && Config.CAMERAS.none { cfg.buttonPattern(it) == line }) {
            Config.CAMERAS.firstOrNull { cfg.buttonPattern(it).isBlank() }?.let {
                cfg.setButtonPattern(it, line); Status.log("Botão \"$line\" associado à câmera $it")
            }
        }
        val cam = Config.CAMERAS.firstOrNull { cfg.buttonPattern(it).isNotBlank() && line.contains(cfg.buttonPattern(it)) }
        if (cam == null) { Status.log("Sinal da placa não reconhecido: $line"); return }
        requestClip(cam, "botão")
    }

    private fun requestClip(cam: String, origin: String) {
        val press = System.currentTimeMillis()
        if (!debouncer.accept(cam, press)) {
            Status.log("Aperto repetido do botão da câmera $cam ignorado")
            return
        }
        val targets = if (cfg.bothCameras) Config.CAMERAS else listOf(cam)
        Status.log("Lance pedido pelo $origin (câmera ${targets.joinToString("+")})")
        for (t in targets) {
            val c = cams[t] ?: continue
            if (c.size == null) { Status.log("Câmera $t sem imagem: lance não gerado"); continue }
            pipeline.submit(c.recorder, t, press, cfg.clipSeconds)
        }
    }

    /** Roda na fila de montagem, com os pedaços já travados pelo ClipPipeline. */
    private fun buildClip(r: ClipPipeline.Reservation) {
        val cam = cams[r.label] ?: return
        val size = cam.size ?: run { Status.log("Câmera ${cam.label} sem imagem: lance não gerado"); return }
        val press = r.pressMs
        val name = "${press}-${cam.label}"
        val t0 = System.currentTimeMillis()
        val res = clipMaker.make(r.segments, r.fromMs, press, cfg.height, { sponsors.bar(it) }, size, File(filesDir, "clips"), name)
            ?: return
        Status.lastClip = "Câmera ${cam.label} — ${(res.video.length() / 1024)} KB em ${(System.currentTimeMillis() - t0) / 1000}s"
        Status.log("Lance montado: ${Status.lastClip}")
        uploader.enqueue(res.video, res.thumb, cam.label, iso(press))
    }

    private fun statusLoop() {
        var lastConfig = 0L
        var lastBeat = 0L
        val seen = HashMap<String, Int>()
        while (alive) {
            val now = System.currentTimeMillis()
            for ((label, cam) in cams) {
                val fps = (cam.frames - (seen[label] ?: 0)) / 5.0
                seen[label] = cam.frames
                if (cam.recorder.lastFrameMs > now - 5000) Status.cameras[label] = "gravando — ${cam.recorder.videoInfo}, ${"%.0f".format(fps)} qps"
            }
            Status.buttons = buttons.connected.ifEmpty { "não conectada" }
            Status.queue = uploader.pending; Status.sent = uploader.sent
            if (cfg.serverUrl.isNotBlank() && cfg.deviceToken.isNotBlank()) {
                if (now - lastConfig > 30 * 60_000) runCatching {
                    val r = uploader.api(JSONObject().put("action", "config"))
                    cfg.clipSeconds = r.optInt("clip_seconds", 20)
                    val arr = r.optJSONArray("sponsors")
                    sponsors.update((0 until (arr?.length() ?: 0)).map { arr!!.getJSONObject(it).getString("url") })
                    Status.log("Configuração recebida: lance de ${cfg.clipSeconds}s, ${arr?.length() ?: 0} patrocinadores")
                    lastConfig = now
                }.onFailure { Status.log("Servidor: ${it.message}"); lastConfig = now - 25 * 60_000 }
                if (now - lastBeat > 60_000) runCatching {
                    val st = JSONObject().put("cameras", JSONObject(HashMap(Status.cameras) as Map<*, *>)).put("buttons", Status.buttons)
                        .put("queue", Status.queue).put("version", BuildConfigVersion)
                    uploader.api(JSONObject().put("action", "heartbeat").put("status", st))
                    lastBeat = now
                }
            }
            Thread.sleep(5000)
        }
    }

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun notification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("replay", "Arena Replay", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "replay") else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setContentTitle("Arena Replay").setContentText("Gravando as câmeras da quadra")
            .setSmallIcon(R.drawable.ic_replay).setContentIntent(pi).setOngoing(true).build()
    }

    companion object {
        const val EXTRA_PRESS = "press"
        const val BuildConfigVersion = "1.2"
        /** Intervalo mínimo entre dois lances do mesmo botão. */
        const val PRESS_GAP_MS = 5_000L
        /** Máximo de lances esperando montagem (cada um segura ~20 s de vídeo no disco). */
        const val MAX_PENDING_CLIPS = 8

        fun start(context: Context, press: String? = null) {
            val i = Intent(context, ReplayService::class.java)
            press?.let { i.putExtra(EXTRA_PRESS, it) }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
    }
}
