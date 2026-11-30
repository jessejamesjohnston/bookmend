package com.merrimentlabs.bookmend.usb

import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * What a recovery image looks like from its first bytes. Every image in
 * Google's three catalogs, ChromeOS, ChromeOS Flex and Googlebook, is a GPT
 * disk image: the boot signature 55 AA at byte 510 and a GPT header ("EFI
 * PART") at byte 512. They download as a zip whose first entry is that image
 * (a .bin). The same tests serve the file picker, before a drive is chosen,
 * and the write itself, before the first sector of a picked file is written.
 *
 * This proves a file is shaped like a disk image, not that it is a genuine
 * or working one: only a catalog checksum can say that.
 */
object RecoveryImageFormat {

    /** The fewest bytes [isDiskImage] needs: through the GPT signature. */
    const val HEAD_BYTES = 520

    /** The smallest image accepted from the picker. Google's smallest recovery image is about 1.5 GB. */
    const val MIN_IMAGE_BYTES = 1_000_000_000L

    /** True when [head] starts like a zip file (a local file header). */
    fun isZip(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()

    /** True when [head] carries the boot signature and a GPT header where a recovery image has them. */
    fun isDiskImage(head: ByteArray): Boolean =
        head.size >= HEAD_BYTES && head[510] == 0x55.toByte() && head[511] == 0xAA.toByte() &&
            head.copyOfRange(512, 520).contentEquals(GPT_SIGNATURE)

    /** Why a picked file is refused, or that it may be written. */
    enum class Verdict { DISK_IMAGE, ZIPPED_DISK_IMAGE, NOT_AN_IMAGE, ZIP_WITHOUT_AN_IMAGE, TOO_SMALL }

    /**
     * Checks a picked file before any drive is chosen. [open] opens the file
     * from its start (called up to twice); [size] is its length when the
     * provider reports one.
     *
     * @throws IOException when the file can't be read.
     */
    fun check(open: () -> InputStream, size: Long?): Verdict {
        val head = open().use { it.readUpTo(HEAD_BYTES) }
        if (isZip(head)) return checkZip(open)
        if (!isDiskImage(head)) return Verdict.NOT_AN_IMAGE
        if (size != null && size in 1 until MIN_IMAGE_BYTES) return Verdict.TOO_SMALL
        return Verdict.DISK_IMAGE
    }

    /**
     * The first .bin entry decides, as it does for the write. Entries before
     * it are read to skip them, so at most [MAX_SKIP_BYTES] of them are read:
     * Google's zips put the image first, and a zip that hides it deeper isn't
     * one of theirs.
     */
    private fun checkZip(open: () -> InputStream): Verdict = try {
        ZipInputStream(open()).use { zip ->
            var skipped = 0L
            val discard = ByteArray(SKIP_BUFFER)
            var entry = zip.nextEntry
            var looked = 0
            while (entry != null && (entry.isDirectory || !entry.name.endsWith(".bin", ignoreCase = true))) {
                if (++looked >= MAX_ENTRIES) return@use Verdict.ZIP_WITHOUT_AN_IMAGE
                while (true) {
                    val n = zip.read(discard)
                    if (n < 0) break
                    skipped += n
                    if (skipped > MAX_SKIP_BYTES) return@use Verdict.ZIP_WITHOUT_AN_IMAGE
                }
                entry = zip.nextEntry
            }
            when {
                entry == null -> Verdict.ZIP_WITHOUT_AN_IMAGE
                !isDiskImage(zip.readUpTo(HEAD_BYTES)) -> Verdict.NOT_AN_IMAGE
                entry.size in 1 until MIN_IMAGE_BYTES -> Verdict.TOO_SMALL
                else -> Verdict.ZIPPED_DISK_IMAGE
            }
        }
    } catch (e: ZipException) {
        // A zip java.util.zip can't read (a stored entry with a data descriptor, say): the write
        // couldn't read it either, so it is refused as not an image, not as an unreadable file.
        Verdict.NOT_AN_IMAGE
    }

    private val GPT_SIGNATURE = "EFI PART".toByteArray(Charsets.US_ASCII)

    /**
     * Up to [count] bytes from the start, fewer only at the end of the
     * stream. InputStream.readNBytes would do, but Android has it only from
     * Android 13, below this app's minimum.
     */
    internal fun InputStream.readUpTo(count: Int): ByteArray {
        val bytes = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val n = read(bytes, filled, count - filled)
            if (n < 0) break
            filled += n
        }
        return if (filled == count) bytes else bytes.copyOf(filled)
    }

    /** Recovery zips hold the image first; a zip that hides it deeper isn't one of Google's. */
    private const val MAX_ENTRIES = 8

    /** How much of the entries before the image is read to skip them, at most. */
    private const val MAX_SKIP_BYTES = 64L * 1024 * 1024
    private const val SKIP_BUFFER = 64 * 1024
}
