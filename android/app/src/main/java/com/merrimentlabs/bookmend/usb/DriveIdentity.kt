package com.merrimentlabs.bookmend.usb

import android.hardware.usb.UsbDevice

/**
 * What makes a drive the one the person held for, captured at the hold: its
 * vendor and product ids, its serial number when the platform gives one, the
 * capacity the drive step read, and the device path Android gave it.
 */
data class DriveIdentity(
    val path: String,
    val vendorId: Int,
    val productId: Int,
    val serial: String?,
    val capacityBytes: Long?,
) {
    /**
     * Tells this drive's results from another's, without naming it anywhere it is stored or posted.
     * The same for the same drive plugged in again, if it has a serial number; without one the path
     * counts instead, since two drives of one model would look alike. (Two that report the same
     * serial still do.)
     */
    val code: String get() = Integer.toHexString(listOf(vendorId, productId, serial ?: path).hashCode())
}

/** The device at a path now, as the platform reports it. */
class DeviceNow(val device: UsbDevice, val vendorId: Int, val productId: Int, val serial: String?)

/**
 * The one rule for whether the device now at a path is still the drive the
 * person confirmed. Every open of a drive for writing or erasing goes through
 * it ([UsbFlasher]): the first write, Try again, the reset erase and Erase a
 * USB drive. A path alone proves nothing: after an unplug, Android can give
 * the same path to another drive.
 */
object ConfirmedDrive {

    /** Why an open is refused. */
    enum class Refusal {
        /** Nothing is at the path, or the drive was unplugged since the hold. */
        UNPLUGGED,

        /** Something else is at the path: another vendor, product, serial or size. */
        DIFFERENT_DRIVE,
    }

    /**
     * Compares the device at the held path with what was held, before it is
     * opened. After any unplug of the held drive since the hold
     * ([unpluggedSince]) nothing is opened, whatever it reports: two drives can
     * share a serial, and the same drive plugged back in needs a new hold
     * anyway. Otherwise vendor and product must match, and the serial too:
     * the same one, or none then and none now.
     */
    fun check(held: DriveIdentity, now: DeviceNow?, unpluggedSince: Boolean): Refusal? = when {
        now == null || unpluggedSince -> Refusal.UNPLUGGED
        now.vendorId != held.vendorId || now.productId != held.productId -> Refusal.DIFFERENT_DRIVE
        held.serial != null -> if (now.serial == held.serial) null else Refusal.DIFFERENT_DRIVE
        now.serial != null -> Refusal.DIFFERENT_DRIVE
        else -> null
    }

    /**
     * After the claim, the size the drive reports must be the size held. With
     * no serial the size is part of what tells the drive apart, so a size it
     * won't report is refused too; with a serial, an unreadable size is let
     * through (the engine still checks the image fits).
     */
    fun sizeMatches(held: DriveIdentity, nowBytes: Long?): Boolean = when {
        held.capacityBytes == null -> true
        nowBytes == null -> held.serial != null
        else -> nowBytes == held.capacityBytes
    }
}
