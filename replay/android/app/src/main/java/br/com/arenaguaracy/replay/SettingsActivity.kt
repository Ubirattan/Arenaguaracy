package br.com.arenaguaracy.replay

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Configuração do aparelho: servidor, câmeras e botões. */
class SettingsActivity : Activity() {
    private lateinit var cfg: Config
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var learnInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        render()
    }

    private fun render() {
        val col = Ui.column(this)
        col.addView(Ui.title(this, "Configurações"))
        col.addView(Ui.button(this, "Importar arquivo arena-replay.json") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 10)
        })

        col.addView(Ui.label(this, "Servidor (endereço do Supabase)"))
        val server = Ui.input(this, cfg.serverUrl, "https://xxxx.supabase.co"); col.addView(server)
        col.addView(Ui.label(this, "Chave do aparelho (gerada no painel)"))
        val token = Ui.input(this, cfg.deviceToken, "arp_...", password = true); col.addView(token)

        val camFields = Config.CAMERAS.associateWith { c ->
            col.addView(Ui.label(this, "Câmera $c — endereço RTSP", 16f, Ui.GREEN))
            val url = Ui.input(this, cfg.camUrl(c), "rtsp://192.168.1.10:554/cam/realmonitor?channel=1&subtype=0"); col.addView(url)
            val user = Ui.input(this, cfg.camUser(c), "usuário (ex.: admin)"); col.addView(user)
            val pass = Ui.input(this, cfg.camPass(c), "senha", password = true); col.addView(pass)
            Triple(url, user, pass)
        }

        col.addView(Ui.label(this, "Qualidade do lance (altura em pixels: 480 ou 720)"))
        val height = Ui.input(this, cfg.height.toString(), "480"); col.addView(height)
        col.addView(Ui.label(this, "Velocidade da placa dos botões (115200 no firmware Arena Replay)"))
        val baud = Ui.input(this, cfg.baud.toString(), "115200"); col.addView(baud)
        val both = CheckBox(this).apply { text = "Cada botão gera lance das duas câmeras"; isChecked = cfg.bothCameras; setTextColor(Ui.LIGHT) }
        col.addView(both)

        col.addView(Ui.label(this, "Botões da quadra", 16f, Ui.GREEN))
        learnInfo = Ui.label(this, buttonsText()); col.addView(learnInfo)
        col.addView(Ui.row(this,
            Ui.button(this, "Aprender botão A", primary = false) { learn("A") },
            Ui.button(this, "Aprender botão B", primary = false) { learn("B") },
        ))

        col.addView(Ui.button(this, "Salvar e reiniciar") {
            cfg.serverUrl = server.text.toString(); cfg.deviceToken = token.text.toString()
            camFields.forEach { (c, f) -> cfg.setCam(c, f.first.text.toString(), f.second.text.toString(), f.third.text.toString()) }
            cfg.height = height.text.toString().toIntOrNull()?.coerceIn(240, 1080) ?: 480
            cfg.baud = baud.text.toString().toIntOrNull() ?: 115200
            cfg.bothCameras = both.isChecked
            restartService()
            Toast.makeText(this, "Configurações salvas", Toast.LENGTH_SHORT).show()
            finish()
        })
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.NAVY); addView(col) })
    }

    private fun buttonsText() = Config.CAMERAS.joinToString("\n") { c ->
        "Botão da câmera $c: " + cfg.buttonPattern(c).ifEmpty { "(automático: primeiro botão apertado)" }
    }

    private fun learn(cam: String) {
        Status.learned = null
        Status.learnTarget = cam
        learnInfo.text = "Aperte agora o botão da quadra que deve gerar lance da câmera $cam..."
        handler.post(object : Runnable {
            override fun run() {
                if (Status.learnTarget == null) { learnInfo.text = (Status.learned ?: "") + "\n" + buttonsText(); return }
                handler.postDelayed(this, 300)
            }
        })
    }

    private fun restartService() {
        stopService(Intent(this, ReplayService::class.java))
        handler.postDelayed({ ReplayService.start(this) }, 800)
    }

    @Deprecated("API antiga, suficiente aqui")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        try {
            val text = contentResolver.openInputStream(uri)!!.bufferedReader().readText()
            cfg.import(text)
            Toast.makeText(this, "Configuração importada", Toast.LENGTH_LONG).show()
            restartService()
            render()
        } catch (e: Exception) {
            Toast.makeText(this, "Arquivo inválido: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
