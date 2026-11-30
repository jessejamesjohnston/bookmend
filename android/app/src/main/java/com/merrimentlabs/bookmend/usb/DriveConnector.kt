package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.bot.OpenFailure
import com.merrimentlabs.bookmend.usb.bot.FirstContactStep
import com.merrimentlabs.bookmend.usb.bot.NoAnswer
import com.merrimentlabs.bookmend.usb.bot.OpenSteps
import com.merrimentlabs.bookmend.usb.bot.firstContactPlan
import com.merrimentlabs.bookmend.usb.bot.firstContactSteps
import com.merrimentlabs.bookmend.usb.bot.noAnswer
import com.merrimentlabs.bookmend.usb.bot.PortResetSteps
import com.merrimentlabs.bookmend.usb.bot.portReset
import com.merrimentlabs.bookmend.usb.bot.Preparation
import com.merrimentlabs.bookmend.usb.bot.UsbBulkTransport
import com.merrimentlabs.bookmend.usb.bot.firstContact
import com.merrimentlabs.bookmend.usb.bot.openBulkOnly
import com.merrimentlabs.bookmend.util.CoverageExempt
import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.system.OsConstants
import android.util.Log

/** A claimed drive, or the user-facing reason it couldn't be claimed. */
sealed interface Claim {
    /** [release] gives the interface back and closes the connection. */
    class Ok(val bot: BotDevice, val release: () -> Unit) : Claim

    class Failed(val message: String) : Claim

    /**
     * Not opened: the device at the path isn't the drive the person held for,
     * or it was unplugged since ([ConfirmedDrive]). Only a new hold goes on.
     */
    class Refused(val message: String, val why: EraseFailure = EraseFailure.DIFFERENT_DRIVE) : Claim
}

/** Opens a USB device as mass storage. Tests substitute a simulated drive. */
fun interface DriveConnector {
    /** Opens [device] for a size read the app starts on its own: no port reset is ever made. */
    fun connect(device: UsbDevice): Claim

    /**
     * Opens [device], the drive the person selected: a tap on its card, or the write or erase open
     * of the drive they confirmed. Only this open may reset the drive's port ([firstContactPlan]).
     */
    fun connectSelected(device: UsbDevice): Claim = connect(device)

    /**
     * The device at [path] now, for [ConfirmedDrive] to compare with the held
     * drive. A simulated drive is always still the one held ([held]);
     * [UsbDriveConnector] asks Android.
     */
    fun deviceAt(path: String, held: UsbDevice): DeviceNow? = DeviceNow(held, held.vendorId, held.productId, serialOf(held))
}

/**
 * A device's serial number, or null when it has none or Android won't say:
 * reading it needs the access the person granted, and throws without it.
 */
@Suppress("TooGenericExceptionCaught") // The platform throws SecurityException, and on some builds a runtime error, for an unreadable serial.
internal fun serialOf(device: UsbDevice): String? = try {
    device.serialNumber?.takeIf { it.isNotBlank() }
} catch (e: RuntimeException) {
    null
}

@CoverageExempt("Opens and claims a physical USB device; needs a real USB stack.")
class UsbDriveConnector(
    private val usbManager: UsbManager,
    private val context: Context
) : DriveConnector {

    private companion object {
        const val TAG = "BotTransport"
    }

    /** The device Android has at [path] now, whatever [held] was. */
    override fun deviceAt(path: String, held: UsbDevice): DeviceNow? =
        usbManager.deviceList[path]?.let { DeviceNow(it, it.vendorId, it.productId, serialOf(it)) }

    /**
     * Opens [device] and claims the interface [bulkOnlyPipes] picks, taking it from the system's
     * own storage driver if that holds it, in [openBulkOnly]'s order. Every step and its result is
     * logged at INFO under [TAG], with no drive detail. Every failure closes what was opened and
     * says why in words for the screen. The claim is kept until [Claim.Ok.release].
     */
    override fun connect(device: UsbDevice): Claim = open(device, selected = false)

    override fun connectSelected(device: UsbDevice): Claim = open(device, selected = true)

    private fun open(device: UsbDevice, selected: Boolean): Claim {
        val interfaces = (0 until device.interfaceCount).map(device::getInterface)
        Log.i(TAG, "Open: interfaces " + interfaces.joinToString { "${it.id}/${it.alternateSetting} class ${it.interfaceClass}/${it.interfaceSubclass}/${it.interfaceProtocol}" })
        val connection = usbManager.openDevice(device)
            ?: return Claim.Failed(context.getString(R.string.error_usb_permission)).also { Log.e(TAG, "Open: Android didn't open the device") }
        val pipes = bulkOnlyPipes(interfaces)
        if (pipes == null) {
            Log.e(TAG, "Open: no Bulk-Only mass-storage interface with a bulk pipe each way")
            connection.close()
            return Claim.Failed(context.getString(R.string.error_not_mass_storage))
        }
        Log.i(TAG, "Open: using interface ${pipes.usbInterface.id} alternate ${pipes.usbInterface.alternateSetting}, " +
            "in 0x${pipes.inward.address.toString(16)} (max packet ${pipes.inward.maxPacketSize}), " +
            "out 0x${pipes.outward.address.toString(16)} (max packet ${pipes.outward.maxPacketSize})")
        val onlySetting = interfaces.count { it.id == pipes.usbInterface.id } == 1
        val failure = openBulkOnly(UsbOpenSteps(connection, pipes.usbInterface), pipes.usbInterface.alternateSetting, onlySetting) { Log.i(TAG, it) }
        if (failure != null) {
            if (failure == OpenFailure.ALTERNATE) Log.i(TAG, "Close: interface released: ${connection.releaseInterface(pipes.usbInterface)}")
            connection.close()
            // Only a refused claim may be another app; a drive that refused its setting didn't answer as asked.
            return Claim.Failed(context.getString(if (failure == OpenFailure.CLAIM) R.string.error_claim_interface else R.string.error_drive_no_answer))
        }
        val release = {
            Log.i(TAG, "Close: interface released: ${connection.releaseInterface(pipes.usbInterface)}")
            connection.close()
        }
        val transport = UsbBulkTransport(connection, pipes.usbInterface, pipes.inward, pipes.outward)
        val bot = BotDevice(transport, info = { Log.i(TAG, it) })
        val uas = uasAlternate(interfaces, pipes.usbInterface) != null
        // The first command is READ CAPACITY, every connection's first. A selected drive with a UAS
        // setting is reset first: on the HP Googlebook such a drive's bridge stayed in its UAS state
        // after the system let go, and only a port reset brought it back. The plan says when one is
        // made, and only ever on the drive the person selected.
        val plan = firstContactPlan(uas, selected, Usbfs.available)
        Log.i(TAG, "First contact: plan ${plan.name.lowercase()}")
        val preparations = firstContactSteps(plan).map { step ->
            when (step) {
                // A drive just reset may take longer than usual to answer its first command.
                FirstContactStep.PORT_RESET -> Preparation(step.label, readTimeoutMs = AFTER_RESET_TIMEOUT_MS) {
                    portReset(UsbPortResetSteps(connection, pipes.usbInterface, transport), { Log.i(TAG, it) }, OsConstants::errnoName)
                }
                FirstContactStep.PLAIN -> Preparation(step.label) { true }
                FirstContactStep.BULK_ONLY_RESET -> Preparation(step.label, run = transport::resetRecovery)
            }
        }
        val size = firstContact(bot, preparations, Thread::sleep) { Log.i(TAG, it) }
        if (size == null && !bot.answeredAny) {
            release()
            val words = when (noAnswer(uas, plan)) {
                NoAnswer.UAS_SILENT_AFTER_RESET -> R.string.error_drive_uas_held
                NoAnswer.SILENT -> R.string.error_drive_no_answer
            }
            return Claim.Failed(context.getString(words))
        }
        return Claim.Ok(bot, release)
    }
}

/** [PortResetSteps] on a real connection, through [Usbfs] on the connection's own descriptor. */
@CoverageExempt("Resets a physical device's port.")
private class UsbPortResetSteps(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val transport: UsbBulkTransport,
) : PortResetSteps {
    override fun release(): Int = Usbfs.releaseInterface(connection.fileDescriptor, usbInterface.id)
    override fun reset(): Int = Usbfs.resetDevice(connection.fileDescriptor)
    override fun claim(): Int = Usbfs.claimInterface(connection.fileDescriptor, usbInterface.id)
    override fun forceClaim(): Boolean = connection.claimInterface(usbInterface, true)
    override fun selectAlternate(): Boolean = connection.setInterface(usbInterface)
    override fun recover(): Boolean = transport.resetRecovery()
}

/**
 * The USB Attached SCSI alternate setting of [bulkOnly]'s interface, if the drive has one: the
 * setting the system's own driver uses when it can. Its presence is how the app tells a drive
 * the system may have been running in that mode, since Android says nothing about which driver
 * had it.
 */
internal fun uasAlternate(interfaces: List<UsbInterface>, bulkOnly: UsbInterface): UsbInterface? = interfaces.firstOrNull {
    it.id == bulkOnly.id && it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && it.interfaceProtocol == USB_ATTACHED_SCSI
}

/** The mass-storage class's interface protocol code for USB Attached SCSI. */
private const val USB_ATTACHED_SCSI = 0x62

/** [OpenSteps] on a real connection. */
@CoverageExempt("Sends USB requests to a physical device.")
private class UsbOpenSteps(private val connection: UsbDeviceConnection, private val usbInterface: UsbInterface) : OpenSteps {
    override fun claim(): Boolean = connection.claimInterface(usbInterface, true)

    override fun currentAlternate(): Int? = oneByte(STANDARD_FROM_INTERFACE, GET_INTERFACE)

    override fun selectAlternate(): Boolean = connection.setInterface(usbInterface)

    override fun maxLun(): Int? = oneByte(CLASS_FROM_INTERFACE, GET_MAX_LUN)

    private fun oneByte(requestType: Int, request: Int): Int? {
        val answer = ByteArray(1)
        val moved = connection.controlTransfer(requestType, request, 0, usbInterface.id, answer, 1, CONTROL_TIMEOUT_MS)
        return if (moved == 1) answer[0].toInt() and 0xff else null
    }

    private companion object {
        const val STANDARD_FROM_INTERFACE = 0x81
        const val GET_INTERFACE = 0x0A
        const val CLASS_FROM_INTERFACE = 0xA1
        const val GET_MAX_LUN = 0xFE
        const val CONTROL_TIMEOUT_MS = 2_000
    }
}

/** A mass-storage interface and its two bulk pipes. */
internal class BulkOnlyPipes(val usbInterface: UsbInterface, val inward: UsbEndpoint, val outward: UsbEndpoint)

/**
 * The interface a drive is spoken to through: the first mass-storage interface that uses
 * Bulk-Only Transport (protocol 0x50, the one [BotDevice] speaks) and has a bulk endpoint in each
 * direction. Other mass-storage interfaces, such as a UAS alternate or an old CBI one, are passed
 * over, as are interrupt endpoints. Null when there is none.
 */
internal fun bulkOnlyPipes(interfaces: List<UsbInterface>): BulkOnlyPipes? = interfaces.asSequence()
    .filter { it.interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE && it.interfaceProtocol == BULK_ONLY_TRANSPORT }
    .mapNotNull { candidate ->
        val bulk = (0 until candidate.endpointCount).map(candidate::getEndpoint).filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
        val inward = bulk.firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
        val outward = bulk.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT }
        if (inward != null && outward != null) BulkOnlyPipes(candidate, inward, outward) else null
    }
    .firstOrNull()

/** The mass-storage class's interface protocol code for Bulk-Only Transport. */
private const val BULK_ONLY_TRANSPORT = 0x50

/** How long each transfer of a drive's first command may wait after a port reset, for a drive slow to come back. */
private const val AFTER_RESET_TIMEOUT_MS = 10_000
