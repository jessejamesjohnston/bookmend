package com.merrimentlabs.bookmend.usb

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

/** The provider gave no stream for a picked file (ContentResolver.openInputStream returned null). */
class PickedFileUnopenedException : IOException("the provider gave no stream")

/** Finding the picked file's size or opening it failed: nothing was read, so nothing was written. */
class PickedFileOpenException(cause: Throwable) : IOException("the picked file couldn't be opened", cause)

/** Reading the picked file failed after it opened: the drive may hold part of it. */
class PickedFileReadException(cause: Throwable) : IOException("the picked file couldn't be read", cause)

/**
 * A picked file, opened and read on a thread of its own, and handed to the flash one chunk at a time.
 *
 * A file from a cloud provider can block a read for as long as the provider waits on the network:
 * Android lets a provider answer with a pipe it fills as it downloads, and expects it to block while
 * it downloads (DocumentsProvider.openDocument). Android documents nothing about closing such a
 * stream while another thread reads it, so nothing here does. One thread, the reader, finds the
 * size, opens the stream, reads it and closes it. A stop ([interrupt]) touches no stream: it only
 * wakes the flash, whose next read throws [DownloadStoppedException], and the erase goes ahead. The
 * reader is left to finish the read it is in; when that returns it sees it's no longer wanted and
 * closes the stream itself. [close] from the flash only says so.
 *
 * @param sizeOf The file's length, or 0 when unknown; read on the reader thread, since asking a
 *   provider can also wait on the network.
 * @param open The provider's stream, or null when it gives none.
 */
class PickedFileStream(
    private val sizeOf: () -> Long,
    private val open: () -> InputStream?,
    private val chunkBytes: Int = CHUNK_BYTES,
) : InputStream(), Interruptible {

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val space = lock.newCondition()

    // All guarded by lock. One chunk waits at most: the reader never runs far ahead of the drive.
    private var size: Long? = null
    private var waiting: ByteArray? = null
    private var waitingLength = 0
    private var current: ByteArray? = null
    private var currentLength = 0
    private var position = 0
    private var ended = false
    private var failure: Throwable? = null
    private var stopped = false
    private var closed = false

    private val reader = thread(name = "bookmend-picked-file", isDaemon = true, start = false) { pump() }.apply {
        // Whatever the reader meets after the flash has moved on, it never ends the app.
        uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, e -> Log.e(TAG, "The picked file's reader failed", e) }
    }

    /** Starts the reader. */
    fun start(): PickedFileStream = apply { reader.start() }

    /**
     * Waits until the file is open and returns its length (0 when unknown).
     *
     * @throws DownloadStoppedException when a stop arrives first.
     * @throws PickedFileUnopenedException when the provider gave no stream.
     * @throws PickedFileOpenException when finding the size or opening the file failed.
     */
    fun awaitOpened(): Long {
        lock.lock()
        try {
            while (true) {
                if (stopped) throw DownloadStoppedException()
                size?.let { return it }
                failure?.let { throw it }
                changed.await()
            }
        } finally {
            lock.unlock()
        }
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        lock.lock()
        try {
            while (true) {
                if (stopped) throw DownloadStoppedException()
                if (closed) throw IOException("closed")
                val chunk = current
                if (chunk != null && position < currentLength) {
                    val n = minOf(len, currentLength - position)
                    System.arraycopy(chunk, position, b, off, n)
                    position += n
                    return n
                }
                val next = waiting
                if (next != null) {
                    current = next
                    currentLength = waitingLength
                    position = 0
                    waiting = null
                    space.signalAll()
                    continue
                }
                // Every byte read before a failure or the end is handed over first.
                failure?.let { throw it }
                if (ended) return -1
                changed.await()
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * A stop: the waiting read throws, and nothing waits on the provider. It also frees a reader
     * waiting for room, since a stop can land before the flash holds the stream and so before
     * anything would call [close]. Safe from any thread.
     */
    override fun interrupt() {
        lock.withLock {
            stopped = true
            changed.signalAll()
            space.signalAll()
        }
    }

    /** No longer wanted. The reader closes the provider's stream when its read returns. */
    override fun close() {
        lock.withLock {
            closed = true
            waiting = null
            current = null
            space.signalAll()
            changed.signalAll()
        }
    }

    private fun wanted(): Boolean = lock.withLock { !closed && !stopped }

    // The reader thread: the only one that touches the provider's stream.
    private fun pump() {
        var source: InputStream? = null
        var opened = false
        try {
            val length = sizeOf()
            source = open() ?: throw PickedFileUnopenedException()
            opened = true
            lock.withLock {
                size = length
                changed.signalAll()
            }
            while (wanted()) {
                val buffer = ByteArray(chunkBytes)
                val n = source.read(buffer)
                lock.withLock {
                    while (waiting != null && !closed && !stopped) space.await()
                    if (closed || stopped) return
                    when {
                        n < 0 -> ended = true
                        n > 0 -> {
                            waiting = buffer
                            waitingLength = n
                        }
                    }
                    changed.signalAll()
                }
                if (n < 0) return
            }
        } catch (e: Throwable) {
            // Every failure reaches the flash, an Error (out of memory, a provider's bug) included:
            // otherwise the flash would wait for bytes that never come, with the drive claimed.
            // It arrives as an IOException that says whether the file had opened.
            val reported = when {
                e is PickedFileUnopenedException -> e
                !opened -> PickedFileOpenException(e)
                else -> PickedFileReadException(e)
            }
            lock.withLock {
                if (!closed && !stopped) failure = reported
                changed.signalAll()
            }
            if (e !is PickedFileUnopenedException) Log.w(TAG, "Reading the picked file failed", e)
        } finally {
            try {
                source?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Closing the picked file failed", e)
            }
        }
    }

    private companion object {
        const val TAG = "PickedFile"
        const val CHUNK_BYTES = 256 * 1024
    }
}
