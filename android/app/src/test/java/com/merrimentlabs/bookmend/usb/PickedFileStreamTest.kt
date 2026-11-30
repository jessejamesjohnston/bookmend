package com.merrimentlabs.bookmend.usb

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A picked file read on its own thread: every byte in order, failures in place, and stops that never wait. */
@RunWith(RobolectricTestRunner::class)
class PickedFileStreamTest {

    // A regression in the hand-off between threads hangs rather than fails; this makes it fail.
    @get:org.junit.Rule val timeout: org.junit.rules.Timeout = org.junit.rules.Timeout(30, java.util.concurrent.TimeUnit.SECONDS)

    private val bytes = ByteArray(1_000_000) { (it * 31 + 7).toByte() }

    private fun picked(source: InputStream, size: Long = bytes.size.toLong(), chunk: Int = 4_096) =
        PickedFileStream(sizeOf = { size }, open = { source }, chunkBytes = chunk).start()

    @Test
    fun everyByteArrivesInOrderAndThenTheEnd() {
        val stream = picked(ByteArrayInputStream(bytes))
        assertEquals(bytes.size.toLong(), stream.awaitOpened())
        val first = stream.read()
        assertEquals(bytes[0].toInt() and 0xFF, first)
        val rest = stream.readBytes()
        assertArrayEquals(bytes.copyOfRange(1, bytes.size), rest)
        assertEquals(-1, stream.read())
        assertEquals(0, stream.read(ByteArray(4), 0, 0))
    }

    @Test
    fun aFailureComesAfterTheBytesReadBeforeIt() {
        val failed = CountDownLatch(1)
        val broken = object : InputStream() {
            var served = false
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served) { failed.countDown(); throw IOException("the provider gave up") }
                served = true
                bytes.copyInto(b, off, 0, 1_000)
                return 1_000
            }
        }
        val stream = picked(broken)
        stream.awaitOpened()
        // The reader has already failed: the bytes it read before still come first.
        assertTrue(failed.await(5, TimeUnit.SECONDS))
        Thread.sleep(50)
        assertEquals(1_000, stream.read(ByteArray(4_096)))
        try {
            stream.read(ByteArray(4_096))
            fail("the provider's failure reaches the flash")
        } catch (e: PickedFileReadException) {
            assertEquals("the provider gave up", e.cause?.message)
        }
    }

    @Test
    fun aStopEndsAWaitingOpenAtOnce() {
        val release = CountDownLatch(1)
        val stream = PickedFileStream(sizeOf = { release.await(10, TimeUnit.SECONDS); 0L }, open = { ByteArrayInputStream(bytes) }).start()
        Thread { Thread.sleep(100); stream.interrupt() }.start()
        val started = System.currentTimeMillis()
        try {
            stream.awaitOpened()
            fail("a stop ends the open")
        } catch (e: DownloadStoppedException) {
            assertTrue(System.currentTimeMillis() - started < 5_000)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aStopAfterTheEndStillReadsAsAStop() {
        val stream = picked(ByteArrayInputStream(ByteArray(0)))
        stream.awaitOpened()
        stream.interrupt()
        stream.interrupt()
        try {
            stream.read(ByteArray(8))
            fail("a stopped read never looks like the end of the file")
        } catch (_: DownloadStoppedException) {
        }
    }

    @Test
    fun aProviderThatGivesNoStreamIsSaidPlainly() {
        val stream = PickedFileStream(sizeOf = { 0L }, open = { null }).start()
        try {
            stream.awaitOpened()
            fail("no stream")
        } catch (_: PickedFileUnopenedException) {
        }
    }

    @Test
    fun anOpenThatThrowsReachesTheFlashAsAnOpenFailure() {
        val refused = SecurityException("no access")
        val stream = PickedFileStream(sizeOf = { throw refused }, open = { ByteArrayInputStream(bytes) }).start()
        try {
            stream.awaitOpened()
            fail("the refusal reaches the flash")
        } catch (e: PickedFileOpenException) {
            assertSame(refused, e.cause)
        }
    }

    @Test
    fun closingWhileTheReaderWaitsForRoomLetsItCloseTheFileItself() {
        val closedBy = CountDownLatch(1)
        var closer: Thread? = null
        var reader: Thread? = null
        val source = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { reader = Thread.currentThread(); return super.read(b, off, len) }
            override fun close() { closer = Thread.currentThread(); closedBy.countDown() }
        }
        val stream = picked(source)
        stream.awaitOpened()
        assertEquals(10, stream.read(ByteArray(10)))
        // Two chunks are out (one being read, one waiting); the reader now waits for room.
        Thread.sleep(100)
        stream.close()
        assertTrue(closedBy.await(5, TimeUnit.SECONDS))
        assertSame("the reader closed its own stream", reader, closer)
        try {
            stream.read(ByteArray(10))
            fail("a closed stream reads no more")
        } catch (e: IOException) {
            assertEquals("closed", e.message)
        }
    }

    @Test
    fun aStopWhileTheReaderWaitsForRoomLetsItCloseTheFileEvenIfNobodyClosesTheStream() {
        // A stop can land before the flash holds the stream (during the open or the zip sniff), so
        // close() may never be called: the stop alone must free the reader and the provider's file.
        val closedBy = CountDownLatch(1)
        var closer: Thread? = null
        var reader: Thread? = null
        val source = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { reader = Thread.currentThread(); return super.read(b, off, len) }
            override fun close() { closer = Thread.currentThread(); closedBy.countDown() }
        }
        val stream = picked(source)
        stream.awaitOpened()
        // One chunk waits for the flash; the reader has read the next and now waits for room.
        Thread.sleep(100)
        stream.interrupt()
        assertTrue("the reader let go of the file", closedBy.await(5, TimeUnit.SECONDS))
        assertSame("the reader closed its own stream", reader, closer)
    }

    @Test
    fun aPickedFileFromTheResolverIsOpenedOnTheReaderThread() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uri = Uri.parse("content://files.test/thread.bin")
        var openedOn: Thread? = null
        shadowOf(context.contentResolver).registerInputStream(uri, object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { openedOn = openedOn ?: Thread.currentThread(); return super.read(b, off, len) }
        })
        val result = HttpAndContentSourceOpener(context).open(uri.toString()) {} as SourceResult.Ok
        assertArrayEquals(bytes, result.source.stream.use { it.readBytes() })
        assertTrue("read on its own thread", openedOn != Thread.currentThread())
        assertTrue("a stop can reach it", result.source.interruptible is PickedFileStream)
    }
}
