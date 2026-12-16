package br.com.arenaguaracy.replay

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ScrollView
import android.widget.TextView

/** Tela principal: mostra o estado das câmeras, dos botões e dos envios. */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var logView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReplayService.start(this)
        val col = Ui.column(this)
        col.addView(Ui.title(this, "▶ Arena Replay"))
        col.addView(Ui.label(this, "Arena Guaracy — replay da quadra", 14f, Ui.GREEN))
        status = Ui.label(this, "", 18f)
        col.addView(status)
        col.addView(Ui.row(this,
            Ui.button(this, "Lance câmera A") { ReplayService.start(this, "A") },
            Ui.button(this, "Lance câmera B") { ReplayService.start(this, "B") },
            Ui.button(this, "Configurações", primary = false) { startActivity(Intent(this, SettingsActivity::class.java)) },
        ))
        col.addView(Ui.label(this, "Eventos", 16f, Ui.GREEN))
        logView = Ui.label(this, "", 13f).apply { typeface = Typeface.MONOSPACE }
        col.addView(logView)
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.NAVY); addView(col) })
    }

    private val tick = object : Runnable {
        override fun run() {
            val cfg = Config(this@MainActivity)
            val sb = StringBuilder()
            for (c in Config.CAMERAS) sb.append("Câmera $c: ${Status.cameras[c] ?: "—"}\n")
            sb.append("Placa dos botões: ${Status.buttons.ifEmpty { "—" }}\n")
            sb.append("Envio: ${Status.queue} na fila · ${Status.sent} enviados")
            if (cfg.serverUrl.isBlank() || cfg.deviceToken.isBlank()) sb.append("\n⚠ Servidor não configurado (os lances ficam guardados até configurar)")
            if (Status.lastClip.isNotEmpty()) sb.append("\nÚltimo lance: ${Status.lastClip}")
            status.text = sb.toString()
            logView.text = Status.logText()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }
}
