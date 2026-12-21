package ai.antigem.data.remote.tailscale

import ai.antigem.data.service.AntiGemService
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

/**
 * Automatic loopback OAuth receiver for remote servers (Antigravity Google OAuth, OpenCode OAuth).
 *
 * When the browser finishes OAuth on the phone, it redirects to `http://localhost:<port>/...` or
 * `http://127.0.0.1:<port>/...`, which normally shows `ERR_CONNECTION_REFUSED` because the agent
 * lives on the server. Binding that local port briefly inside AntiGem catches the full redirect URL
 * automatically and hands it back to the caller to forward to the server.
 */
object RemoteOAuthLoopback {
    private const val ACCEPT_POLL_MS = 1_500
    private const val DEFAULT_TIMEOUT_MS = 5 * 60_000L

    private const val DONE_PAGE =
        "<!doctype html><html><head><meta charset='utf-8'>" +
            "<meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
            "<body style='font-family:sans-serif;text-align:center;padding:48px 16px'>" +
            "<h2>&#10003; Signed in</h2><p>Returning to AntiGem…</p>" +
            "<p dir='rtl'>ورود انجام شد. در حال بازگشت به AntiGem…</p></body></html>"

    /** Extracts `(host, port)` from an OAuth URL's `redirect_uri` query param when it targets loopback. */
    fun extractLoopbackRedirect(authorizeUrl: String): Pair<String, Int>? = runCatching {
        val redirect = Uri.parse(authorizeUrl).getQueryParameter("redirect_uri") ?: return null
        val uri = Uri.parse(redirect)
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "localhost" && host != "127.0.0.1") return null
        val port = uri.port
        if (port !in 1024..65535) return null
        host to port
    }.getOrNull()

    /**
     * Tries to bind the loopback redirect port from [authorizeUrl]. Returns null when the URL does
     * not redirect to a loopback port or when that port is already in use on this phone (manual
     * paste fallback remains available).
     */
    fun tryBind(context: Context, authorizeUrl: String): LoopbackSession? {
        val (host, port) = extractLoopbackRedirect(authorizeUrl) ?: return null
        runCatching { AntiGemService.start(context.applicationContext, fromForeground = true) }
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8)
            }
        }.getOrNull() ?: return null
        return LoopbackSession(host, port, socket)
    }

    class LoopbackSession(
        val host: String,
        val port: Int,
        private val serverSocket: ServerSocket,
    ) : Closeable {

        suspend fun awaitCallbackUrl(timeoutMs: Long = DEFAULT_TIMEOUT_MS): String = withContext(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + timeoutMs
            serverSocket.soTimeout = ACCEPT_POLL_MS
            while (true) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() > deadline) {
                    throw IOException("OAuth redirect timed out.")
                }
                val client = try {
                    serverSocket.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                client.use { socket ->
                    socket.soTimeout = 5_000
                    val requestLine = runCatching {
                        socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine().orEmpty()
                    }.getOrDefault("")
                    val parts = requestLine.split(' ')
                    val method = parts.getOrNull(0).orEmpty()
                    val target = parts.getOrNull(1).orEmpty()
                    val path = target.substringBefore('?')
                    val isValid = method == "GET" && target.startsWith("/") && path != "/favicon.ico"
                    val body = (if (isValid) DONE_PAGE else "Not found").toByteArray(Charsets.UTF_8)
                    val status = if (isValid) "200 OK" else "404 Not Found"
                    val response =
                        "HTTP/1.1 $status\r\n" +
                            "Content-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${body.size}\r\n" +
                            "Cache-Control: no-store\r\n" +
                            "Connection: close\r\n\r\n"
                    runCatching {
                        socket.getOutputStream().apply {
                            write(response.toByteArray(Charsets.US_ASCII))
                            write(body)
                            flush()
                        }
                    }
                    if (isValid) {
                        return@withContext "http://$host:$port$target"
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

        override fun close() {
            runCatching { serverSocket.close() }
        }
    }
}
