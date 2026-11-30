package com.merrimentlabs.bookmend.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL

/** A server answered with a redirect to an address that isn't [ImageHost]; nothing was sent there. */
class OffHostRedirectException : IOException("redirected away from ${ImageHost.HOST}")

/**
 * The one host Bookmend talks to: Google's documented download host. Every
 * image address in Google's three public catalogs is an https address on
 * dl.google.com, so anything else in a catalog is refused rather than
 * downloaded and written to a drive, and [connect] holds every request,
 * redirects included, to the same rule.
 */
object ImageHost {

    const val HOST = "dl.google.com"

    /**
     * True only for an absolute https address whose whole authority is
     * exactly [HOST]: no user name, no port, no trailing dot, no escapes. The
     * check reads the raw authority, so an address that merely contains the
     * host somewhere (after an @, in a fragment, as a subdomain) is refused.
     */
    fun isAllowed(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return false
        }
        return uri.isAbsolute && !uri.isOpaque &&
            uri.scheme.equals("https", ignoreCase = true) &&
            uri.rawAuthority.equals(HOST, ignoreCase = true)
    }

    /**
     * Makes a request to [url] and returns the connection with its final
     * answer read. Redirects are followed by hand, and only to addresses
     * [allowed] accepts: a redirect anywhere else throws
     * [OffHostRedirectException] before that address is contacted. An address
     * that isn't allowed to begin with is refused the same way.
     *
     * @param open Makes one unfollowed request; tests pass a fake server.
     * @param allowed The host rule; tests that use a local server widen it.
     */
    fun connect(
        url: String,
        headers: Map<String, String>,
        open: (String) -> HttpURLConnection = ::openUnfollowed,
        allowed: (String) -> Boolean = ::isAllowed,
    ): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            if (!allowed(current)) throw OffHostRedirectException()
            val connection = open(current).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 60_000
                // One request per connection. A kept-alive connection is closed by
                // draining the rest of its body, which on a stalled network waits for
                // the read timeout; without keep-alive, a stop's disconnect closes the socket at once.
                setRequestProperty("Connection", "close")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = connection.responseCode
            val location = connection.getHeaderField("Location")
            if (code !in REDIRECTS || location == null) return connection
            connection.disconnect()
            current = try {
                URI(current).resolve(location.trim()).toString()
            } catch (e: IllegalArgumentException) {
                throw OffHostRedirectException()
            }
        }
        throw OffHostRedirectException()
    }

    /** A connection to [url] that makes its request when first read; [connect] sets it up. */
    fun openUnfollowed(url: String): HttpURLConnection = URL(url).openConnection() as HttpURLConnection

    private const val MAX_REDIRECTS = 5
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
}
