package br.com.arenaguaracy.replay

import android.content.Context
import org.json.JSONObject

/** Configurações do aparelho (guardadas no próprio aparelho). */
class Config(context: Context) {
    private val p = context.getSharedPreferences("arena_replay", Context.MODE_PRIVATE)

    var serverUrl: String get() = p.getString("server_url", "")!!; set(v) = p.edit().putString("server_url", v.trim()).apply()
    var deviceToken: String get() = p.getString("device_token", "")!!; set(v) = p.edit().putString("device_token", v.trim()).apply()
    var baud: Int get() = p.getInt("baud", 115200); set(v) = p.edit().putInt("baud", v).apply()
    var height: Int get() = p.getInt("height", 480); set(v) = p.edit().putInt("height", v).apply()
    var clipSeconds: Int get() = p.getInt("clip_seconds", 20); set(v) = p.edit().putInt("clip_seconds", v).apply()
    /** true = cada botão gera lance das duas câmeras */
    var bothCameras: Boolean get() = p.getBoolean("both_cameras", false); set(v) = p.edit().putBoolean("both_cameras", v).apply()

    fun camUrl(cam: String) = p.getString("cam_${cam}_url", "")!!
    fun camUser(cam: String) = p.getString("cam_${cam}_user", "")!!
    fun camPass(cam: String) = p.getString("cam_${cam}_pass", "")!!
    fun setCam(cam: String, url: String, user: String, pass: String) = p.edit()
        .putString("cam_${cam}_url", url.trim()).putString("cam_${cam}_user", user.trim()).putString("cam_${cam}_pass", pass).apply()

    /** Texto que identifica o botão de cada câmera (ex.: "PRESS 4") */
    fun buttonPattern(cam: String) = p.getString("button_$cam", "")!!
    fun setButtonPattern(cam: String, v: String) = p.edit().putString("button_$cam", v.trim()).apply()

    /** Importa um arquivo arena-replay.json (gerado pelo painel/README). */
    fun import(json: String) {
        val j = JSONObject(json)
        j.optString("server_url").takeIf { it.isNotEmpty() }?.let { serverUrl = it }
        j.optString("device_token").takeIf { it.isNotEmpty() }?.let { deviceToken = it }
        if (j.has("baud")) baud = j.getInt("baud")
        if (j.has("height")) height = j.getInt("height")
        if (j.has("both_cameras")) bothCameras = j.getBoolean("both_cameras")
        for (c in CAMERAS) {
            val k = c.lowercase()
            if (j.has("cam_${k}_url")) setCam(c, j.optString("cam_${k}_url"), j.optString("cam_${k}_user"), j.optString("cam_${k}_pass"))
            if (j.has("button_$k")) setButtonPattern(c, j.optString("button_$k"))
        }
    }

    companion object { val CAMERAS = listOf("A", "B") }
}
