package com.openart.shell

import android.content.res.AssetManager
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-Kotlin loopback HTTP server bound strictly to `127.0.0.1:0` that streams
 * bundled creative studio assets from Android `assets/studio/` in 64 KB chunks
 * (zero large heap allocations / OOM crashes) with the exact COOP/COEP headers
 * required for offline high-performance WebAssembly + WebGPU/WebGL2.
 */
class LocalStudioServer(
    private val assets: AssetManager,
    private val assetRoot: String = "studio"
) : Closeable {

    private val running = AtomicBoolean(true)
    private val serverSocket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool()

    val port: Int get() = serverSocket.localPort
    val baseUrl: String get() = "http://127.0.0.1:$port"

    init {
        executor.execute { acceptLoop() }
    }

    private fun acceptLoop() {
        while (running.get()) {
            try {
                val client = serverSocket.accept()
                executor.execute { handleClient(client) }
            } catch (_: Throwable) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 30_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                val requestLine = reader.readLine() ?: return
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(client, 405, "Method Not Allowed", "text/plain")
                    return
                }

                val rawPath = parts[1].substringBefore("?").substringBefore("#").trimStart('/')
                val relPath = when {
                    rawPath.isEmpty() -> "index.html"
                    rawPath.contains("..") -> {
                        writeSimpleResponse(client, 403, "Forbidden", "text/plain")
                        return
                    }
                    else -> rawPath
                }

                val assetPath = resolveAssetPath(relPath)
                if (assetPath == null) {
                    writeSimpleResponse(client, 404, "Not Found", "text/plain")
                    return
                }

                val mime = mimeTypeFor(assetPath)
                val knownLength = tryAssetLength(assetPath)
                val out = BufferedOutputStream(client.getOutputStream(), STREAM_BUFFER_SIZE)

                if (method == "HEAD") {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        if (knownLength != null) {
                            append("Content-Length: $knownLength\r\n")
                        }
                        appendCommonHeaders()
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }

                if (knownLength != null) {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        append("Content-Length: $knownLength\r\n")
                        appendCommonHeaders()
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    assets.open(assetPath).use { input ->
                        val buffer = ByteArray(STREAM_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                    out.flush()
                } else {
                    // Asset is ZIP-compressed inside the APK; stream with RFC 9112 chunked encoding.
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $mime\r\n")
                        append("Transfer-Encoding: chunked\r\n")
                        appendCommonHeaders()
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.US_ASCII))
                    assets.open(assetPath).use { input ->
                        val buffer = ByteArray(STREAM_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write("${read.toString(16)}\r\n".toByteArray(Charsets.US_ASCII))
                            out.write(buffer, 0, read)
                            out.write(CRLF)
                        }
                    }
                    out.write(CHUNK_END)
                    out.flush()
                }
            } catch (_: Throwable) {
                // Client disconnected early or IO error while streaming; never crash server thread.
            }
        }
    }

    private fun StringBuilder.appendCommonHeaders() {
        append("Cross-Origin-Opener-Policy: same-origin\r\n")
        append("Cross-Origin-Embedder-Policy: require-corp\r\n")
        append("Cross-Origin-Resource-Policy: same-origin\r\n")
        append("Cache-Control: no-cache\r\n")
    }

    private fun resolveAssetPath(relPath: String): String? {
        val candidate = "$assetRoot/$relPath"
        if (assetExists(candidate)) return candidate
        if (!relPath.contains('.')) {
            val fallback = "$assetRoot/index.html"
            if (assetExists(fallback)) return fallback
        }
        return null
    }

    private fun assetExists(path: String): Boolean = try {
        assets.open(path).close()
        true
    } catch (_: Throwable) {
        false
    }

    private fun tryAssetLength(assetPath: String): Long? = try {
        assets.openFd(assetPath).use { it.length }
    } catch (_: Throwable) {
        null
    }

    private fun writeSimpleResponse(
        client: Socket,
        code: Int,
        status: String,
        mime: String
    ) {
        val out = BufferedOutputStream(client.getOutputStream())
        val headers = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: 0\r\n")
            appendCommonHeaders()
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    private fun mimeTypeFor(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".html") -> "text/html; charset=utf-8"
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript; charset=utf-8"
            lower.endsWith(".css") -> "text/css; charset=utf-8"
            lower.endsWith(".wasm") -> "application/wasm"
            lower.endsWith(".json") || lower.endsWith(".webmanifest") -> "application/json; charset=utf-8"
            lower.endsWith(".svg") -> "image/svg+xml"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".ico") -> "image/x-icon"
            lower.endsWith(".woff2") -> "font/woff2"
            lower.endsWith(".woff") -> "font/woff"
            lower.endsWith(".ttf") -> "font/ttf"
            lower.endsWith(".otf") -> "font/otf"
            else -> "application/octet-stream"
        }
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            try {
                serverSocket.close()
            } catch (_: Throwable) {
            }
            executor.shutdownNow()
        }
    }

    companion object {
        private const val STREAM_BUFFER_SIZE = 65_536
        private val CRLF = "\r\n".toByteArray(Charsets.US_ASCII)
        private val CHUNK_END = "0\r\n\r\n".toByteArray(Charsets.US_ASCII)
    }
}
