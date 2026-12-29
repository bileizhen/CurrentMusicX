package io.github.currencortex.music.testutil

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

internal data class LocalHttpRequest(
    val method: String,
    val path: String,
    val rawQuery: String?,
    val headers: Map<String, String>,
    val body: String,
) {
    val queryParams: Map<String, List<String>> by lazy {
        if (rawQuery.isNullOrBlank()) return@lazy emptyMap()
        val result = linkedMapOf<String, MutableList<String>>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val idx = pair.indexOf('=')
            val key = URLDecoder.decode(if (idx >= 0) pair.substring(0, idx) else pair, StandardCharsets.UTF_8.name())
            val value = URLDecoder.decode(if (idx >= 0) pair.substring(idx + 1) else "", StandardCharsets.UTF_8.name())
            result.getOrPut(key) { mutableListOf() }.add(value)
        }
        result
    }
}

internal data class LocalHttpResponse(
    val code: Int = 200,
    val body: String = "{}",
    val contentType: String = "application/json; charset=utf-8",
    val headers: List<Pair<String, String>> = emptyList(),
)

/**
 * Minimal loopback HTTP/1.1 test server built solely on [ServerSocket], avoiding
 * OkHttp 5 vs MockWebServer 4 classpath mismatches and JDK internal APIs.
 */
internal class LocalHttpTestServer(
    private val concurrent: Boolean = false,
    private val handler: (LocalHttpRequest) -> LocalHttpResponse,
) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    private val worker = Thread(::acceptLoop, "local-http-test-server").apply {
        isDaemon = true
        start()
    }

    val port: Int get() = server.localPort
    fun url(path: String = "/"): String = "http://127.0.0.1:$port${if (path.startsWith("/")) path else "/$path"}"

    private fun acceptLoop() {
        while (running.get()) {
            val socket = try {
                server.accept()
            } catch (_: SocketException) {
                break
            } catch (_: Throwable) {
                if (!running.get()) break
                continue
            }
            if (concurrent) {
                Thread({ handleSocket(socket) }, "local-http-test-conn").apply {
                    isDaemon = true
                    start()
                }
            } else {
                handleSocket(socket)
            }
        }
    }

    private fun handleSocket(socket: java.net.Socket) {
        socket.use { conn ->
            conn.soTimeout = 5_000
            try {
                val input = conn.getInputStream()
                val request = readRequest(input) ?: return
                val response = handler(request)
                val bodyBytes = response.body.toByteArray(StandardCharsets.UTF_8)
                val statusText = if (response.code == 200) "OK" else "ERR"
                val headerText = buildString {
                    append("HTTP/1.1 ").append(response.code).append(' ').append(statusText).append("\r\n")
                    append("Content-Type: ").append(response.contentType).append("\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    response.headers.forEach { (name, value) ->
                        append(name).append(": ").append(value).append("\r\n")
                    }
                    append("Connection: close\r\n\r\n")
                }
                val out = conn.getOutputStream()
                out.write(headerText.toByteArray(StandardCharsets.US_ASCII))
                out.write(bodyBytes)
                out.flush()
            } catch (_: Throwable) {
                // Best-effort test server; client observes failure if response wasn't written.
            }
        }
    }

    private fun readRequest(input: InputStream): LocalHttpRequest? {
        val requestLine = readLine(input) ?: return null
        if (requestLine.isEmpty()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val target = parts[1]
        val qIdx = target.indexOf('?')
        val path = if (qIdx >= 0) target.substring(0, qIdx) else target
        val rawQuery = if (qIdx >= 0) target.substring(qIdx + 1) else null

        val headers = linkedMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val bodyBytes = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val n = input.read(buf, offset, contentLength - offset)
                if (n <= 0) break
                offset += n
            }
            buf.copyOf(offset)
        } else if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            readChunkedBody(input)
        } else {
            ByteArray(0)
        }

        return LocalHttpRequest(
            method = method,
            path = path,
            rawQuery = rawQuery,
            headers = headers,
            body = String(bodyBytes, StandardCharsets.UTF_8),
        )
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(input)?.substringBefore(';')?.trim() ?: break
            val size = sizeLine.toIntOrNull(16) ?: break
            if (size <= 0) {
                readLine(input)
                break
            }
            val chunk = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val n = input.read(chunk, offset, size - offset)
                if (n <= 0) break
                offset += n
            }
            out.write(chunk, 0, offset)
            readLine(input)
        }
        return out.toByteArray()
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.US_ASCII)
            }
            if (b == '\n'.code) {
                val raw = out.toByteArray()
                val end = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
                return String(raw, 0, end, StandardCharsets.US_ASCII)
            }
            out.write(b)
            prev = b
        }
    }

    override fun close() {
        running.set(false)
        runCatching { server.close() }
        runCatching { worker.join(1_000) }
    }
}
