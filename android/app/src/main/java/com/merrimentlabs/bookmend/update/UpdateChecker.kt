package com.merrimentlabs.bookmend.update

import android.util.Log
import androidx.annotation.VisibleForTesting
import com.google.gson.JsonParser
import com.merrimentlabs.bookmend.ui.Links
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a check for a newer release found. */
sealed interface UpdateCheckResult {
    /** [version] (without its `v`) is newer than the installed one. */
    data class Available(val version: String) : UpdateCheckResult

    /** The latest release is the installed version or older. */
    data object UpToDate : UpdateCheckResult

    /** The repository has no published release yet (GitHub answers 404). */
    data object NoRelease : UpdateCheckResult

    /** No connection, or GitHub couldn't be reached. */
    data object Offline : UpdateCheckResult

    /** GitHub answered, but not with a release that can be read (a rate limit, a server error, an odd tag). */
    data object Failed : UpdateCheckResult
}

/**
 * Asks GitHub's public API for Bookmend's latest release and compares it with the installed
 * version. One unauthenticated GET that carries no account, device or app version, only the app's
 * name as its User-Agent (GitHub refuses requests without one). Nothing is downloaded: when there
 * is a newer version, the person opens the release page and installs it themselves. This is the
 * only request Bookmend makes to anywhere but Google's download server, and only when the person
 * asks for a check or has turned the weekly check on.
 *
 * @param open Opens one connection; tests pass a fake.
 */
class UpdateChecker(
    /**
     * The deadline for reading the answer's body, counted from the start of the check and tested
     * between reads; tests shorten it. Connecting and the response headers are bounded only by the
     * connection's own timeouts.
     */
    private val totalMillis: Long = TOTAL_MS,
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
) {

    /**
     * Compares the latest published release with [installedVersion]. Never throws: no connection is
     * [UpdateCheckResult.Offline], and anything else that goes wrong, an Error included, is
     * [UpdateCheckResult.Failed]. The answer is read only up to [MAX_ANSWER_BYTES] and within
     * [totalMillis]; a real answer is a few kilobytes.
     */
    suspend fun check(installedVersion: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + totalMillis
        var connection: HttpURLConnection? = null
        try {
            val c = open(LATEST).also { connection = it }
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", USER_AGENT)
            when (val code = c.responseCode) {
                404 -> UpdateCheckResult.NoRelease
                !in 200..299 -> {
                    Log.w(TAG, "GitHub answered HTTP $code")
                    UpdateCheckResult.Failed
                }
                else -> {
                    val body = readBounded(c.inputStream, deadline) ?: return@withContext UpdateCheckResult.Failed
                    val tag = runCatching { JsonParser.parseString(body).asJsonObject.get("tag_name")?.asString }.getOrNull()
                    when (AppVersion.isNewer(tag, installedVersion)) {
                        true -> UpdateCheckResult.Available(AppVersion.display(tag!!))
                        false -> UpdateCheckResult.UpToDate
                        null -> UpdateCheckResult.Failed
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "GitHub couldn't be reached", e)
            UpdateCheckResult.Offline
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // An Error too (out of memory on an odd answer): a failed check, never the end of the app or the job.
            Log.w(TAG, "The update check failed", e)
            UpdateCheckResult.Failed
        } finally {
            connection?.disconnect()
        }
    }

    /** The body as text, or null when it is larger than [MAX_ANSWER_BYTES] or arrives after [deadline]. */
    private fun readBounded(stream: InputStream, deadline: Long): String? = stream.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            if (System.currentTimeMillis() > deadline) {
                Log.w(TAG, "GitHub's answer took too long")
                return null
            }
            val n = it.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_ANSWER_BYTES) {
                Log.w(TAG, "GitHub's answer was larger than a release")
                return null
            }
        }
        out.toString(Charsets.UTF_8.name())
    }

    companion object {
        private const val TAG = "UpdateCheck"

        /** The most of an answer read; the real one is a few kilobytes. */
        const val MAX_ANSWER_BYTES = 64 * 1024

        /**
         * The body's deadline from the start of the check, tested between reads. It is not a hard
         * total: connecting and each socket read are bounded by [TIMEOUT_MS] apiece.
         */
        private const val TOTAL_MS = 30_000L
        private const val TIMEOUT_MS = 15_000
        private const val USER_AGENT = "Bookmend"

        /** The one address the check asks. */
        const val LATEST = "https://api.github.com/repos/jessejamesjohnston/bookmend/releases/latest"

        /** Where a person reads about and downloads the newest release. Built here, never taken from a response. */
        const val RELEASES_PAGE = "${Links.REPO}/releases/latest"

        /** Makes the checker the Settings row and the weekly check use; tests replace it. */
        @VisibleForTesting
        @Volatile
        var factory: () -> UpdateChecker = { UpdateChecker() }
    }
}
