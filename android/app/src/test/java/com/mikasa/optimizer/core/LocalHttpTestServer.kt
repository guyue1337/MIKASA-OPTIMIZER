package com.mikasa.optimizer.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

internal class LocalHttpTestServer(
    private val responseProvider: (Request) -> Response,
) : Closeable {
    data class Request(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    )

    data class Response(
        val status: Int,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newCachedThreadPool()
    private val requests = CopyOnWriteArrayList<Request>()

    @Volatile
    private var running = true

    val port: Int
        get() = serverSocket.localPort

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    val recordedRequests: List<Request>
        get() = requests.toList()

    init {
        workers.execute {
            while (running) {
                val client = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                workers.execute {
                    client.use { handle(it) }
                }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) return
        val headers = linkedMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) {
                headers[line.substring(0, separator).trim().lowercase(Locale.ROOT)] =
                    line.substring(separator + 1).trim()
            }
        }
        val request = Request(parts[0], parts[1], headers)
        requests += request
        val response = try {
            responseProvider(request)
        } catch (error: Throwable) {
            Response(500, body = (error.message ?: "server error").toByteArray())
        }
        val output = client.getOutputStream()
        val builder = StringBuilder()
        builder.append("HTTP/1.1 ${response.status} ${reasonPhrase(response.status)}\r\n")
        builder.append("Connection: close\r\n")
        var hasContentLength = false
        for ((name, value) in response.headers) {
            if (name.equals("Content-Length", ignoreCase = true)) hasContentLength = true
            builder.append("$name: $value\r\n")
        }
        if (!hasContentLength) {
            builder.append("Content-Length: ${response.body.size}\r\n")
        }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.ISO_8859_1))
        if (response.body.isNotEmpty()) output.write(response.body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) {
                return if (buffer.size() == 0) null else buffer.toString(Charsets.ISO_8859_1.name())
            }
            if (value == '\n'.code) return buffer.toString(Charsets.ISO_8859_1.name())
            if (value != '\r'.code) buffer.write(value)
        }
    }

    private fun reasonPhrase(status: Int): String = when (status) {
        200 -> "OK"
        301 -> "Moved Permanently"
        302 -> "Found"
        303 -> "See Other"
        307 -> "Temporary Redirect"
        308 -> "Permanent Redirect"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        else -> "Response"
    }

    override fun close() {
        running = false
        runCatching { serverSocket.close() }
        workers.shutdownNow()
    }
}

internal inline fun <reified T : Throwable> expectThrows(block: () -> Unit): T {
    try {
        block()
    } catch (error: Throwable) {
        if (error is T) return error
        throw AssertionError(
            "Expected ${T::class.java.name} but got ${error::class.java.name}: ${error.message}",
            error,
        )
    }
    throw AssertionError("Expected ${T::class.java.name} but nothing was thrown")
}
