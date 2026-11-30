package com.merrimentlabs.bookmend.data

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A recovery image only ever downloads from Google's documented host,
 * https://dl.google.com. The rule is tested in both directions: a generated
 * set of addresses that must be refused (each carries a marker that must not
 * survive into the catalog) and a table of real catalog address shapes that
 * must be accepted. Both catalog parsers are run, since each reads its own
 * format.
 */
class ImageHostTest {

    private val gson = Gson()

    /** Real address shapes from Google's three public catalogs. */
    private val accepted = listOf(
        "https://dl.google.com/dl/edgedl/chromeos/recovery/chromeos_16700.70.0_asurada_recovery_ltc-channel_AsuradaMPKeys-v10.bin.zip",
        "https://dl.google.com/dl/edgedl/chromeos/recovery/chromeos_16700.70.0_reven_recovery_ltc-channel_RevenMPKeys-v11.bin.zip",
        "https://dl.google.com/device/recovery/lapis-user/16693588/recovery.zip",
        "https://dl.google.com/dl/edgedl/chromeos/recovery/chromeos_15117.112.0_hana_recovery_stable-channel_mp-v6.bin.zip",
        "HTTPS://DL.GOOGLE.COM/dl/edgedl/chromeos/recovery/upper.bin.zip",
        "https://dl.google.com/device/recovery/a-user/1/recovery.zip?alt=media",
    )

    /** Ways an address can point somewhere else, or only look like it points at Google. */
    private val refusedShapes: List<(String) -> String> = listOf(
        { m -> "http://dl.google.com/$m.zip" },
        { m -> "ftp://dl.google.com/$m.zip" },
        { m -> "content://com.example.files/$m.zip" },
        { m -> "file:///sdcard/$m.zip" },
        { m -> "javascript:alert('$m')" },
        { m -> "//dl.google.com/$m.zip" },
        { m -> "dl.google.com/$m.zip" },
        { m -> "/dl/edgedl/$m.zip" },
        { m -> "https:///$m.zip" },
        { m -> "https://user@dl.google.com/$m.zip" },
        { m -> "https://user:pass@dl.google.com/$m.zip" },
        { m -> "https://dl.google.com@evil.example/$m.zip" },
        { m -> "https://dl.google.com:443/$m.zip" },
        { m -> "https://dl.google.com:8443/$m.zip" },
        { m -> "https://dl.google.com./$m.zip" },
        { m -> "https://dl.google.com.evil.example/$m.zip" },
        { m -> "https://evil-dl.google.com/$m.zip" },
        { m -> "https://xdl.google.com/$m.zip" },
        { m -> "https://dl.google.co/$m.zip" },
        { m -> "https://dl-google.com/$m.zip" },
        { m -> "https://google.com/$m.zip" },
        { m -> "https://www.google.com/$m.zip" },
        { m -> "https://storage.googleapis.com/$m.zip" },
        { m -> "https://dl%2Egoogle.com/$m.zip" },
        { m -> "https://dl.gооgle.com/$m.zip" },
        { m -> "https://142.250.72.110/$m.zip" },
        { m -> "https://evil.example#@dl.google.com/$m.zip" },
        { m -> "https://evil.example\\@dl.google.com/$m.zip" },
        { m -> "https://dl.google.com\\@evil.example/$m.zip" },
        { m -> "https://dl.google.com /$m.zip" },
        { m -> "https://dl.google.com\n.evil.example/$m.zip" },
        { m -> " https://evil.example/$m.zip" },
    )

    private fun refused(): List<String> = refusedShapes.mapIndexed { i, shape -> shape("$MARKER-$i") }

    private fun chromeOsJson(urls: List<String>) = gson.toJson(urls.mapIndexed { i, url -> mapOf("name" to "Model $i", "manufacturer" to "Acme", "channel" to "stable", "url" to url) })

    private fun googlebookJson(urls: List<String>) = gson.toJson(urls.mapIndexed { i, url -> mapOf("name" to "Model $i", "manufacturer" to "Acme", "channel" to "STABLE", "url" to url) })

    @Test
    fun theChromebookCatalogKeepsOnlyGooglesHost() {
        val images = CatalogParser.chromeOs(chromeOsJson(accepted + refused()), isFlex = false)
        assertEquals(accepted, images.map { it.url })
        assertTrue(images.none { MARKER in it.url || MARKER in it.name })
    }

    @Test
    fun theGooglebookCatalogKeepsOnlyGooglesHost() {
        val images = CatalogParser.googlebook(googlebookJson(accepted + refused()))
        assertEquals(accepted, images.map { it.url })
        assertTrue(images.none { MARKER in it.url || MARKER in it.name })
    }

    @Test
    fun theCatalogsThemselvesComeFromTheSameHost() {
        listOf(RecoveryRepository.CHROMEOS_URL, RecoveryRepository.FLEX_URL, RecoveryRepository.GOOGLEBOOK_URL)
            .forEach { assertTrue(it, ImageHost.isAllowed(it)) }
    }

    private companion object {
        const val MARKER = "REFUSED-MARKER"
    }
}
