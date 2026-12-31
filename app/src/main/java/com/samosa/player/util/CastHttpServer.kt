package com.samosa.player.util

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * A tiny single-item HTTP file server used to expose a local MediaStore URI to a DLNA
 * renderer on the same Wi-Fi network. Only the registered URI is ever served.
 */
@SuppressLint("StaticFieldLeak")
object CastHttpServer {

    private var server: ServerSocket? = null
    private var appContext: Context? = null
    private var contentUri: Uri? = null
    private var mimeType: String = "video/mp4"
    private var contentLength: Long = -1L
    private var port: Int = -1

    @Synchronized
    fun start(context: Context, uri: Uri, mime: String?): String? {
        stop()
        appContext = context.applicationContext
        contentUri = uri
        mimeType = mime?.takeIf { it.isNotBlank() } ?: "video/mp4"
        contentLength = querySize(context, uri)

        val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return null
        server = socket
        port = socket.localPort

        thread(isDaemon = true, name = "samosa-cast-http") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true, name = "samosa-cast-client") { handle(client) }
            }
        }

        val ip = localIp()
        if (ip == null) {
            stop()
            return null
        }
        return "http://$ip:$port/media"
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        appContext = null
        contentUri = null
        contentLength = -1L
        port = -1
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            val reader = socket.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }

            val parts = requestLine.split(" ")
            if (parts.size < 2 || parts[0] != "GET") {
                writeError(socket.getOutputStream(), "405 Method Not Allowed")
                return
            }
            if (parts[1].substringBefore('?') != "/media") {
                writeError(socket.getOutputStream(), "404 Not Found")
                return
            }

            val context = appContext ?: return
            val uri = contentUri ?: return
            val total = contentLength
            val range = parseRange(rangeHeader, total)
            val start = range?.first ?: 0L
            val end = range?.second ?: if (total > 0) total - 1 else -1L

            val headers = StringBuilder()
            if (range != null && total > 0) {
                headers.append("HTTP/1.1 206 Partial Content\r\n")
                headers.append("Content-Range: bytes $start-$end/$total\r\n")
            } else {
                headers.append("HTTP/1.1 200 OK\r\n")
            }
            headers.append("Content-Type: $mimeType\r\n")
            headers.append("Accept-Ranges: bytes\r\n")
            headers.append("Connection: close\r\n")
            if (total > 0) {
                val bodyLength = if (range != null) end - start + 1 else total
                headers.append("Content-Length: $bodyLength\r\n")
            }
            headers.append("\r\n")

            val out = socket.getOutputStream()
            out.write(headers.toString().toByteArray(Charsets.ISO_8859_1))
            out.flush()

            runCatching {
                context.contentResolver.openInputStream(uri)?.use { raw ->
                    val stream = BufferedInputStream(raw, 64 * 1024)
                    if (start > 0) skipFully(stream, start)
                    var remaining = if (total > 0) end - start + 1 else Long.MAX_VALUE
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0) {
                        val want = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = stream.read(buffer, 0, want)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        remaining -= read
                    }
                    out.flush()
                }
            }
        }
    }

    private fun writeError(out: OutputStream, status: String) {
        runCatching {
            val body = status.toByteArray(Charsets.ISO_8859_1)
            val header = "HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\n" +
                "Connection: close\r\n\r\n"
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            out.write(body)
            out.flush()
        }
    }

    private fun parseRange(header: String?, total: Long): Pair<Long, Long>? {
        if (header == null || total <= 0) return null
        val spec = header.substringAfter("bytes=", "").trim()
        if (!spec.contains("-")) return null
        val startText = spec.substringBefore("-")
        val endText = spec.substringAfter("-").substringBefore(",")
        var start = startText.toLongOrNull() ?: 0L
        var end = endText.toLongOrNull() ?: (total - 1)
        if (start < 0) start = 0
        if (end < start) end = total - 1
        if (start >= total) return null
        return start.coerceAtMost(total - 1) to end.coerceAtMost(total - 1)
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var remaining = bytes
        val buffer = ByteArray(8192)
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
                continue
            }
            val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) break
            remaining -= read
        }
    }

    private fun querySize(context: Context, uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
            } ?: -1L
    }.getOrDefault(-1L)

    private fun localIp(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()
}
