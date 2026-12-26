package com.example.hoverlet.ai.oauth

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Minimal local-only loopback callback listener for the OSS token-sharing flow.
 *
 * The official flow requires a 127.0.0.1 HTTP callback (never localhost) whose scheme, host,
 * and path stay stable while the port may change per authorization attempt. This listener binds
 * to 127.0.0.1 only, serves exactly one /auth/callback, validates state, and waits for the
 * caller's handler (token exchange, security validation, and secure storage) before writing the
 * HTML response, so the browser never shows success for a callback alone.
 *
 * A duplicate callback arriving while the first callback is still being processed receives a
 * clear failure page and never triggers a second code exchange. The listener is always closed
 * when the attempt finishes, fails, times out, or is cancelled.
 */
class LoopbackCallbackServer(
    preferredPort: Int = OpenAiOssOAuth.DEFAULT_LOOPBACK_PORT,
) : Closeable {
    class StateMismatchException(message: String) : IllegalStateException(message)
    class CallbackTimeoutException(message: String) : IOException(message)
    class ListenerClosedException(message: String) : IOException(message)

    private val server: ServerSocket = bind(preferredPort) ?: bind(0)
        ?: throw IOException("Unable to bind 127.0.0.1 callback listener")
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "hoverlet-oauth-callback").apply { isDaemon = true }
    }
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val claimed = AtomicBoolean(false)
    private val outcome = AtomicReference<CallbackPageOutcome?>()
    private val failure = AtomicReference<Throwable?>()
    private val latch = CountDownLatch(1)
    @Volatile private var acceptThread: Thread? = null

    val port: Int get() = server.localPort
    val redirectUri: String get() = "http://${OpenAiOssOAuth.LOOPBACK_HOST}:$port${OpenAiOssOAuth.LOOPBACK_PATH}"
    val isClosed: Boolean get() = closed.get()

    private fun bind(port: Int): ServerSocket? = try {
        ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(OpenAiOssOAuth.LOOPBACK_HOST), port))
        }
    } catch (_: IOException) {
        null
    }

    /**
     * Blocks until the browser hits /auth/callback with a matching state, runs [handler], and
     * writes the resulting page to the browser. Non-callback paths receive 404 and are ignored.
     */
    fun awaitCallbackPage(
        expectedState: String,
        languageTag: String? = null,
        timeoutMillis: Long = TimeUnit.MINUTES.toMillis(5),
        handler: (OpenAiOssOAuth.CallbackResult) -> OpenAiOssPageResult,
    ): CallbackPageOutcome {
        check(started.compareAndSet(false, true)) { "Callback listener was already started" }
        val deadline = System.currentTimeMillis() + timeoutMillis
        val thread = Thread({
            acceptLoop(deadline, expectedState, languageTag, handler)
        }, "hoverlet-oauth-accept").apply {
            isDaemon = true
            start()
        }
        acceptThread = thread
        try {
            if (!latch.await(timeoutMillis.coerceAtLeast(1L), TimeUnit.MILLISECONDS)) {
                throw CallbackTimeoutException("Timed out waiting for OAuth loopback callback")
            }
            failure.get()?.let { throw it }
            return outcome.get() ?: throw ListenerClosedException("OAuth callback listener closed")
        } finally {
            close()
            thread.interrupt()
        }
    }

    /** Simple compatibility entry point used by local loopback tests. */
    fun awaitCallback(
        expectedState: String,
        timeoutMillis: Long = TimeUnit.MINUTES.toMillis(5),
    ): OpenAiOssOAuth.CallbackResult = awaitCallbackPage(expectedState, null, timeoutMillis) { callback ->
        if (callback.isError) {
            failureResult(OpenAiOssCallbackPages.failure(null, OpenAiOssPageFailure.USER_DENIED), OpenAiOssPageFailure.USER_DENIED)
        } else {
            OpenAiOssPageResult(OpenAiOssCallbackPages.success(null), null)
        }
    }.callback

    private fun acceptLoop(
        deadline: Long,
        expectedState: String,
        languageTag: String?,
        handler: (OpenAiOssOAuth.CallbackResult) -> OpenAiOssPageResult,
    ) {
        while (!closed.get() && latch.count > 0) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) break
            server.soTimeout = remaining.coerceAtMost(200L).coerceAtLeast(1L).toInt()
            val client = try {
                server.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: IOException) {
                break
            }
            try {
                executor.execute { handleConnection(client, expectedState, languageTag, handler) }
            } catch (_: RuntimeException) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleConnection(
        client: Socket,
        expectedState: String,
        languageTag: String?,
        handler: (OpenAiOssOAuth.CallbackResult) -> OpenAiOssPageResult,
    ) {
        var terminalOutcome: CallbackPageOutcome? = null
        var terminalFailure: Throwable? = null
        try {
            client.use { socket ->
                socket.soTimeout = 10_000
                val requestLine = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8).readLine().orEmpty()
                val target = requestLine.split(' ').getOrNull(1).orEmpty()
                val path = target.substringBefore('?')
                val query = target.substringAfter('?', missingDelimiterValue = "")
                if (path != OpenAiOssOAuth.LOOPBACK_PATH) {
                    runCatching { writePage(socket, 404, simpleNotFoundPage(languageTag).page.html) }
                    return
                }
                // A duplicate callback arriving after the first one has been claimed must never
                // interrupt the in-flight exchange or trigger a second code exchange.
                if (claimed.get()) {
                    runCatching {
                        val duplicate = OpenAiOssCallbackPages.failure(languageTag, OpenAiOssPageFailure.DUPLICATE_CALLBACK)
                        writePage(socket, duplicate.status, duplicate.html)
                    }
                    return
                }
                val callback = try {
                    OpenAiOssOAuth.parseCallback(query, expectedState)
                } catch (mismatch: IllegalArgumentException) {
                    runCatching {
                        val page = OpenAiOssCallbackPages.failure(languageTag, OpenAiOssPageFailure.STATE_MISMATCH)
                        writePage(socket, page.status, page.html)
                    }
                    terminalFailure = StateMismatchException(mismatch.message ?: "OAuth state mismatch")
                    return
                }
                if (!claimed.compareAndSet(false, true)) {
                    runCatching {
                        val duplicate = OpenAiOssCallbackPages.failure(languageTag, OpenAiOssPageFailure.DUPLICATE_CALLBACK)
                        writePage(socket, duplicate.status, duplicate.html)
                    }
                    return
                }
                val result = try {
                    handler(callback)
                } catch (_: Throwable) {
                    failureResult(OpenAiOssCallbackPages.failure(languageTag, OpenAiOssPageFailure.UNKNOWN), OpenAiOssPageFailure.UNKNOWN)
                }
                runCatching { writePage(socket, result.page.status, result.page.html) }
                terminalOutcome = CallbackPageOutcome(callback, result)
            }
        } catch (connectionFailure: Throwable) {
            terminalFailure = connectionFailure
        } finally {
            if (terminalOutcome != null) {
                outcome.compareAndSet(null, terminalOutcome)
            } else if (terminalFailure != null) {
                failure.compareAndSet(null, terminalFailure)
            }
            // Only count down when this connection produced a terminal result (not for 404s or
            // duplicate callbacks while the original callback is still being processed).
            if (terminalOutcome != null || terminalFailure != null) {
                latch.countDown()
            }
        }
    }

    private fun simpleNotFoundPage(languageTag: String?): OpenAiOssPageResult =
        failureResult(OpenAiOssCallbackPages.failure(languageTag, OpenAiOssPageFailure.UNKNOWN), OpenAiOssPageFailure.UNKNOWN)

    private fun failureResult(page: OpenAiOssCallbackPage, reason: OpenAiOssPageFailure): OpenAiOssPageResult =
        OpenAiOssPageResult(page, reason)

    private fun writePage(client: Socket, status: Int, html: String) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Pragma: no-cache\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: ${OpenAiOssCallbackPages.CONTENT_SECURITY_POLICY}\r\n" +
            "Connection: close\r\n\r\n"
        client.getOutputStream().apply {
            write(headers.toByteArray(StandardCharsets.US_ASCII))
            write(bytes)
            flush()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server.close() }
        runCatching { acceptThread?.interrupt() }
        runCatching { executor.shutdownNow() }
        latch.countDown()
    }
}

data class CallbackPageOutcome(
    val callback: OpenAiOssOAuth.CallbackResult,
    val pageResult: OpenAiOssPageResult,
)
