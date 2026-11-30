package com.merrimentlabs.bookmend.data

import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.google.gson.Gson
import java.time.LocalDate
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken

/**
 * A ChromeOS or ChromeOS Flex catalog entry (`recovery2.json`), with only the fields Bookmend
 * reads: the rest (descriptions, photos, SKUs, hardware ID lists) is ignored.
 */
internal data class ChromeOsEntry(
    @SerializedName("manufacturer") val manufacturer: String?,
    @SerializedName("name") val name: String?,
    @SerializedName("channel") val channel: String?,
    @SerializedName("version") val version: String?,
    @SerializedName("url") val url: String?,
    @SerializedName("filesize") val filesize: Long?,
    @SerializedName("zipfilesize") val zipfilesize: Long?,
    @SerializedName("sha1") val sha1: String?,
    @SerializedName("hwidmatch") val hwidmatch: String?,
)

/** Google's Googlebook catalog entry (`device/recovery/production_recovery.json`). */
internal data class GooglebookEntry(
    @SerializedName("manufacturer") val manufacturer: String?,
    @SerializedName("name") val name: String?,
    @SerializedName("model") val model: String?,
    @SerializedName("device") val device: String?,
    @SerializedName("channel") val channel: String?,
    @SerializedName("url") val url: String?,
    @SerializedName("filesize") val filesize: Long?,
    @SerializedName("zipfilesize") val zipfilesize: Long?,
    @SerializedName("md5") val md5: String?,
    @SerializedName("buildidentifier") val buildIdentifier: String?,
    @SerializedName("dateupdated") val dateUpdated: String?,
)

/**
 * Turns the catalogs' JSON into [CatalogImage]s, dropping entries that can't
 * be flashed: no name, or an address that isn't on [ImageHost]. Pure: no
 * network, no Android.
 */
object CatalogParser {

    private val gson = Gson()

    fun chromeOs(json: String, isFlex: Boolean): List<CatalogImage> {
        val type = object : TypeToken<List<ChromeOsEntry>>() {}.type
        val entries: List<ChromeOsEntry> = parse(json, type)
        return entries.mapNotNull { e ->
            val url = e.url?.takeIf(ImageHost::isAllowed) ?: return@mapNotNull null
            val name = e.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            CatalogImage(
                family = DeviceFamily.CHROMEBOOK,
                manufacturer = e.manufacturer?.trim()?.takeIf { it.isNotEmpty() } ?: OTHER,
                name = name,
                channel = e.channel?.uppercase() ?: "STABLE",
                version = e.version,
                url = url,
                downloadBytes = e.zipfilesize?.takeIf { it > 1 },
                imageBytes = e.filesize?.takeIf { it > 0 },
                digest = e.sha1?.takeIf { it.isNotBlank() }?.let { ExpectedDigest.sha1(it) },
                hwidMatch = e.hwidmatch?.takeIf { it.isNotBlank() },
                isFlex = isFlex,
            )
        }
    }

    fun googlebook(json: String): List<CatalogImage> {
        val type = object : TypeToken<List<GooglebookEntry>>() {}.type
        val entries: List<GooglebookEntry> = parse(json, type)
        return entries.mapNotNull { e ->
            val url = e.url?.takeIf(ImageHost::isAllowed) ?: return@mapNotNull null
            val name = (e.name ?: e.model)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            CatalogImage(
                family = DeviceFamily.GOOGLEBOOK,
                manufacturer = e.manufacturer?.trim()?.takeIf { it.isNotEmpty() } ?: OTHER,
                name = name,
                channel = e.channel?.uppercase() ?: "STABLE",
                version = e.buildIdentifier,
                url = url,
                // The catalog writes 1 here as a placeholder; treat it as unknown.
                downloadBytes = e.zipfilesize?.takeIf { it > 1 },
                imageBytes = e.filesize?.takeIf { it > 0 },
                digest = e.md5?.takeIf { it.isNotBlank() }?.let { ExpectedDigest.md5(it) },
                // Googlebook builds are named by build number; the date reads better, when given.
                updated = e.dateUpdated?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() },
            )
        }
    }

    private fun <T> parse(json: String, type: java.lang.reflect.Type): List<T> = try {
        gson.fromJson<List<T>>(json, type).orEmpty().filterNotNull()
    } catch (e: JsonParseException) {
        emptyList()
    } catch (e: IllegalStateException) {
        emptyList()
    }

    private const val OTHER = "Other"
}
