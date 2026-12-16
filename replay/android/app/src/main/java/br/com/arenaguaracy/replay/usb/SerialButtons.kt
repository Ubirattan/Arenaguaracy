package br.com.arenaguaracy.replay.usb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.os.Build

/**
 * Lê a placa dos botões pela USB (Arduino Nano com CH340, FTDI ou CDC).
 * Entrega cada linha recebida. Se a placa enviar dados sem quebra de linha
 * (firmware desconhecido), entrega o trecho em hexadecimal — usado no
 * "modo aprender".
 */
class SerialButtons(
    private val context: Context,
    private val baud: () -> Int,
    private val onLine: (String) -> Unit,
    private val log: (String) -> Unit,
) {
    @Volatile private var running = true
    @Volatile var connected = ""; private set

    fun stop() { running = false }

    fun loop() {
        val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
        while (running) {
            val dev = usb.deviceList.values.firstOrNull { isSerial(it) }
            if (dev == null) { connected = ""; Thread.sleep(3000); continue }
            if (!usb.hasPermission(dev)) {
                val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                usb.requestPermission(dev, PendingIntent.getBroadcast(context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags))
                connected = ""; Thread.sleep(5000); continue
            }
            try { session(usb, dev) } catch (e: Exception) { log("Placa dos botões: ${e.message}") }
            connected = ""
            Thread.sleep(2000)
        }
    }

    private fun isSerial(d: UsbDevice) = d.vendorId in setOf(VID_CH340, VID_FTDI, 0x2341, 0x2A03, 0x1B4F, 0x10C4) ||
        (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }

    private fun session(usb: UsbManager, dev: UsbDevice) {
        val conn = usb.openDevice(dev) ?: throw IllegalStateException("sem acesso à USB")
        try {
            val (inEp, kind) = configure(conn, dev)
            connected = "$kind ${baud()}"
            log("Placa dos botões conectada ($kind)")
            val buf = ByteArray(256)
            val line = StringBuilder()
            val raw = java.io.ByteArrayOutputStream()
            var lastData = 0L
            while (running) {
                val n = conn.bulkTransfer(inEp, buf, buf.size, 300)
                if (n < 0) { if (usb.deviceList.values.none { it.deviceId == dev.deviceId }) return; continue }
                val start = if (kind == "FTDI") 2 else 0  // FTDI: 2 bytes de status por pacote
                if (n > start) {
                    lastData = System.currentTimeMillis()
                    for (i in start until n) {
                        val b = buf[i].toInt() and 0xFF
                        raw.write(b)
                        when (b) {
                            '\n'.code -> { if (line.isNotBlank()) onLine(line.toString().trim()); line.clear(); raw.reset() }
                            '\r'.code -> {}
                            else -> if (line.length < 200) line.append(b.toChar())
                        }
                    }
                } else if (raw.size() > 0 && System.currentTimeMillis() - lastData > 400) {
                    // sem quebra de linha: entrega em hexadecimal
                    onLine("HEX " + raw.toByteArray().joinToString("") { "%02X".format(it) })
                    raw.reset(); line.clear()
                }
            }
        } finally { conn.close() }
    }

    private fun configure(c: UsbDeviceConnection, d: UsbDevice): Pair<UsbEndpoint, String> {
        var inEp: UsbEndpoint? = null
        for (i in 0 until d.interfaceCount) {
            val intf = d.getInterface(i)
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_IN) {
                    c.claimInterface(intf, true); inEp = ep
                }
            }
            if (inEp != null) break
        }
        val ep = inEp ?: throw IllegalStateException("porta serial não encontrada")
        val rate = baud()
        when (d.vendorId) {
            VID_CH340 -> {
                ctrl(c, 0xA1, 0, 0)
                ch340Baud(c, rate)
                ctrl(c, 0x9A, 0x2518, 0x00C3)          // 8N1
                ctrl(c, 0xA4, (0x20 or 0x40).inv() and 0xFF, 0) // DTR + RTS
                return ep to "CH340"
            }
            VID_FTDI -> {
                ctrl(c, 0, 0, 0)                          // reset
                val div = 3_000_000 / rate
                c.controlTransfer(0x40, 3, div and 0xFFFF, (div shr 16) and 0xFF, null, 0, 1000)
                c.controlTransfer(0x40, 4, 0x0008, 0, null, 0, 1000) // 8N1
                c.controlTransfer(0x40, 1, 0x0303, 0, null, 0, 1000) // DTR/RTS
                return ep to "FTDI"
            }
            else -> {
                val lc = byteArrayOf((rate and 0xFF).toByte(), ((rate shr 8) and 0xFF).toByte(), ((rate shr 16) and 0xFF).toByte(), 0, 0, 0, 8)
                c.controlTransfer(0x21, 0x20, 0, 0, lc, lc.size, 1000) // SET_LINE_CODING
                c.controlTransfer(0x21, 0x22, 0x03, 0, null, 0, 1000)  // DTR/RTS
                return ep to "CDC"
            }
        }
    }

    private fun ctrl(c: UsbDeviceConnection, req: Int, value: Int, index: Int) =
        c.controlTransfer(0x40, req, value, index, null, 0, 1000)

    private fun ch340Baud(c: UsbDeviceConnection, rate: Int) {
        var factor = 1532620800L / rate
        var divisor = 3L
        while (factor > 0xFFF0 && divisor > 0) { factor = factor shr 3; divisor-- }
        factor = 0x10000 - factor
        divisor = divisor or 0x0080
        ctrl(c, 0x9A, 0x1312, ((factor and 0xFF00) or divisor).toInt())
        ctrl(c, 0x9A, 0x0F2C, (factor and 0xFF).toInt())
    }

    companion object {
        const val VID_CH340 = 0x1A86
        const val VID_FTDI = 0x0403
        const val ACTION_PERMISSION = "br.com.arenaguaracy.replay.USB_PERMISSION"
    }
}
