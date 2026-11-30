package com.merrimentlabs.bookmend.ui.screens

import com.merrimentlabs.bookmend.usb.DriveSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The drive step's size reads, one per drive at a time. A read that hasn't finished within
 * [limitMillis] is told as unread ([DriveSize.Unknown]); the read itself can't be stopped (it is
 * blocked in a USB transfer), so it runs on in [scope] and lets the drive go when it ends. A drive
 * selected again while its read is still running waits for that read rather than opening the drive
 * a second time, which the kernel would refuse, and the card would blame another app for. Used from
 * the main thread only.
 */
class SizeReader(private val scope: CoroutineScope, private val limitMillis: Long) {
    private val running = mutableMapOf<String, Deferred<DriveSize>>()

    /** The size of the drive [name], from a read already running for it, or else from [read]. */
    suspend fun size(name: String, read: suspend () -> DriveSize): DriveSize {
        val reading = running[name]?.takeIf { it.isActive } ?: scope.async { read() }.also { running[name] = it }
        return withTimeoutOrNull(limitMillis) { reading.await() } ?: DriveSize.Unknown
    }
}
