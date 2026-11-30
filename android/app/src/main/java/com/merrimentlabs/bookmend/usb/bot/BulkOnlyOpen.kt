package com.merrimentlabs.bookmend.usb.bot

/**
 * The USB steps that open a drive's Bulk-Only interface, one call each, so the order and what
 * each result means can be tested against a simulated drive. [UsbDriveConnector] runs them on a
 * real connection.
 */
interface OpenSteps {
    /** Claims the interface, detaching the system's own storage driver if it holds it. */
    fun claim(): Boolean

    /** The interface's current alternate setting as the drive reports it (GET_INTERFACE), or null when it won't say. */
    fun currentAlternate(): Int?

    /** Selects the Bulk-Only alternate setting (SET_INTERFACE). */
    fun selectAlternate(): Boolean

    /** The drive's highest logical unit (the class's Get Max LUN request), or null when it won't say. */
    fun maxLun(): Int?
}

/** Why a Bulk-Only interface couldn't be opened. */
enum class OpenFailure {
    /** Android wouldn't let the app claim the interface. */
    CLAIM,

    /** The Bulk-Only alternate setting couldn't be selected, or the drive reports another one after selecting it. */
    ALTERNATE,
}

/**
 * Opens a Bulk-Only interface in the order every step depends on, logging each step and its
 * result (no drive detail):
 * 1. Claim it. Android detaches the system's storage driver, which may have been using the drive
 *    over USB Attached SCSI on another alternate setting of the same interface.
 * 2. Select the Bulk-Only alternate setting, always, even when Android's interface object says
 *    alternate 0: the setting the drive is in is whatever the last driver left, and selecting it
 *    also starts both sides of its pipes from the beginning. A drive with only one setting
 *    ([onlySetting]) may refuse the request, as USB allows; that refusal is accepted, as such a
 *    drive worked before the select was always sent. A drive with several settings that refuses it
 *    is refused.
 * 3. Ask the drive which alternate setting it is in. A drive that answers another one is refused;
 *    one that won't answer (some stall this request) is accepted, as the select went through.
 * 4. Get Max LUN, which Linux, macOS and Windows all send before the first command. Only logged:
 *    a drive with one unit may stall it, as the class allows.
 *
 * Null when the interface is ready for commands.
 */
fun openBulkOnly(steps: OpenSteps, alternate: Int, onlySetting: Boolean, log: (String) -> Unit): OpenFailure? {
    val claimed = steps.claim()
    log("Open: claim with the system's driver detached: ${if (claimed) "ok" else "refused"}")
    if (!claimed) return OpenFailure.CLAIM
    log("Open: alternate setting before selecting: ${steps.currentAlternate()?.toString() ?: "not reported"}")
    val selected = steps.selectAlternate()
    when {
        selected -> log("Open: select alternate setting $alternate: ok")
        // USB lets a drive with one setting refuse the request; it can only be on that setting.
        onlySetting -> log("Open: select alternate setting $alternate: refused, which a drive with one setting may do")
        else -> {
            log("Open: select alternate setting $alternate: failed")
            return OpenFailure.ALTERNATE
        }
    }
    val now = steps.currentAlternate()
    log("Open: alternate setting after selecting: ${now?.toString() ?: "not reported"}")
    if (now != null && now != alternate) return OpenFailure.ALTERNATE
    log("Open: max LUN: ${steps.maxLun()?.toString() ?: "not reported"}")
    return null
}
