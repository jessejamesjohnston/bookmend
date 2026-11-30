package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.util.CoverageExempt
import android.util.Log

/**
 * The usbfs requests a port reset needs, issued on a connection's own descriptor
 * ([android.hardware.usb.UsbDeviceConnection.getFileDescriptor]) by `src/main/jni/usbfs.c`. Each
 * returns 0 or the kernel's errno. [available] is false when the library couldn't load; the reset
 * is then not tried.
 */
@CoverageExempt("Calls native code on a physical device's descriptor.")
object Usbfs {
    val available: Boolean = try {
        System.loadLibrary("bookmend_usbfs")
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w("BotTransport", "The usbfs library didn't load; a port reset can't be made", e)
        false
    }

    /** Releases interface [number] on the connection [fd]: no driver is reconnected. */
    fun releaseInterface(fd: Int, number: Int): Int = usbfsChecked(available, fd, number) { nativeRelease(fd, number) }

    /** Claims interface [number] on the connection [fd]. */
    fun claimInterface(fd: Int, number: Int): Int = usbfsChecked(available, fd, number) { nativeClaim(fd, number) }

    /** Resets the port of the device the connection [fd] has open: that device, and no other. */
    fun resetDevice(fd: Int): Int = usbfsChecked(available, fd, 0) { nativeReset(fd) }

    @JvmStatic private external fun nativeRelease(fd: Int, number: Int): Int

    @JvmStatic private external fun nativeClaim(fd: Int, number: Int): Int

    @JvmStatic private external fun nativeReset(fd: Int): Int
}

/**
 * Runs [call] only for a descriptor and an interface number the request can take: a negative
 * descriptor is EBADF, an interface number outside a byte (what USB allows) is EINVAL, and nothing
 * reaches the kernel. With the library not loaded it is EINVAL as well.
 */
internal fun usbfsChecked(available: Boolean, fd: Int, number: Int, call: () -> Int): Int = when {
    fd < 0 -> 9
    number !in 0..255 || !available -> 22
    else -> call()
}
