package com.merrimentlabs.bookmend.data

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * "Bookmend talks only to dl.google.com" holds for redirects too. A real
 * server whose redirect points at another host never gets that host
 * contacted, and the rule for where a redirect may go is tested in both
 * directions: generated targets that must be refused (each carries a marker
 * that must never reach an error) and the shapes that must be followed.
 */
class RedirectTest {

    private lateinit var google: HttpServer
    private lateinit var elsewhere: HttpServer
    private val elsewhereRequests = AtomicInteger()

    @Before
    fun start() {
        elsewhere = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        elsewhere.createContext("/") { ex -> elsewhereRequests.incrementAndGet(); ex.sendResponseHeaders(200, 0); ex.close() }
        elsewhere.start()
        google = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        google.createContext("/") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:${elsewhere.address.port}/image.zip")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        google.start()
    }

    @After
    fun stop() {
        google.stop(0)
        elsewhere.stop(0)
    }

    @Test
    fun theDownloadNeverFollowsARedirectToAnotherHost() {
        val origin = "http://127.0.0.1:${google.address.port}/"
        assertThrows(OffHostRedirectException::class.java) {
            ImageHost.connect("${origin}image.zip", emptyMap(), allowed = { it.startsWith(origin) })
        }
        assertEquals(0, elsewhereRequests.get())
    }

    @Test
    fun anAddressOffTheHostIsNeverContacted() {
        assertThrows(OffHostRedirectException::class.java) {
            ImageHost.connect("http://127.0.0.1:${elsewhere.address.port}/image.zip", emptyMap())
        }
        assertEquals(0, elsewhereRequests.get())
    }

    /** A fake server: [redirects] maps an address to where it redirects; anything else answers 200. */
    private fun fakeServer(redirects: Map<String, String>, contacted: MutableList<String>): (String) -> HttpURLConnection = { url ->
        contacted += url
        object : HttpURLConnection(URL("https://placeholder.invalid/")) {
            override fun getResponseCode() = if (url in redirects) 302 else 200
            override fun getHeaderField(name: String?) = if (name == "Location") redirects[url] else null
            override fun getInputStream() = ByteArrayInputStream(ByteArray(0))
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
        }
    }

    private val start = "https://dl.google.com/dl/edgedl/chromeos/recovery/image.bin.zip"

    /** Where a redirect may not take a download. */
    private val refusedTargets: List<(String) -> String> = listOf(
        { m -> "http://dl.google.com/$m.zip" },
        { m -> "https://evil.example/$m.zip" },
        { m -> "//evil.example/$m.zip" },
        { m -> "https://dl.google.com.evil.example/$m.zip" },
        { m -> "https://user@dl.google.com/$m.zip" },
        { m -> "https://dl.google.com:8443/$m.zip" },
        { m -> "https://dl.google.com@evil.example/$m.zip" },
        { m -> "https://storage.googleapis.com/$m.zip" },
        { m -> "https://redirector.gvt1.com/$m.zip" },
        { m -> "ftp://dl.google.com/$m.zip" },
        { m -> "file:///sdcard/$m.zip" },
        { m -> "https://dl.google.com./$m.zip" },
        { m -> "https://142.250.72.110/$m.zip" },
    )

    /** Where a redirect may take a download: the same host, said in any of these ways. */
    private val followedTargets = listOf(
        "/dl/edgedl/chromeos/recovery/other.bin.zip",
        "other.bin.zip",
        "https://dl.google.com/device/recovery/a-user/1/recovery.zip",
        "HTTPS://DL.GOOGLE.COM/upper.zip",
        "https://dl.google.com/r.zip?alt=media",
    )

    @Test
    fun aRedirectOffTheHostIsRefusedBeforeItIsFollowed() {
        refusedTargets.forEachIndexed { i, shape ->
            val target = shape("$MARKER-$i")
            val contacted = mutableListOf<String>()
            val error = assertThrows(OffHostRedirectException::class.java) {
                ImageHost.connect(start, emptyMap(), open = fakeServer(mapOf(start to target), contacted))
            }
            assertEquals(target, listOf(start), contacted)
            assertFalse("the target never reaches an error", MARKER in error.message.orEmpty())
        }
    }

    @Test
    fun aRedirectWithinTheHostIsFollowed() {
        for (target in followedTargets) {
            val contacted = mutableListOf<String>()
            val connection = ImageHost.connect(start, emptyMap(), open = fakeServer(mapOf(start to target), contacted))
            assertEquals(target, 200, connection.responseCode)
            assertEquals(target, 2, contacted.size)
            assertTrue(contacted[1], ImageHost.isAllowed(contacted[1]))
        }
    }

    @Test
    fun everyRequestAsksForTheConnectionToClose() {
        // A kept-alive connection is closed by draining the rest of its body, which on a stalled
        // network waits for the read timeout; with "Connection: close", a stop closes the socket at once.
        val sent = mutableListOf<String?>()
        ImageHost.connect(start, mapOf("Range" to "bytes=10-"), open = { url ->
            object : HttpURLConnection(URL(url)) {
                override fun getResponseCode(): Int { sent += getRequestProperty("Connection"); return 200 }
                override fun getInputStream() = ByteArrayInputStream(ByteArray(0))
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
            }
        })
        assertEquals(listOf<String?>("close"), sent)
    }

    @Test
    fun aRedirectLoopEnds() {
        val contacted = mutableListOf<String>()
        assertThrows(OffHostRedirectException::class.java) {
            ImageHost.connect(start, emptyMap(), open = fakeServer(mapOf(start to start), contacted))
        }
        assertEquals(6, contacted.size)
    }

    private companion object {
        const val MARKER = "REDIRECT-MARKER"
    }
}
