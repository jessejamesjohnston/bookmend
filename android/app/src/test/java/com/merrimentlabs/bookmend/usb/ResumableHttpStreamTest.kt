package com.merrimentlabs.bookmend.usb

import java.net.HttpURLConnection

import com.merrimentlabs.bookmend.usb.fake.imageBytes
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * A real HTTP server on localhost that honors Range and If-Range like a CDN,
 * and can be told to cut connections partway through a body.
 */
class ResumableHttpStreamTest {

    private val file = imageBytes(300_000, seed = 3)
    private lateinit var server: HttpServer
    private val requests = mutableListOf<Map<String, String?>>()

    /** Bytes to send before cutting each successive response; null sends it all. */
    private val cutAfter = ArrayDeque<Int?>()
    private var etag: String? = "\"v1\""
    private var rangeStatus = 206

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/image.zip", ::serve)
        server.createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun aRedirectOffTheHostOnAResumeStopsAsARedirect() {
        val contacted = mutableListOf<String>()
        val start = "https://dl.google.com/r.zip"
        var first = true
        val open: (String) -> java.net.HttpURLConnection = { u ->
            contacted += u
            val isFirst = first
            first = false
            object : java.net.HttpURLConnection(java.net.URL(u)) {
                // The first answer breaks partway; the resume is redirected to another host.
                override fun getResponseCode() = if (isFirst) 200 else 302
                override fun getHeaderField(name: String?): String? = when {
                    name == "ETag" -> "\"v1\""
                    name == "Location" && !isFirst -> "https://elsewhere.example/r.zip"
                    else -> null
                }
                override fun getContentLengthLong() = 1000L
                override fun getInputStream(): java.io.InputStream = object : java.io.InputStream() {
                    var sent = false
                    override fun read(): Int = -1
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (sent) throw java.io.IOException("connection reset")
                        sent = true
                        return 10
                    }
                }
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
            }
        }
        val stream = ResumableHttpStream(start, open = open, backoffMs = { 0 }, sleep = {}).open()
        val buffer = ByteArray(100)
        stream.read(buffer)
        try {
            stream.read(buffer)
            fail("the redirected resume should stop the download")
        } catch (e: com.merrimentlabs.bookmend.data.OffHostRedirectException) {
            // Stops at once, as an off-host redirect, not after six refused retries as a lost download.
        }
        assertEquals(listOf(start, start), contacted)
    }

    private val url get() = "http://127.0.0.1:${server.address.port}/image.zip"

    private fun serve(ex: HttpExchange) {
        val range = ex.requestHeaders.getFirst("Range")
        val ifRange = ex.requestHeaders.getFirst("If-Range")
        requests += mapOf("Range" to range, "If-Range" to ifRange)
        etag?.let { ex.responseHeaders.add("ETag", it) }
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
        val honorRange = range != null && (ifRange == null || ifRange == etag) && rangeStatus == 206
        if (range != null && rangeStatus != 206 && rangeStatus != 200) {
            ex.sendResponseHeaders(rangeStatus, -1); ex.close(); return
        }
        val from = if (honorRange) start else 0
        val body = file.copyOfRange(from, file.size)
        if (honorRange) ex.responseHeaders.add("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
        ex.sendResponseHeaders(if (honorRange) 206 else 200, body.size.toLong())
        val cut = cutAfter.removeFirstOrNull()
        ex.responseBody.use { out ->
            if (cut == null) out.write(body) else { out.write(body, 0, cut); out.flush() }
        }
        ex.close()
    }

    private fun stream(reconnects: MutableList<Int> = mutableListOf(), retries: Int = 4) =
        ResumableHttpStream(url, allowed = { true }, maxRetries = retries, backoffMs = { 0 }, sleep = {}, onReconnecting = { reconnects += it })

    @Test
    fun aStopFromAnotherThreadOnlyDisconnectsAndTheReaderClosesItsOwnBody() {
        // Android's connection: a read blocks until disconnect; a close from any thread but the
        // reader's throws IllegalStateException. The stop must only signal.
        val disconnected = java.util.concurrent.CountDownLatch(1)
        val closedBy = mutableListOf<Thread>()
        val connection = object : HttpURLConnection(java.net.URL("https://dl.google.com/r.bin")) {
            @Volatile var reader: Thread? = null
            override fun getResponseCode() = 200
            override fun getHeaderField(name: String?): String? = if (name == "ETag") "\"v1\"" else null
            override fun getContentLengthLong() = 1_000_000L
            override fun getInputStream(): java.io.InputStream = object : java.io.InputStream() {
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    reader = Thread.currentThread()
                    disconnected.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    throw java.io.IOException("socket closed")
                }
                override fun close() {
                    if (reader != null && reader != Thread.currentThread()) throw IllegalStateException("Unbalanced enter/exit")
                    synchronized(closedBy) { closedBy += Thread.currentThread() }
                }
            }
            override fun connect() = Unit
            override fun disconnect() = disconnected.countDown()
            override fun usingProxy() = false
        }
        val download = ResumableHttpStream("https://dl.google.com/r.bin", open = { connection }, allowed = { true }).open()
        val stops = StopSignal().apply { register(download) }
        var failure: Throwable? = null
        val reading = kotlin.concurrent.thread {
            failure = runCatching { download.read(ByteArray(1024), 0, 1024) }.exceptionOrNull()
            download.close()
        }
        Thread.sleep(200)
        stops.stop()
        reading.join(5_000)
        assertTrue("the read ended as a stop: $failure", failure is DownloadStoppedException)
        assertEquals("closed once, by the reader", listOf(reading), synchronized(closedBy) { closedBy.toList() })
    }

    @Test
    fun aReadThatFailsInItsOwnWayAfterAStopIsTheStopAndBeforeOneIsNotHidden() {
        // A cut connection may fail its read with a runtime exception (the platform's okhttp does).
        val disconnected = java.util.concurrent.CountDownLatch(1)
        fun connection(fail: () -> Nothing) = object : HttpURLConnection(java.net.URL("https://dl.google.com/r.bin")) {
            override fun getResponseCode() = 200
            override fun getHeaderField(name: String?): String? = null
            override fun getContentLengthLong() = 10L
            override fun getInputStream(): java.io.InputStream = object : java.io.InputStream() {
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int = fail()
            }
            override fun connect() = Unit
            override fun disconnect() = disconnected.countDown()
            override fun usingProxy() = false
        }
        // The stop lands while the read is under way, and the read then fails in its own way.
        lateinit var stopped: ResumableHttpStream
        stopped = ResumableHttpStream("https://dl.google.com/r.bin", open = { connection { stopped.interrupt(); throw IllegalStateException("closed") } }, allowed = { true }).open()
        assertTrue(runCatching { stopped.read(ByteArray(4), 0, 4) }.exceptionOrNull() is DownloadStoppedException)
        val running = ResumableHttpStream("https://dl.google.com/r.bin", open = { connection { throw IllegalStateException("a bug") } }, allowed = { true }).open()
        assertTrue("not hidden as a stop", runCatching { running.read(ByteArray(4), 0, 4) }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun anUnbrokenDownloadIsJustTheFile() {
        val s = stream().open()
        assertEquals(file.size.toLong(), s.contentLength)
        assertArrayEquals(file, s.readBytes())
        assertEquals(1, requests.size)
    }

    @Test
    fun droppedConnectionsResumeFromTheExactByte() {
        cutAfter.addAll(listOf(100_000, 50_000, null))
        val reconnects = mutableListOf<Int>()
        val bytes = stream(reconnects).open().use { it.readBytes() }

        assertArrayEquals(file, bytes)
        assertEquals(3, requests.size)
        assertTrue(requests[1]["Range"]!!.startsWith("bytes="))
        assertEquals("\"v1\"", requests[1]["If-Range"])
        // Each resume starts where the bytes actually stopped.
        val starts = requests.drop(1).map { it["Range"]!!.removePrefix("bytes=").substringBefore('-').toInt() }
        assertTrue(starts[0] in 1..100_000 && starts[1] > starts[0])
        assertEquals(listOf(1, 1), reconnects)
    }

    @Test
    fun aFileThatChangedIsRefusedNotSpliced() {
        cutAfter.add(100_000)
        val s = stream().open()
        etag = "\"v2\""
        try {
            s.readBytes()
            fail("expected the download to be refused")
        } catch (e: DownloadLostException) {
            assertTrue(e.message!!.contains("changed"))
        }
    }

    @Test
    fun aServerWithoutValidatorsCannotResume() {
        etag = null
        cutAfter.add(100_000)
        try {
            stream().open().readBytes()
            fail("expected the download to be lost")
        } catch (e: DownloadLostException) {
            assertTrue(e.message!!.contains("can't resume"))
        }
    }

    @Test
    fun retriesAreCappedWhenTheServerKeepsFailing() {
        cutAfter.add(100_000)
        rangeStatus = 503
        val reconnects = mutableListOf<Int>()
        try {
            stream(reconnects, retries = 3).open().readBytes()
            fail("expected the download to be lost")
        } catch (e: DownloadLostException) {
            assertEquals(listOf(1, 2, 3), reconnects)
        }
    }

    @Test
    fun aFailedFirstRequestReportsItsStatus() {
        try {
            ResumableHttpStream("http://127.0.0.1:${server.address.port}/missing", allowed = { true }).open()
            fail("expected an HTTP error")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.code)
        }
    }
}
