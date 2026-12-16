package br.com.arenaguaracy.replay

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Estado compartilhado entre o serviço e a tela. */
object Status {
    @Volatile var running = false
    val cameras: MutableMap<String, String> = java.util.Collections.synchronizedMap(linkedMapOf())
    @Volatile var buttons = ""
    @Volatile var queue = 0
    @Volatile var sent = 0
    @Volatile var lastClip = ""
    /** "A"/"B" quando a tela pede para aprender o próximo botão apertado */
    @Volatile var learnTarget: String? = null
    @Volatile var learned: String? = null

    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(msg: String) {
        android.util.Log.i("ArenaReplay", msg)
        synchronized(lines) {
            lines.addFirst("${fmt.format(Date())}  $msg")
            while (lines.size > 60) lines.removeLast()
        }
    }

    fun logText(): String = synchronized(lines) { lines.joinToString("\n") }
}
