package br.com.arenaguaracy.replay.rtsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Simula uma câmera IP: o ffmpeg gera vídeo real e empacota em RTP (UDP);
 * um mini servidor RTSP com senha (Digest) repassa os pacotes pelo TCP.
 * Verifica se o cliente autentica, recebe os quadros e reconstrói o vídeo
 * corretamente (o resultado é decodificado de novo pelo ffprobe).
 */
class RtspClientTest {
    private fun hasFfmpeg() = runCatching { ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0 }.getOrDefault(false)

    @Test fun h264_digest() = runCase("libx264", "H264", 1280, 720, Codec.H264)
    @Test fun h265_digest() = runCase("libx265", "H265", 1920, 1080, Codec.H265)

    private fun runCase(encoder: String, enc: String, w: Int, h: Int, codec: Codec) {
        assumeTrue(hasFfmpeg())
        val udp = DatagramSocket(0)
        val tmp = File.createTempFile("cam", ".sdp")
        val ff = ProcessBuilder(
            "ffmpeg", "-v", "error", "-re", "-f", "lavfi", "-i", "testsrc2=size=${w}x$h:rate=25", "-t", "6",
            "-c:v", encoder, "-g", "25", "-pix_fmt", "yuv420p", "-preset", "ultrafast",
            "-f", "rtp", "-payload_type", "96", "-sdp_file", tmp.absolutePath, "rtp://127.0.0.1:${udp.localPort}",
        ).redirectErrorStream(true).start()

        val server = ServerSocket(0)
        val realm = "IP Camera"; val nonce = "abc123"; val user = "admin"; val pass = "s3nh@!"
        Thread {
            server.accept().use { s ->
                val inp = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val out = s.getOutputStream()
                fun md5(x: String) = MessageDigest.getInstance("MD5").digest(x.toByteArray()).joinToString("") { "%02x".format(it) }
                while (true) {
                    val first = inp.readLine() ?: return@Thread
                    val method = first.substringBefore(' '); val uri = first.split(' ')[1]
                    val hdr = HashMap<String, String>()
                    while (true) { val l = inp.readLine() ?: break; if (l.isEmpty()) break; hdr[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim() }
                    val cseq = hdr["cseq"]
                    val auth = hdr["authorization"]
                    val expected = md5("${md5("$user:$realm:$pass")}:$nonce:${md5("$method:$uri")}")
                    if (method != "OPTIONS" && (auth == null || !auth.contains("response=\"$expected\""))) {
                        out.write("RTSP/1.0 401 Unauthorized\r\nCSeq: $cseq\r\nWWW-Authenticate: Basic realm=\"$realm\"\r\nWWW-Authenticate: Digest realm=\"$realm\", nonce=\"$nonce\"\r\n\r\n".toByteArray()); continue
                    }
                    when (method) {
                        "OPTIONS" -> out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nPublic: DESCRIBE, SETUP, PLAY\r\n\r\n".toByteArray())
                        "DESCRIBE" -> {
                            while (tmp.length() == 0L) Thread.sleep(50)
                            Thread.sleep(200)
                            val sdp = tmp.readText().replace("a=rtpmap:96 $enc/90000", "a=rtpmap:96 $enc/90000\r\na=control:trackID=1")
                            val b = sdp.toByteArray()
                            out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nContent-Base: rtsp://127.0.0.1:${server.localPort}/live/\r\nContent-Type: application/sdp\r\nContent-Length: ${b.size}\r\n\r\n".toByteArray()); out.write(b)
                        }
                        "SETUP" -> {
                            assertEquals("rtsp://127.0.0.1:${server.localPort}/live/trackID=1", uri)
                            out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: 12345678;timeout=60\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n\r\n".toByteArray())
                        }
                        "PLAY" -> {
                            out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: 12345678\r\n\r\n".toByteArray()); out.flush()
                            val pk = DatagramPacket(ByteArray(65536), 65536)
                            udp.soTimeout = 3000
                            try {
                                while (true) {
                                    udp.receive(pk)
                                    val hdr4 = byteArrayOf('$'.code.toByte(), 0, (pk.length shr 8).toByte(), pk.length.toByte())
                                    synchronized(out) { out.write(hdr4); out.write(pk.data, 0, pk.length) }
                                }
                            } catch (_: Exception) { return@Thread }
                        }
                        else -> out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n\r\n".toByteArray())
                    }
                    out.flush()
                }
            }
        }.start()

        val frames = AtomicInteger(); val keys = AtomicInteger()
        var size: Pair<Int, Int>? = null
        val annexB = File.createTempFile("out", if (codec == Codec.H264) ".h264" else ".h265")
        val fos = annexB.outputStream()
        val done = CountDownLatch(1)
        lateinit var client: RtspClient
        client = RtspClient("rtsp://$user:s3nh%40!@127.0.0.1:${server.localPort}/live", listener = object : StreamListener {
            override fun onConfig(codec: Codec, paramSets: List<ByteArray>, width: Int, height: Int) {
                size = width to height
                paramSets.forEach { fos.write(byteArrayOf(0, 0, 0, 1)); fos.write(it) }
            }
            override fun onAccessUnit(au: AccessUnit) {
                frames.incrementAndGet(); if (au.isKey) keys.incrementAndGet()
                fos.write(au.toAnnexB())
                if (frames.get() >= 100) { client.stop(); done.countDown() }
            }
        })
        Thread { runCatching { client.run() }; done.countDown() }.start()
        assertTrue("tempo esgotado", done.await(30, TimeUnit.SECONDS))
        fos.close(); ff.destroy(); udp.close(); server.close()

        assertEquals(w to h, size)
        assertTrue("quadros: ${frames.get()}", frames.get() >= 100)
        assertTrue("chaves: ${keys.get()}", keys.get() >= 3)
        val probe = ProcessBuilder("ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
            "-show_entries", "stream=width,height,nb_read_frames", "-of", "csv=p=0", annexB.absolutePath)
            .redirectErrorStream(true).start()
        val res = probe.inputStream.bufferedReader().readText().trim()
        assertEquals("$w,$h,100", res.lines().last())
    }
}
