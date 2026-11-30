package com.merrimentlabs.bookmend.usb

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import com.merrimentlabs.bookmend.data.ImageHost
import com.merrimentlabs.bookmend.data.OffHostRedirectException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The download dropped and couldn't be picked up again. */
class DownloadLostException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The download was stopped from another thread (Stop and erase); not a network failure. */
class DownloadStoppedException(cause: Throwable? = null) : IOException("stopped", cause)

/** The first request didn't succeed; [code] is the HTTP status. */
class HttpStatusException(val code: Int) : IOException("HTTP $code")

/**
 * A download that survives dropped connections. When a read fails, or the
 * body ends early, it waits a moment and asks the server for the rest with
 * `Range: bytes=<position>-`, guarded by `If-Range` with the first response's
 * ETag (or Last-Modified) so a file that changed in between is refused
 * rather than spliced in. Readers above it (the unzip, the checksum) see one
 * unbroken stream.
 *
 * Consecutive failures are capped; any successful read resets the count, so
 * a long download on flaky Wi-Fi can recover many times.
 *
 * [interrupt] may be called from another thread to stop: it ends a wait between
 * reconnects and a read blocked on the network at once (by disconnecting, never by
 * closing the body from that thread), and every read after it throws
 * [DownloadStoppedException]. [close] belongs to the reading thread, after its last read.
 *
 * Every request goes through [ImageHost.connect], so it is held to the host
 * rule, redirects included.
 *
 * @param open Makes one unfollowed request; tests pass a local or fake server.
 * @param allowed The host rule; tests that use a local server widen it.
 * @param sleep Waits between reconnects; tests pass their own. By default the
 *   wait ends early when the stream is closed.
 */
class ResumableHttpStream(
    private val url: String,
    private val open: (url: String) -> HttpURLConnection = ImageHost::openUnfollowed,
    private val allowed: (url: String) -> Boolean = ImageHost::isAllowed,
    private val maxRetries: Int = 6,
    private val backoffMs: (attempt: Int) -> Long = { attempt -> minOf(30_000L, 1_000L shl (attempt - 1)) },
    private val sleep: ((Long) -> Unit)? = null,
    private val onReconnecting: (attempt: Int) -> Unit = {},
    private val onResumed: () -> Unit = {},
) : InputStream(), Interruptible {

    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var body: InputStream? = null
    @Volatile private var closed = false
    private val closing = CountDownLatch(1)
    private var position = 0L
    private var validator: String? = null
    private var failures = 0

    /** The full length from the first response, or -1 when the server didn't say. */
    var contentLength = -1L
        private set

    /** Makes the first request. Throws [HttpStatusException] unless the server answers 200. */
    fun open(): ResumableHttpStream {
        val c = try {
            connect(emptyMap())
        } catch (e: IOException) {
            if (closed) throw DownloadStoppedException(e)
            throw e
        }
        val code = c.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            c.disconnect()
            throw HttpStatusException(code)
        }
        contentLength = c.contentLengthLong
        validator = c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified")
        connection = c
        body = c.inputStream
        return this
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            if (closed) throw DownloadStoppedException()
            val stream = body ?: throw IOException("not opened")
            val n = try {
                stream.read(b, off, len)
            } catch (e: IOException) {
                if (closed) throw DownloadStoppedException(e)
                resume(e)
                continue
            } catch (e: RuntimeException) {
                // A connection cut by a stop may fail its read in its own way; after a stop that is
                // the stop. Before one, it isn't ours to hide.
                if (closed) throw DownloadStoppedException(e)
                throw e
            }
            if (n == -1) {
                if (contentLength >= 0 && position < contentLength) {
                    resume(IOException("ended at $position of $contentLength bytes"))
                    continue
                }
                return -1
            }
            position += n
            if (failures > 0) {
                failures = 0
                onResumed()
            }
            return n
        }
    }

    private fun resume(cause: IOException) {
        disconnect()
        while (true) {
            failures++
            if (failures > maxRetries) throw DownloadLostException("gave up at byte $position", cause)
            if (validator == null) throw DownloadLostException("the server can't resume this download", cause)
            onReconnecting(failures)
            pause(backoffMs(failures))
            if (closed) throw DownloadStoppedException(cause)
            val c = try {
                connect(mapOf("Range" to "bytes=$position-", "If-Range" to validator!!))
            } catch (e: OffHostRedirectException) {
                throw e
            } catch (e: IOException) {
                if (closed) throw DownloadStoppedException(e)
                continue
            }
            val code = c.responseCode
            val range = c.getHeaderField("Content-Range")
            if (code == HttpURLConnection.HTTP_PARTIAL && range != null && range.startsWith("bytes $position-")) {
                connection = c
                body = c.inputStream
                return
            }
            c.disconnect()
            // 200 means the server ignored the range or the file changed: either
            // way the rest can't be joined to what was already written.
            if (code == HttpURLConnection.HTTP_OK) throw DownloadLostException("the file changed on the server", cause)
        }
    }

    /**
     * One request, held to the host rule. Each connection is kept as it is
     * made, before its answer arrives, so a stop can abort a connect that is
     * still waiting.
     */
    private fun connect(headers: Map<String, String>): HttpURLConnection {
        if (closed) throw DownloadStoppedException()
        return ImageHost.connect(url, headers, open = { u -> open(u).also { connection = it } }, allowed = allowed)
    }

    private fun pause(ms: Long) {
        val wait = sleep
        if (wait != null) wait(ms) else closing.await(ms, TimeUnit.MILLISECONDS)
    }

    private fun disconnect() {
        // The connection first: closing it shuts the socket, which ends a read
        // blocked on it. Closing the body first can itself block, draining the
        // rest of the response to reuse the connection.
        connection?.disconnect()
        try { body?.close() } catch (_: IOException) {}
        body = null
        connection = null
    }

    /**
     * Stops the download from any thread: marks it stopped, ends a wait between reconnects, and
     * disconnects, which makes a read blocked on the network fail. The body is left for the reading
     * thread to close.
     */
    override fun interrupt() {
        closed = true
        closing.countDown()
        connection?.disconnect()
    }

    /** Closes the download. Called by the thread that reads it, once it has stopped reading. */
    override fun close() {
        interrupt()
        disconnect()
    }
}
