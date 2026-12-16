package br.com.arenaguaracy.replay.rtsp

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest

/**
 * Cliente RTSP mínimo (RTP sobre TCP intercalado), somente vídeo H.264/H.265.
 * Compatível com câmeras IP comuns (Intelbras, Hikvision, Dahua...).
 * Autenticação Basic e Digest.
 */
class RtspClient(
    url: String,
    user: String? = null,
    pass: String? = null,
    private val listener: StreamListener,
    private val log: (String) -> Unit = {},
) {
    private val uri = URI(url.trim())
    private val user: String = user?.takeIf { it.isNotEmpty() } ?: uri.userInfo?.substringBefore(':')?.let(::decodePct) ?: ""
    private val pass: String = pass?.takeIf { it.isNotEmpty() } ?: uri.userInfo?.substringAfter(':', "")?.let(::decodePct) ?: ""
    /** URL sem usuário/senha (é a que vai nos comandos RTSP) */
    private val baseUrl = URI(uri.scheme, null, uri.host, if (uri.port > 0) uri.port else 554, uri.rawPath?.ifEmpty { null }?.let(::decodePct) ?: "/", uri.rawQuery?.let(::decodePct), null).toString()

    @Volatile private var socket: Socket? = null
    @Volatile private var running = true
    private var cseq = 0
    private var session: String? = null
    private var authHeader: ((String, String) -> String)? = null
    private lateinit var out: OutputStream
    private lateinit var input: DataInputStream

    var bytesReceived = 0L; private set

    fun stop() { running = false; runCatching { socket?.close() } }

    /** Conecta e recebe vídeo até stop() ou erro (lança exceção). */
    fun run() {
        val s = Socket()
        socket = s
        s.connect(InetSocketAddress(uri.host, if (uri.port > 0) uri.port else 554), 8000)
        s.soTimeout = 10000
        s.tcpNoDelay = true
        out = s.getOutputStream()
        input = DataInputStream(BufferedInputStream(s.getInputStream(), 65536))
        try {
            request("OPTIONS", baseUrl)
            val desc = request("DESCRIBE", baseUrl, mapOf("Accept" to "application/sdp"))
            val contentBase = desc.headers["content-base"] ?: desc.headers["content-location"] ?: baseUrl
            val media = Sdp.parseVideo(desc.body) ?: throw IOException("A câmera não oferece vídeo H.264/H.265")
            log("Vídeo ${media.codec}, payload ${media.payloadType}")

            val params = media.paramSets.toMutableList()
            var configured = false
            fun tryConfigure() {
                if (configured) return
                val sps = params.firstOrNull { NalTypes.type(media.codec, it) == if (media.codec == Codec.H264) 7 else 33 } ?: return
                val needed = if (media.codec == Codec.H264) setOf(7, 8) else setOf(32, 33, 34)
                if (!needed.all { t -> params.any { NalTypes.type(media.codec, it) == t } }) return
                val (w, h) = SpsParser.size(media.codec, sps)
                val ordered = needed.sorted().map { t -> params.first { NalTypes.type(media.codec, it) == t } }
                listener.onConfig(media.codec, ordered, w, h)
                configured = true
            }
            tryConfigure()

            val control = Sdp.resolveControl(contentBase, media.control)
            val setup = request("SETUP", control, mapOf("Transport" to "RTP/AVP/TCP;unicast;interleaved=0-1"))
            session = setup.headers["session"]?.substringBefore(';')?.trim()
                ?: throw IOException("Câmera não informou a sessão")
            val timeout = setup.headers["session"]?.substringAfter("timeout=", "60")?.trim()?.toIntOrNull() ?: 60
            request("PLAY", Sdp.playUrl(contentBase, baseUrl), mapOf("Range" to "npt=0.000-"))

            val depack = Depacketizer(media.codec, { au ->
                tryConfigure()
                if (configured) listener.onAccessUnit(au)
            }) { ps ->
                val t = NalTypes.type(media.codec, ps)
                params.removeAll { NalTypes.type(media.codec, it) == t }
                params.add(ps)
                tryConfigure()
            }

            var lastKeepAlive = System.currentTimeMillis()
            val buf = ByteArray(65536)
            while (running) {
                val b = input.read()
                if (b < 0) throw IOException("Conexão encerrada pela câmera")
                if (b == '$'.code) {
                    val channel = input.readUnsignedByte()
                    val len = input.readUnsignedShort()
                    input.readFully(buf, 0, len)
                    bytesReceived += len + 4
                    if (channel == 0 && len >= 12) handleRtp(buf, len, media.payloadType, depack)
                } else if (b == 'R'.code) {
                    readResponseAfterFirstByte() // resposta ao keep-alive
                }
                val now = System.currentTimeMillis()
                if (now - lastKeepAlive > (timeout * 1000L / 2).coerceIn(5000, 30000)) {
                    lastKeepAlive = now
                    send("GET_PARAMETER", baseUrl, emptyMap())
                }
            }
        } finally {
            runCatching { if (session != null) send("TEARDOWN", baseUrl, emptyMap()) }
            runCatching { s.close() }
        }
    }

    private fun handleRtp(p: ByteArray, len: Int, pt: Int, depack: Depacketizer) {
        val v0 = p[0].toInt() and 0xFF
        if (v0 shr 6 != 2) return
        val cc = v0 and 0x0F
        val ext = v0 and 0x10 != 0
        val padding = v0 and 0x20 != 0
        val marker = p[1].toInt() and 0x80 != 0
        if ((p[1].toInt() and 0x7F) != pt) return
        val seq = ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF)
        val ts = ((p[4].toLong() and 0xFF) shl 24) or ((p[5].toLong() and 0xFF) shl 16) or
            ((p[6].toLong() and 0xFF) shl 8) or (p[7].toLong() and 0xFF)
        var off = 12 + cc * 4
        if (ext) {
            if (off + 4 > len) return
            val extLen = ((p[off + 2].toInt() and 0xFF) shl 8) or (p[off + 3].toInt() and 0xFF)
            off += 4 + extLen * 4
        }
        var end = len
        if (padding) end -= p[len - 1].toInt() and 0xFF
        if (off >= end) return
        depack.onPacket(p, off, end - off, ts, marker, seq)
    }

    class Response(val status: Int, val headers: Map<String, String>, val body: String)

    private fun send(method: String, url: String, headers: Map<String, String>) {
        val sb = StringBuilder("$method $url RTSP/1.0\r\nCSeq: ${++cseq}\r\nUser-Agent: ArenaReplay/1.0\r\n")
        session?.let { sb.append("Session: $it\r\n") }
        authHeader?.let { sb.append("Authorization: ${it(method, url)}\r\n") }
        headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun request(method: String, url: String, headers: Map<String, String> = emptyMap()): Response {
        send(method, url, headers)
        var r = readResponse()
        if (r.status == 401 && authHeader == null) {
            val challenge = r.headers["www-authenticate"] ?: throw IOException("Câmera pediu senha sem informar o método")
            authHeader = buildAuth(challenge)
            send(method, url, headers)
            r = readResponse()
        }
        if (r.status == 401) throw IOException("Usuário ou senha da câmera incorretos")
        if (r.status !in 200..299) throw IOException("Câmera respondeu $method com erro ${r.status}")
        return r
    }

    private fun readResponse(): Response {
        // ignora pacotes de vídeo que cheguem antes da resposta
        while (true) {
            val b = input.read()
            if (b < 0) throw IOException("Conexão encerrada pela câmera")
            if (b == '$'.code) { input.readUnsignedByte(); input.skipBytes(input.readUnsignedShort()); continue }
            if (b == 'R'.code) return readResponseAfterFirstByte()
        }
    }

    private fun readLine(): String {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) throw IOException("Conexão encerrada")
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 8192) throw IOException("Resposta inválida")
        }
        return sb.toString()
    }

    private fun readResponseAfterFirstByte(): Response {
        val status = ("R" + readLine()).split(" ").getOrNull(1)?.toIntOrNull() ?: 0
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine()
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) {
                val k = line.substring(0, i).trim().lowercase()
                val v = line.substring(i + 1).trim()
                // várias linhas WWW-Authenticate: preferimos Digest
                if (k == "www-authenticate" && headers[k]?.startsWith("Digest", true) == true) continue
                headers[k] = v
            }
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(len).also { input.readFully(it) }
        return Response(status, headers, String(body, Charsets.ISO_8859_1))
    }

    private fun buildAuth(challenge: String): (String, String) -> String {
        if (challenge.startsWith("Basic", true)) {
            val token = B64.encode("$user:$pass".toByteArray())
            return { _, _ -> "Basic $token" }
        }
        val p = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""").findAll(challenge)
            .associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        val realm = p["realm"] ?: ""
        val nonce = p["nonce"] ?: ""
        val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val ha1 = md5("$user:$realm:$pass")
        var nc = 0
        return { method, url ->
            val ha2 = md5("$method:$url")
            if (qop != null) {
                nc++
                val ncs = "%08x".format(nc)
                val cnonce = md5(System.nanoTime().toString()).take(16)
                val resp = md5("$ha1:$nonce:$ncs:$cnonce:$qop:$ha2")
                """Digest username="$user", realm="$realm", nonce="$nonce", uri="$url", response="$resp", qop=$qop, nc=$ncs, cnonce="$cnonce""""
            } else {
                val resp = md5("$ha1:$nonce:$ha2")
                """Digest username="$user", realm="$realm", nonce="$nonce", uri="$url", response="$resp""""
            }
        }
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.ISO_8859_1))
        .joinToString("") { "%02x".format(it) }

    companion object {
        fun decodePct(s: String): String = java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    }
}

object Sdp {
    class Video(val codec: Codec, val payloadType: Int, val control: String?, val paramSets: List<ByteArray>)

    fun parseVideo(sdp: String): Video? {
        val sections = sdp.split(Regex("\r?\n(?=m=)"))
        for (sec in sections) {
            if (!sec.startsWith("m=video")) continue
            val lines = sec.lines().map { it.trim() }
            val pts = lines.first().split(" ").drop(3).mapNotNull { it.toIntOrNull() }
            for (pt in pts) {
                val rtpmap = lines.firstOrNull { it.startsWith("a=rtpmap:$pt ") } ?: continue
                val enc = rtpmap.substringAfter(' ').substringBefore('/').uppercase()
                val codec = when (enc) { "H264" -> Codec.H264; "H265", "HEVC" -> Codec.H265; else -> null } ?: continue
                val fmtp = lines.firstOrNull { it.startsWith("a=fmtp:$pt ") }?.substringAfter(' ') ?: ""
                val params = fmtp.split(';').map { it.trim() }.associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
                val sets = ArrayList<ByteArray>()
                if (codec == Codec.H264) params["sprop-parameter-sets"]?.split(',')?.forEach { if (it.isNotBlank()) sets.add(B64.decode(it)) }
                else listOf("sprop-vps", "sprop-sps", "sprop-pps").forEach { k -> params[k]?.split(',')?.forEach { if (it.isNotBlank()) sets.add(B64.decode(it)) } }
                val control = lines.firstOrNull { it.startsWith("a=control:") }?.substringAfter("a=control:")
                return Video(codec, pt, control, sets.filter { it.isNotEmpty() })
            }
        }
        return null
    }

    fun resolveControl(base: String, control: String?): String = when {
        control.isNullOrEmpty() || control == "*" -> base
        control.startsWith("rtsp://", true) -> control
        base.endsWith("/") -> base + control
        else -> "$base/$control"
    }

    fun playUrl(contentBase: String, fallback: String) = contentBase.ifEmpty { fallback }
}
