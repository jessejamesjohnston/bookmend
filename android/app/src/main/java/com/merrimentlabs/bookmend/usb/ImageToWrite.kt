package com.merrimentlabs.bookmend.usb

/**
 * What a write puts on the drive, by where it comes from. The kind decides
 * how far the result can be proven, so it is never inferred from a missing
 * checksum.
 */
sealed interface ImageToWrite {

    /**
     * An official image from Google's catalog. It always carries the
     * catalog's checksum: a catalog entry without one can't be expressed
     * here, so it can't be downloaded.
     *
     * @param imageBytes The image's size from the catalog, when known.
     */
    data class Download(val url: String, val digest: ExpectedDigest, val imageBytes: Long?) : ImageToWrite

    /** A file the person picked. The app can prove only that it was written faithfully. */
    data class LocalFile(val uri: String) : ImageToWrite
}
