package com.merrimentlabs.bookmend.usb.bot

/**
 * The steps of a port reset the app makes while keeping the drive, one call each, so the order and
 * every failure branch can be tested. The usbfs results are 0 or the errno the kernel gave.
 */
interface PortResetSteps {
    /** Lets go of the interface without handing it back to the system's driver (USBDEVFS_RELEASEINTERFACE). */
    fun release(): Int

    /** Resets the drive's port (USBDEVFS_RESET): the drive starts over in its default state. */
    fun reset(): Int

    /** Claims the interface again (USBDEVFS_CLAIMINTERFACE). */
    fun claim(): Int

    /**
     * Claims the interface through Android ([android.hardware.usb.UsbDeviceConnection.claimInterface]
     * with force), whose release at the session's end reconnects the system's driver.
     */
    fun forceClaim(): Boolean

    /** Selects the Bulk-Only alternate setting. */
    fun selectAlternate(): Boolean

    /** Bulk-Only reset recovery on the fresh pipes. */
    fun recover(): Boolean
}

/**
 * A port reset that leaves the drive with the app, for a drive whose bridge won't serve Bulk-Only
 * after the system ran it over USB Attached SCSI.
 *
 * Linux unbinds usbfs from the interfaces it holds when a device is reset, then probes them again,
 * which would hand the interface back to the system's driver. So, as libusb does, the interface is
 * first released by the app itself: with no driver bound, the reset probes nothing. Android's own
 * release can't be used for this, as it also reconnects the system's driver.
 *
 * In order, each step logged with its result:
 * 1. Release. If it failed, the app still holds the interface and nothing else is tried.
 * 2. Reset.
 * 3. Claim again, whatever the reset did, so the interface is never left with no one holding it:
 *    the usbfs claim, or if that fails Android's own claim, whose close reconnects the system's
 *    driver. An error anywhere after the release takes the interface back the same way. Only the
 *    app dying between the release and the claim (about a tenth of a second) can leave the drive
 *    with no driver until it is plugged in again.
 * 4. Select the Bulk-Only setting, then reset recovery.
 *
 * True when every step went through. The caller then asks READ CAPACITY again; a write still needs
 * the drive's identity checked again after this open, which [UsbFlasher]'s open does.
 *
 * @param errnoName The name of an errno, for the log.
 */
@Suppress("TooGenericExceptionCaught") // Any failure mid-sequence must still end with the interface held or handed back.
fun portReset(steps: PortResetSteps, log: (String) -> Unit, errnoName: (Int) -> String = { "errno $it" }): Boolean {
    fun result(code: Int) = if (code == 0) "ok" else "failed (${errnoName(code)})"
    var released = false
    // Takes the interface back after the release: the usbfs claim, or else Android's own, whose
    // close reconnects the system's driver. Neither may throw out of here.
    fun takeBack(): Boolean {
        val claimed = runCatching { steps.claim() }.getOrElse { -1 }
        log("Port reset: claim the interface again: ${result(claimed)}")
        if (claimed == 0) return true
        val forced = runCatching { steps.forceClaim() }.getOrDefault(false)
        log("Port reset: claim through Android instead: ${if (forced) "ok" else "failed"}")
        if (!forced) log("Port reset: the interface is held by no one here; the system's driver or nothing has it until the drive is plugged in again")
        return forced
    }
    return try {
        val release = steps.release()
        log("Port reset: release the interface, the system's driver left off: ${result(release)}")
        // A refused release leaves the interface with the app, as it was.
        if (release != 0) return false
        released = true
        val reset = steps.reset()
        log("Port reset: reset the port: ${result(reset)}")
        val held = takeBack()
        released = false
        if (reset != 0 || !held) return false
        val selected = steps.selectAlternate()
        log("Port reset: select the Bulk-Only setting: ${if (selected) "ok" else "failed"}")
        if (!selected) return false
        steps.recover().also { log("Port reset: Bulk-Only reset recovery: ${if (it) "done" else "failed"}") }
    } catch (e: RuntimeException) {
        log("Port reset: stopped by an error (${e.javaClass.simpleName})")
        if (released) takeBack()
        false
    }
}
