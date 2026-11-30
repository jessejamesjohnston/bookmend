package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.imageBytes
import com.merrimentlabs.bookmend.usb.fake.zipOf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a picked file must look like before Bookmend will write it, tested in
 * both directions: generated files that must be refused, and the shapes
 * Google's recovery downloads really have (checked against the first bytes of
 * a ChromeOS, a ChromeOS Flex and a Googlebook zip) that must be accepted.
 */
class RecoveryImageFormatTest {

    private val big = RecoveryImageFormat.MIN_IMAGE_BYTES * 3 / 2

    private fun check(bytes: ByteArray, size: Long? = bytes.size.toLong()) =
        RecoveryImageFormat.check({ ByteArrayInputStream(bytes) }, size)

    /** A disk-image head with one byte of its signatures changed at [at]. */
    private fun brokenAt(at: Int) = diskImage(4096).also { it[at] = (it[at] + 1).toByte() }

    /** A zip whose entry is stored, not deflated, with sizes in its header, as some tools write. */
    private fun storedZip(name: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            val entry = ZipEntry(name).apply {
                method = ZipEntry.STORED
                size = data.size.toLong()
                compressedSize = data.size.toLong()
                crc = CRC32().apply { update(data) }.value
            }
            zip.putNextEntry(entry)
            zip.write(data)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun filesThatAreNotRecoveryImagesAreRefused() {
        val refused = listOf(
            "an XML file" to ("<?xml version=\"1.0\"?><manifest/>" + " ".repeat(5000)).toByteArray(),
            "random bytes" to imageBytes(10_000),
            "an empty file" to ByteArray(0),
            "a file shorter than the header" to diskImage(4096).copyOf(519),
            "a PNG" to (byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(4000)),
            "no boot signature" to brokenAt(510),
            "half a boot signature" to brokenAt(511),
            "no GPT header" to brokenAt(512),
            "a GPT header one byte off" to brokenAt(519),
            "a GPT header where 4K-sector disks keep it" to ByteArray(8192).also { "EFI PART".toByteArray().copyInto(it, 4096); it[510] = 0x55; it[511] = 0xAA.toByte() },
        )
        for ((name, bytes) in refused) assertEquals(name, RecoveryImageFormat.Verdict.NOT_AN_IMAGE, check(bytes, big))

        assertEquals("a zip without a .bin", RecoveryImageFormat.Verdict.ZIP_WITHOUT_AN_IMAGE, check(zipOf("readme.txt" to "hi".toByteArray())))
        assertEquals("a zip whose .bin isn't a disk image", RecoveryImageFormat.Verdict.NOT_AN_IMAGE, check(zipOf("image.bin" to imageBytes(5000))))
        val deep = (1..9).map { "note$it.txt" to "x".toByteArray() } + ("image.bin" to diskImage(5000))
        assertEquals("a .bin hidden behind many files", RecoveryImageFormat.Verdict.ZIP_WITHOUT_AN_IMAGE, check(zipOf(*deep.toTypedArray())))
        assertEquals("a disk image far too small", RecoveryImageFormat.Verdict.TOO_SMALL, check(diskImage(4096)))
        assertEquals("a zipped image whose header says it's too small", RecoveryImageFormat.Verdict.TOO_SMALL, check(storedZip("image.bin", diskImage(4096))))
    }

    @Test
    fun recoveryImagesAreAccepted() {
        val head = diskImage(64 * 1024)
        assertEquals("a raw image of a real size", RecoveryImageFormat.Verdict.DISK_IMAGE, check(head, big))
        assertEquals("a raw image whose size the provider doesn't report", RecoveryImageFormat.Verdict.DISK_IMAGE, check(head, null))
        // ChromeOS and Flex: one deflated .bin named after the build. Googlebook: one .bin with a data
        // descriptor, so its header carries no size. ZipOutputStream writes deflated entries that way.
        assertEquals(RecoveryImageFormat.Verdict.ZIPPED_DISK_IMAGE, check(zipOf("chromeos_16700.70.0_asurada_recovery_ltc-channel_AsuradaMPKeys-v10.bin" to head)))
        assertEquals(RecoveryImageFormat.Verdict.ZIPPED_DISK_IMAGE, check(zipOf("android-desktop_signed_recovery_image.bin" to head)))
        assertEquals("a .bin after a readme", RecoveryImageFormat.Verdict.ZIPPED_DISK_IMAGE, check(zipOf("readme.txt" to "hi".toByteArray(), "IMAGE.BIN" to head)))
    }

    @Test
    fun aZipThatHidesItsImageBehindManyBytesIsRefusedWithoutReadingThemAll() {
        // 200 MB of padding before the image: Google's zips put the image first, so skipping that
        // much would only keep "Checking the file…" up for a long time.
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("padding.dat"))
            val zeros = ByteArray(1 shl 20)
            repeat(200) { zip.write(zeros) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("image.bin"))
            zip.write(diskImage(4096))
            zip.closeEntry()
        }
        val started = System.nanoTime()
        assertEquals(RecoveryImageFormat.Verdict.ZIP_WITHOUT_AN_IMAGE, check(out.toByteArray()))
        assertTrue("refused after reading only a bounded amount", System.nanoTime() - started < 2_000_000_000L)
    }

    @Test
    fun aZipThatJavaCannotReadIsRefusedAsNotAnImage() {
        // A stored entry that still declares a data descriptor: java.util.zip refuses to read it, so
        // the write couldn't either. It's the file's fault, not a missing or moved file.
        val stored = storedZip("image.bin", diskImage(4096))
        stored[6] = (stored[6].toInt() or 0x08).toByte()
        assertEquals(RecoveryImageFormat.Verdict.NOT_AN_IMAGE, check(stored))
    }

    @Test
    fun theWriteAndThePickerReadTheHeaderTheSameWay() {
        assertEquals(true, RecoveryImageFormat.isDiskImage(diskImage(520)))
        assertEquals(false, RecoveryImageFormat.isDiskImage(diskImage(520).copyOf(519)))
        assertEquals(true, RecoveryImageFormat.isZip(zipOf("a.bin" to ByteArray(1))))
        assertEquals(false, RecoveryImageFormat.isZip(diskImage(520)))
    }
}
