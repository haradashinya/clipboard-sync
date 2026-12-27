package com.haradashinya.clipboardsync

import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors

const val TAG = "ClipboardSync"
const val PC_PORT = 8765
const val LISTEN_PORT = 8767

fun postClip(host: String, clip: Clip) {
    val authority = if (':' in host) host else "$host:$PC_PORT"
    val conn = URL("http://$authority/clipboard").openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.connectTimeout = 5_000
        conn.readTimeout = 20_000
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(clip.data.size)
        conn.setRequestProperty("Content-Type", clip.type)
        conn.setRequestProperty("X-Clipboard-Origin", "android")
        conn.outputStream.use { it.write(clip.data) }
        if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
    } finally {
        conn.disconnect()
    }
}

/** PC からの POST /clipboard だけを受ける小さな HTTP サーバー。 */
class Receiver(private val allowedHost: () -> String, private val onClip: (Clip) -> Unit) {
    private val workers = Executors.newFixedThreadPool(2)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var closed = false

    fun start() = Thread {
        while (!closed) {
            try {
                ServerSocket(LISTEN_PORT).use { s ->
                    server = s
                    while (!closed) {
                        val socket = s.accept()
                        workers.execute { socket.use(::handle) }
                    }
                }
            } catch (e: Exception) {
                if (closed) return@Thread
                Log.w(TAG, "receiver restarting", e)
                Thread.sleep(3_000)
            }
        }
    }.start()

    fun stop() {
        closed = true
        server?.close()
        workers.shutdown()
    }

    private fun isAllowed(address: InetAddress): Boolean {
        if (BuildConfig.DEBUG && address.isLoopbackAddress) return true // adb forward でのテスト用
        val host = allowedHost().substringBefore(':')
        return host.isNotEmpty() && InetAddress.getAllByName(host).any { it == address }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 20_000
            if (!isAllowed(socket.inetAddress)) return respond(socket, "403 Forbidden")
            val input = BufferedInputStream(socket.getInputStream())
            val request = readLine(input)
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
                if (headers.size > 100) return respond(socket, "400 Bad Request")
            }
            if (!request.startsWith("POST /clipboard ")) return respond(socket, "404 Not Found")
            val length = headers["content-length"]?.toIntOrNull() ?: -1
            if (length !in 1..MAX_BYTES) return respond(socket, "400 Bad Request")
            val body = input.readNBytes(length)
            if (body.size != length) return
            val image = headers["content-type"].orEmpty().startsWith("image/png")
            onClip(Clip(if (image) TYPE_PNG else TYPE_TEXT, body))
            respond(socket, "200 OK")
        } catch (e: Exception) {
            Log.w(TAG, "receive failed", e)
            runCatching { respond(socket, "500 Internal Server Error") }
        }
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) throw IOException("connection closed")
            if (c == '\n'.code) return line.toString().trimEnd('\r')
            if (line.length >= 8192) throw IOException("header too long")
            line.append(c.toChar())
        }
    }

    private fun respond(socket: Socket, status: String) {
        socket.getOutputStream().write(
            "HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
        )
    }
}
