package com.tisho.ride.road

import java.io.Closeable
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Tiny web server with byte ranges. [dropEvery]: every n-th request is cut off half-way, like bad Wi-Fi. */
class TestServer(private val files: Map<String, ByteArray>, private val dropEvery: Int = 0, private val ranges: Boolean = true) : Closeable {
    private val socket = ServerSocket(0)
    private val count = AtomicInteger()
    val sent = AtomicLong()
    val url = "http://127.0.0.1:${socket.localPort}"

    init { thread(isDaemon = true) { while (!socket.isClosed) { val s = runCatching { socket.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { serve(s) }; s.close() } } } }

    private fun serve(s: Socket) {
        val lines = ArrayList<String>()
        val r = s.getInputStream().bufferedReader()
        while (true) { val l = r.readLine() ?: return; if (l.isEmpty()) break; lines += l }
        val (method, path) = lines[0].split(' ')
        val out = s.getOutputStream()
        val body = files[path] ?: return out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        val range = lines.firstOrNull { it.startsWith("Range:", true) }?.substringAfter("bytes=")?.trim()?.takeIf { ranges }
        val a = range?.substringBefore('-')?.toInt() ?: 0
        val b = (range?.substringAfter('-')?.toInt() ?: body.lastIndex).coerceAtMost(body.lastIndex)
        out.write("HTTP/1.1 ${if (range != null) "206 Partial Content" else "200 OK"}\r\nContent-Length: ${b - a + 1}\r\nConnection: close\r\n\r\n".toByteArray())
        if (method == "HEAD") return
        val n = b - a + 1
        val cut = if (dropEvery > 0 && count.incrementAndGet() % dropEvery == 0) n / 2 else n
        out.write(body, a, cut); out.flush(); sent.addAndGet(cut.toLong())
    }

    override fun close() = socket.close()
}
