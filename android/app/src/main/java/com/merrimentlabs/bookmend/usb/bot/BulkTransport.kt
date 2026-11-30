package com.merrimentlabs.bookmend.usb.bot

import com.merrimentlabs.bookmend.util.CoverageExempt
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.util.Log

/**
 * The two bulk pipes of a USB mass-storage interface. [BotDevice] speaks SCSI
 * over this, so tests can stand a simulated drive behind it and exercise the
 * real command framing.
 *
 * Both calls follow [UsbDeviceConnection.bulkTransfer]: they return the number
 * of bytes moved, or a negative number on failure.
 */
interface BulkTransport {
    fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int
    fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int

    /**
     * Bulk-Only reset recovery (the class's reset request, then clearing a halt on both pipes):
     * afterwards the drive and the pipes start from a clean state, with nothing left in them.
     * False when it couldn't be done, or this transport can't do it.
     */
    fun resetRecovery(): Boolean = false
}

/** The control requests reset recovery needs, so the sequence can be tested against a simulated drive. */
interface ControlPipe {
    /** A control transfer with no data stage; the number of bytes moved, or negative on failure. */
    fun control(requestType: Int, request: Int, value: Int, index: Int): Int

    /** Selects the interface again: the host side of its pipes starts from the beginning. */
    fun selectInterfaceAgain(): Boolean
}

/**
 * The Bulk-Only Transport's reset recovery, in its order: the class's Bulk-Only Mass Storage
 * Reset request to the interface, then CLEAR_FEATURE(ENDPOINT_HALT) on the IN and the OUT
 * endpoint, which reset the drive's side of both pipes. Then the interface is selected again,
 * which makes Android reset the phone's side (its data toggles): a raw control request reaches
 * only the drive, and the two sides could otherwise disagree and drop the next packet. True only
 * when every step went through.
 */
fun bulkOnlyResetRecovery(
    pipe: ControlPipe,
    interfaceNumber: Int,
    inAddress: Int,
    outAddress: Int,
    log: (String) -> Unit = {},
): Boolean {
    val reset = pipe.control(CLASS_TO_INTERFACE, BULK_ONLY_RESET, 0, interfaceNumber)
    log("Recovery: Bulk-Only reset request: ${result(reset)}")
    val clearIn = pipe.control(STANDARD_TO_ENDPOINT, CLEAR_FEATURE, ENDPOINT_HALT, inAddress)
    log("Recovery: clear halt on the in endpoint: ${result(clearIn)}")
    val clearOut = pipe.control(STANDARD_TO_ENDPOINT, CLEAR_FEATURE, ENDPOINT_HALT, outAddress)
    log("Recovery: clear halt on the out endpoint: ${result(clearOut)}")
    val hostSide = pipe.selectInterfaceAgain()
    log("Recovery: interface selected again: ${if (hostSide) "ok" else "failed"}")
    return reset >= 0 && clearIn >= 0 && clearOut >= 0 && hostSide
}

/** A control transfer's result for the log: "ok", or the negative result Android gave. */
private fun result(moved: Int): String = if (moved >= 0) "ok" else "failed ($moved)"

private const val CLASS_TO_INTERFACE = 0x21
private const val BULK_ONLY_RESET = 0xFF
private const val STANDARD_TO_ENDPOINT = 0x02
private const val CLEAR_FEATURE = 0x01
private const val ENDPOINT_HALT = 0

/** The real pipes. Deliberately a passthrough: everything above it is testable. */
@CoverageExempt("Calls UsbDeviceConnection.bulkTransfer on a physical drive.")
class UsbBulkTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val endpointIn: UsbEndpoint,
    private val endpointOut: UsbEndpoint
) : BulkTransport, ControlPipe {
    override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
        connection.bulkTransfer(endpointOut, buffer, length, timeoutMs)

    override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int): Int =
        connection.bulkTransfer(endpointIn, buffer, length, timeoutMs)

    override fun resetRecovery(): Boolean =
        bulkOnlyResetRecovery(this, usbInterface.id, endpointIn.address, endpointOut.address) { Log.i(TAG, it) }

    override fun control(requestType: Int, request: Int, value: Int, index: Int): Int =
        connection.controlTransfer(requestType, request, value, index, null, 0, CONTROL_TIMEOUT_MS)

    override fun selectInterfaceAgain(): Boolean = connection.setInterface(usbInterface)

    private companion object {
        const val CONTROL_TIMEOUT_MS = 5_000
        const val TAG = "BotTransport"
    }
}
