package com.tankxu.aethertv

import android.content.res.AssetManager
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * 手机遥控器的局域网服务：
 * - `GET /` 返回 assets/remote/index.html（手机浏览器打开即用，不用装 App）
 * - `GET /ws` 升级成 WebSocket，手机发按键 / 触控板 / 文字，电视推当前状态
 *
 * 只实现遥控需要的那一小部分 HTTP/WebSocket：单帧文本消息、ping、close。
 */
class RemoteServer(private val assets: AssetManager, private val listener: Listener) {

    interface Listener {
        /** 在服务线程上调用；需要碰 UI 的自己切回主线程 */
        fun onRemoteMessage(msg: JSONObject, client: Client)
        fun onClientConnected(client: Client)
    }

    companion object {
        private const val TAG = "AetherRemote"
        private val PORTS = 8686..8690
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_FRAME = 64 * 1024

        /** 电视在局域网里的 IPv4 地址（Wi-Fi 或有线） */
        fun lanAddress(): String? = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        } catch (e: Exception) {
            null
        }
    }

    inner class Client(private val socket: Socket) {
        private val out = BufferedOutputStream(socket.getOutputStream())

        fun send(text: String) = frame(0x1, text.toByteArray())

        internal fun frame(opcode: Int, data: ByteArray) = synchronized(this) {
            try {
                out.write(0x80 or opcode)
                when {
                    data.size < 126 -> out.write(data.size)
                    data.size < 65536 -> { out.write(126); out.write(data.size shr 8); out.write(data.size and 0xff) }
                    else -> { out.write(127); for (i in 7 downTo 0) out.write(((data.size.toLong() shr (8 * i)) and 0xff).toInt()) }
                }
                out.write(data)
                out.flush()
            } catch (_: IOException) {
                close()
            }
        }

        fun close() {
            clients.remove(this)
            try { socket.close() } catch (_: IOException) {}
        }
    }

    private val clients = CopyOnWriteArrayList<Client>()
    @Volatile private var server: ServerSocket? = null
    var port = 0
        private set

    val clientCount get() = clients.size
    val url get() = lanAddress()?.let { "http://$it:$port" }

    fun start() {
        if (server != null) return
        for (p in PORTS) {
            try { server = ServerSocket(p); port = p; break } catch (_: IOException) {}
        }
        val s = server ?: run { Log.w(TAG, "no free port in $PORTS"); return }
        thread(name = "remote-accept", isDaemon = true) {
            while (!s.isClosed) {
                val sock = try { s.accept() } catch (_: IOException) { break }
                thread(name = "remote-conn", isDaemon = true) { handle(sock) }
            }
        }
    }

    fun stop() {
        try { server?.close() } catch (_: IOException) {}
        server = null
        clients.forEach { it.close() }
    }

    fun broadcast(text: String) = clients.forEach { it.send(text) }

    // ------------------------------------------------------------------ HTTP

    private fun handle(sock: Socket) {
        try {
            sock.tcpNoDelay = true
            sock.soTimeout = 10_000
            val input = BufferedInputStream(sock.getInputStream())
            val head = readHead(input) ?: return sock.close()
            val lines = head.split("\r\n")
            val parts = lines[0].split(" ")
            if (parts.size < 2) return sock.close()
            val path = parts[1].substringBefore('?')
            val headers = lines.drop(1).mapNotNull { line ->
                val i = line.indexOf(':')
                if (i > 0) line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim() else null
            }.toMap()

            // 别的网页（手机上随便打开的某个网站）不能借浏览器连过来遥控电视
            val origin = headers["origin"]
            if (origin != null && origin.substringAfter("://") != headers["host"]) {
                return respond(sock, "403 Forbidden", "text/plain", "forbidden".toByteArray())
            }

            if (path == "/ws" && headers["upgrade"].equals("websocket", ignoreCase = true)) {
                websocket(sock, input, headers["sec-websocket-key"] ?: return sock.close())
            } else if (parts[0] == "GET" && (path == "/" || path == "/index.html")) {
                respond(sock, "200 OK", "text/html; charset=utf-8", assets.open("remote/index.html").use { it.readBytes() })
            } else {
                respond(sock, "404 Not Found", "text/plain", "not found".toByteArray())
            }
        } catch (_: Exception) {
            try { sock.close() } catch (_: IOException) {}
        }
    }

    private fun readHead(input: InputStream): String? {
        val buf = StringBuilder()
        while (buf.length < 8192) {
            val b = input.read()
            if (b < 0) return null
            buf.append(b.toChar())
            if (buf.endsWith("\r\n\r\n")) return buf.substring(0, buf.length - 4)
        }
        return null
    }

    private fun respond(sock: Socket, status: String, type: String, body: ByteArray) {
        sock.getOutputStream().apply {
            write(("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            write(body)
            flush()
        }
        sock.close()
    }

    // ------------------------------------------------------------------ WebSocket

    private fun websocket(sock: Socket, input: InputStream, key: String) {
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()), Base64.NO_WRAP)
        sock.getOutputStream().apply {
            write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray())
            flush()
        }
        // 手机锁屏、切走时连接会悄悄断；靠电视每秒推状态时写失败来发现
        sock.soTimeout = 0
        val client = Client(sock)
        clients.add(client)
        listener.onClientConnected(client)
        val data = DataInputStream(input)
        try {
            while (true) {
                val b0 = data.read()
                if (b0 < 0) break
                val b1 = data.readUnsignedByte()
                var len = (b1 and 0x7f).toLong()
                if (len == 126L) len = data.readUnsignedShort().toLong()
                else if (len == 127L) len = data.readLong()
                if (len < 0 || len > MAX_FRAME) break
                val mask = if (b1 and 0x80 != 0) ByteArray(4).also { data.readFully(it) } else null
                val payload = ByteArray(len.toInt()).also { data.readFully(it) }
                if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                when (b0 and 0x0f) {
                    0x1 -> try {
                        listener.onRemoteMessage(JSONObject(String(payload)), client)
                    } catch (e: Exception) {
                        Log.w(TAG, "bad message", e)
                    }
                    0x8 -> break
                    0x9 -> client.frame(0xA, payload)
                }
            }
        } catch (_: IOException) {
        } finally {
            client.close()
        }
    }
}
