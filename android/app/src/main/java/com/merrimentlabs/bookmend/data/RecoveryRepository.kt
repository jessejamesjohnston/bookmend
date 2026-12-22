package com.merrimentlabs.bookmend.data

import androidx.annotation.VisibleForTesting
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Fetches a catalog's text. Tests serve fixtures instead. */
fun interface CatalogFetcher {
    @Throws(IOException::class)
    fun get(url: String): String
}

/**
 * HTTPS GET held to the host rule, redirects included ([ImageHost.connect]);
 * non-200 is an error.
 *
 * @param allowed The host rule; tests that use a local server widen it.
 */
class HttpCatalogFetcher(private val allowed: (String) -> Boolean = ImageHost::isAllowed) : CatalogFetcher {
    override fun get(url: String): String {
        val connection = ImageHost.connect(url, emptyMap(), allowed = allowed)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode} for $url")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

sealed interface CatalogResult {
    data class Loaded(val images: List<CatalogImage>) : CatalogResult

    /** Nothing could be fetched; the screen offers to try again. */
    data object Unavailable : CatalogResult
}

/**
 * Google's public recovery catalogs, fetched once per process per family and
 * shared by every screen. Only public catalogs are read: ChromeOS (plus
 * ChromeOS Flex) and the Googlebook catalog Google's Device Recovery Utility
 * uses. A failed fetch isn't cached, so the next try gets a fresh chance.
 */
class RecoveryRepository(
    private val fetcher: CatalogFetcher = HttpCatalogFetcher(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    companion object {
        /** Process-wide instance so every screen shares one cached catalog. Tests may swap it. */
        @set:VisibleForTesting
        var instance: RecoveryRepository = RecoveryRepository()

        const val CHROMEOS_URL = "https://dl.google.com/dl/edgedl/chromeos/recovery/recovery2.json"
        const val FLEX_URL = "https://dl.google.com/dl/edgedl/chromeos/recovery/cloudready_recovery2.json"
        const val GOOGLEBOOK_URL = "https://dl.google.com/dl/edgedl/device/recovery/production_recovery.json"
    }

    private val mutex = Mutex()
    private val cache = mutableMapOf<DeviceFamily, List<CatalogImage>>()

    /**
     * Every image Google publishes for [family], from the cache once all of its catalogs have answered.
     * With one catalog missing, the others' images; [CatalogResult.Unavailable] when there are none.
     */
    suspend fun load(family: DeviceFamily): CatalogResult = mutex.withLock {
        cache[family]?.let { return@withLock CatalogResult.Loaded(it) }
        val parts = withContext(io) {
            when (family) {
                DeviceFamily.CHROMEBOOK -> listOf(
                    fetch(CHROMEOS_URL) { CatalogParser.chromeOs(it, isFlex = false) },
                    fetch(FLEX_URL) { CatalogParser.chromeOs(it, isFlex = true) },
                )
                DeviceFamily.GOOGLEBOOK -> listOf(fetch(GOOGLEBOOK_URL) { CatalogParser.googlebook(it) })
            }
        }
        val images = parts.filterNotNull().flatten()
        if (images.isEmpty()) return@withLock CatalogResult.Unavailable
        // Kept only when every catalog answered: a list missing one is fetched again on the next load.
        if (null !in parts) cache[family] = images
        CatalogResult.Loaded(images)
    }

    /** The catalog at [url], parsed; null when it couldn't be fetched. */
    private inline fun fetch(url: String, parse: (String) -> List<CatalogImage>): List<CatalogImage>? =
        try {
            parse(fetcher.get(url))
        } catch (e: IOException) {
            null
        }
}
