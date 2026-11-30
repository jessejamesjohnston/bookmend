package com.merrimentlabs.bookmend.usb.fake

import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.DriveConnector
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Connects every device to [drive] and counts claims and releases. */
class FakeDriveConnector(private val drive: FakeMassStorage) : DriveConnector {
    var connects = 0
    var releases = 0
    override fun connect(device: android.hardware.usb.UsbDevice): Claim {
        connects++
        return Claim.Ok(BotDevice(drive)) { releases++ }
    }
}

/** Serves [bytes] for any URL, as a zip download when [isZip]. */
class BytesSource(private val bytes: ByteArray, private val isZip: Boolean) : ImageSourceOpener {
    var stream: TrackingStream? = null
    override fun open(url: String, onStep: (String) -> Unit): SourceResult {
        val s = TrackingStream(bytes)
        stream = s
        return SourceResult.Ok(OpenedSource(s, bytes.size.toLong(), isZip))
    }
}

/** Records whether the flasher closed the stream. */
class TrackingStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
    var closed = false
    override fun close() {
        closed = true
        super.close()
    }
}

/** Deterministic pseudo-random bytes, so a misplaced sector can't hide in a pattern. */
fun imageBytes(size: Int, seed: Int = 7): ByteArray = Random(seed).nextBytes(size)

/**
 * Pseudo-random bytes shaped like the start of a recovery image: the boot
 * signature at byte 510 and a GPT header ("EFI PART") at byte 512, as every
 * image in Google's catalogs carries.
 */
fun diskImage(size: Int, seed: Int = 7): ByteArray = imageBytes(size, seed).also { bytes ->
    bytes[510] = 0x55
    bytes[511] = 0xAA.toByte()
    "EFI PART".toByteArray(Charsets.US_ASCII).copyInto(bytes, 512)
}

/** A zip holding [entries] (name to bytes), in order. */
fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        for ((name, data) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

fun sha1Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
