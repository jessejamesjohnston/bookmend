package com.merrimentlabs.bookmend.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a drive turned out to be, as the drive screen shows it. */
sealed interface DriveSize {
    data class Known(val bytes: Long) : DriveSize
    /** Claimed, but it wouldn't report a size. Flashing can still try. */
    data object Unknown : DriveSize
    /** Couldn't be opened; [message] says why, in plain words. */
    data class Unusable(val message: String) : DriveSize
    /**
     * Not read, on purpose: a drive with a UAS setting is left to the system until the person
     * selects it, as reading it may take it from the system and needs a port reset.
     */
    data object AwaitingSelection : DriveSize
}

/**
 * Answers "is this a USB storage drive, and how big is it?" over the same
 * claim and SCSI path the flash uses, so a drive that passes here is one the
 * flash can open. Needs USB permission for [capacity].
 */
class DriveInspector(
    private val drives: DriveConnector,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Said of a drive whose sectors aren't 512 bytes: no recovery image can start from it. */
    private val sectorSizeMessage: String,
    /** Whether a device offers a USB Attached SCSI setting; only such a drive waits for a selection. */
    private val offersUas: (UsbDevice) -> Boolean = ::offersUasSetting,
) {
    /** [selected]: the person selected the drive, so its port may be reset ([DriveConnector.connectSelected]). */
    suspend fun capacity(device: UsbDevice, selected: Boolean = false): DriveSize = withContext(io) {
        // Plug-in, or a return with "Always allow": a UAS drive isn't opened until it is selected.
        if (!selected && offersUas(device)) return@withContext DriveSize.AwaitingSelection
        when (val claim = if (selected) drives.connectSelected(device) else drives.connect(device)) {
            is Claim.Failed -> DriveSize.Unusable(claim.message)
            is Claim.Refused -> DriveSize.Unusable(claim.message)
            is Claim.Ok -> try {
                val capacity = claim.bot.readCapacity()
                val bytes = capacity?.bytes
                when {
                    // A size no drive has is no size: no sheet opens with it.
                    capacity == null || bytes == null -> DriveSize.Unknown
                    // Shown at the drive step, so no sheet is ever offered for a drive no image can start from.
                    !capacity.fitsRecoveryImages -> DriveSize.Unusable(sectorSizeMessage)
                    else -> DriveSize.Known(bytes)
                }
            } finally {
                claim.release()
            }
        }
    }

    companion object {
        /** True when the device has a USB mass-storage interface (a drive, card reader or hub port). */
        fun isStorage(device: UsbDevice): Boolean =
            isStorage((0 until device.interfaceCount).map { device.getInterface(it).interfaceClass })

        fun isStorage(interfaceClasses: List<Int>): Boolean = UsbConstants.USB_CLASS_MASS_STORAGE in interfaceClasses
    }
}

/**
 * Whether [device]'s Bulk-Only interface also offers a USB Attached SCSI setting. A device whose
 * descriptors can't be read is taken as offering none, so it keeps the path every drive had.
 */
@com.merrimentlabs.bookmend.util.CoverageExempt("Reads a physical device's descriptors; the decision is uasAlternate's, tested.")
@Suppress("TooGenericExceptionCaught") // A device object with no configuration throws a runtime error here.
internal fun offersUasSetting(device: UsbDevice): Boolean = try {
    val interfaces = (0 until device.interfaceCount).map(device::getInterface)
    bulkOnlyPipes(interfaces)?.let { uasAlternate(interfaces, it.usbInterface) } != null
} catch (e: RuntimeException) {
    false
}
