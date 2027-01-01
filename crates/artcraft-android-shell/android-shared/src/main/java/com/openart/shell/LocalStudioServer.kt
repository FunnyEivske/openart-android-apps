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
 * Pure-Kotlin loopback HTTP server bound strictly to `127.0.0.1:0` that serves
 * bundled creative studio assets from Android `assets/studio/` with the exact
 * COOP/COEP headers required for offline high-performance WebAssembly + WebGPU/WebGL2.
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
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                val requestLine = reader.readLine() ?: return
                // Drain remaining request headers
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(client, 405, "Method Not Allowed", "text/plain", ByteArray(0))
                    return
                }

                val rawPath = parts[1].substringBefore("?").substringBefore("#").trimStart('/')
                val relPath = when {
                    rawPath.isEmpty() -> "index.html"
                    rawPath.contains("..") -> {
                        writeSimpleResponse(client, 403, "Forbidden", "text/plain", ByteArray(0))
                        return
                    }
                    else -> rawPath
                }

                val bytes = readAssetBytes("$assetRoot/$relPath")
                    ?: if (!relPath.contains('.')) readAssetBytes("$assetRoot/index.html") else null

                if (bytes == null) {
                    writeSimpleResponse(client, 404, "Not Found", "text/plain", ByteArray(0))
                    return
                }

                val mime = mimeTypeFor(relPath)
                val body = if (method == "HEAD") ByteArray(0) else bytes
                writeResponse(client, 200, "OK", mime, bytes.size, body)
            } catch (_: Exception) {
                // Client disconnected early while loading.
            }
        }
    }

    private fun readAssetBytes(path: String): ByteArray? = try {
        assets.open(path).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    private fun writeSimpleResponse(
        client: Socket,
        code: Int,
        status: String,
        mime: String,
        body: ByteArray
    ) {
        writeResponse(client, code, status, mime, body.size, body)
    }

    private fun writeResponse(
        client: Socket,
        code: Int,
        status: String,
        mime: String,
        contentLength: Int,
        body: ByteArray
    ) {
        val out = BufferedOutputStream(client.getOutputStream())
        val headers = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Cross-Origin-Opener-Policy: same-origin\r\n")
            append("Cross-Origin-Embedder-Policy: require-corp\r\n")
            append("Cross-Origin-Resource-Policy: same-origin\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(headers.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) {
            out.write(body)
        }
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
            } catch (_: Exception) {
            }
            executor.shutdownNow()
        }
    }
}
