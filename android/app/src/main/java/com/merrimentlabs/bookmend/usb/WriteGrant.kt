package com.merrimentlabs.bookmend.usb

import android.hardware.usb.UsbDevice

/**
 * The person's permission to erase and write one drive, made at the moment
 * they finish the hold on the drive step, or answer its confirmation dialog
 * when an accessibility service changes how touch works. Every write and
 * erase takes one.
 *
 * It names the drive by what it is ([identity]), not only by its path, and
 * notes how often that path had been unplugged at the hold, so an unplug
 * since then retires it ([wasUnplugged]). Every open checks the device now at
 * the path against it ([ConfirmedDrive]).
 *
 * It lives only in memory. It is deliberately neither Parcelable nor
 * Serializable, so saved state cannot hold it (SavedStateHandle refuses it)
 * and a process Android starts again has none: a screen rebuilt after the app
 * was closed in the background asks for a new hold instead of writing.
 */
class WriteGrant internal constructor(
    val device: UsbDevice,
    val identity: DriveIdentity,
    private val unplugMark: Int,
) {
    /** A grant for [device] as it is, with no serial or size known: what tests and a drive with neither have. */
    internal constructor(device: UsbDevice) : this(
        device,
        DriveIdentity(device.deviceName.orEmpty(), device.vendorId, device.productId, serial = null, capacityBytes = null),
        UsbDetachLog.mark(device.deviceName.orEmpty())
    )

    /** True once the held drive's path has been unplugged since the hold. */
    fun wasUnplugged(): Boolean = UsbDetachLog.mark(identity.path) != unplugMark

    companion object {
        /**
         * The grant the drive step's finished hold makes: [device] as the hold
         * saw it, with the size it read. The serial needs the access Android
         * granted for the size check; without it, none is recorded.
         */
        fun atHold(device: UsbDevice, capacityBytes: Long?): WriteGrant {
            val identity = DriveIdentity(device.deviceName, device.vendorId, device.productId, serialOf(device), capacityBytes)
            return WriteGrant(device, identity, UsbDetachLog.mark(device.deviceName))
        }
    }
}
