package mx.inea.teslacontrol

import android.util.Base64
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Servidor HTTP+WebSocket mínimo, cero dependencias, en el propio teléfono.
 * GET / sirve el cliente canvas; GET /ws?t=TOKEN sube a WebSocket.
 * Token obligatorio en ambos. Un solo origen: hotspot local -> Tesla.
 */
class WsServer(
    private val port: Int,
    private val token: String,
    private val onText: (String) -> Unit,
) {
    @Volatile private var running = false
    private var server: ServerSocket? = null
    private val clients = CopyOnWriteArrayList<Socket>()
    private val locks = HashMap<Socket, Any>()

    fun start() {
        if (running) return
        running = true
        thread(name = "ws-accept", isDaemon = true) {
            try {
                val ss = ServerSocket(port); server = ss
                while (running) {
                    val s = ss.accept()
                    thread(name = "ws-client", isDaemon = true) { handle(s) }
                }
            } catch (_: Exception) { }
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        clients.forEach { try { it.close() } catch (_: Exception) {} }
        clients.clear()
    }

    fun clientCount() = clients.size

    private fun handle(s: Socket) {
        try {
            s.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), "ISO-8859-1"))
            val requestLine = reader.readLine() ?: run { s.close(); return }
            val headers = HashMap<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            val path = requestLine.split(" ").getOrElse(1) { "/" }
            val given = path.substringAfter("t=", "").substringBefore("&")
            val out = s.getOutputStream()
            if (given != token) {
                out.write("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush(); s.close(); return
            }
            if (path.startsWith("/ws")) {
                val key = headers["sec-websocket-key"] ?: run { s.close(); return }
                val accept = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    Base64.NO_WRAP)
                out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n" +
                    "Connection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray())
                out.flush()
                clients.add(s); synchronized(locks) { locks[s] = Any() }
                sendText(s, """{"type":"welcome","codec":"jpeg","device":"vivo","stream":{"w":540,"h":1200},"phone":{"w":1080,"h":2400},"devices":{"vivo":{"app":"Rappi"}}}""")
                readFrames(s)
                clients.remove(s); synchronized(locks) { locks.remove(s) }
                try { s.close() } catch (_: Exception) {}
            } else {
                val body = ClientHtml.HTML.toByteArray(Charsets.UTF_8)
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(body); out.flush(); s.close()
            }
        } catch (_: Exception) {
            try { s.close() } catch (_: Exception) {}
        }
    }

    private fun readFrames(s: Socket) {
        val input = s.getInputStream()
        while (running && !s.isClosed) {
            val b0 = input.read(); if (b0 < 0) return
            val b1 = input.read(); if (b1 < 0) return
            val opcode = b0 and 0x0f
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7f).toLong()
            if (len == 126L) len = ((input.read() shl 8) or input.read()).toLong()
            else if (len == 127L) { len = 0; repeat(8) { len = (len shl 8) or input.read().toLong() } }
            val mask = ByteArray(4)
            if (masked) { var r = 0; while (r < 4) { val n = input.read(mask, r, 4 - r); if (n < 0) return; r += n } }
            val payload = ByteArray(len.toInt())
            var read = 0
            while (read < payload.size) {
                val n = input.read(payload, read, payload.size - read)
                if (n < 0) return
                read += n
            }
            if (masked) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (opcode) {
                0x1 -> onText(String(payload, Charsets.UTF_8))
                0x8 -> return
                0x9 -> sendFrame(s, 0xA, payload)
            }
        }
    }

    private fun sendFrame(s: Socket, opcode: Int, payload: ByteArray) {
        val lock = synchronized(locks) { locks[s] } ?: return
        synchronized(lock) {
            try {
                val out: OutputStream = s.getOutputStream()
                val head = when {
                    payload.size < 126 -> byteArrayOf((0x80 or opcode).toByte(), payload.size.toByte())
                    payload.size < 65536 -> byteArrayOf((0x80 or opcode).toByte(), 126,
                        (payload.size shr 8).toByte(), payload.size.toByte())
                    else -> {
                        val h = ByteArray(10); h[0] = (0x80 or opcode).toByte(); h[1] = 127
                        var v = payload.size.toLong()
                        for (i in 9 downTo 2) { h[i] = (v and 0xff).toByte(); v = v shr 8 }
                        h
                    }
                }
                out.write(head); out.write(payload); out.flush()
            } catch (_: Exception) {
                clients.remove(s); try { s.close() } catch (_: Exception) {}
            }
        }
    }

    fun sendText(s: Socket, text: String) = sendFrame(s, 0x1, text.toByteArray(Charsets.UTF_8))
    fun broadcastText(text: String) = clients.forEach { sendText(it, text) }

    /** Frame binario compatible prototipo C: [0]=1 jpeg [1]=key [2..5]=seq [6..13]=ts double BE */
    fun broadcastJpeg(jpeg: ByteArray, seq: Int) {
        val msg = ByteArray(16 + jpeg.size)
        msg[0] = 1; msg[1] = 1
        msg[2] = (seq shr 24).toByte(); msg[3] = (seq shr 16).toByte()
        msg[4] = (seq shr 8).toByte(); msg[5] = seq.toByte()
        val bits = java.lang.Double.doubleToRawLongBits(System.currentTimeMillis().toDouble())
        for (i in 0..7) msg[6 + i] = (bits shr (56 - 8 * i)).toByte()
        System.arraycopy(jpeg, 0, msg, 16, jpeg.size)
        clients.forEach { sendFrame(it, 0x2, msg) }
    }
}
