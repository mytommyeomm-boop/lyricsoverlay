package com.lyricsoverlay.lyrics

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A minimal real HTTP server on 127.0.0.1 for testing UrlConnectionHttpClient with real sockets.
 * [respond] gets the request line and returns the raw response bytes, or null to never answer (hang).
 */
internal class TinyServer(private val respond: (String) -> ByteArray?) : AutoCloseable {
    private val server = ServerSocket(0, 20, InetAddress.getLoopbackAddress())
    private val clients = CopyOnWriteArrayList<Socket>()
    val connections = AtomicInteger()
    val headerLines = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val socket = server.accept()
                    clients.add(socket)
                    connections.incrementAndGet()
                    thread(isDaemon = true) {
                        try {
                            serve(socket)
                        } catch (e: Exception) {
                            // connection closed by the client
                        }
                    }
                }
            } catch (e: Exception) {
                // server closed
            }
        }
    }

    fun url(path: String): String = "http://127.0.0.1:${server.localPort}$path"

    private fun serve(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val requestLine = reader.readLine() ?: return
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            headerLines.add(line)
        }
        val bytes = respond(requestLine)
        if (bytes == null) {
            Thread.sleep(60_000)
            return
        }
        socket.getOutputStream().apply {
            write(bytes)
            flush()
        }
        socket.close()
    }

    override fun close() {
        clients.forEach {
            try {
                it.close()
            } catch (e: Exception) {
                // ignore
            }
        }
        server.close()
    }
}

internal fun httpReply(code: Int, reason: String, body: String, vararg extraHeaders: String): ByteArray {
    val bodyBytes = body.toByteArray(Charsets.UTF_8)
    val head = buildString {
        append("HTTP/1.1 $code $reason\r\n")
        append("Content-Length: ${bodyBytes.size}\r\n")
        append("Connection: close\r\n")
        extraHeaders.forEach { append(it).append("\r\n") }
        append("\r\n")
    }
    return head.toByteArray(Charsets.ISO_8859_1) + bodyBytes
}
