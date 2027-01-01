package com.merrimentlabs.bookmend.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.merrimentlabs.bookmend.usb.DriveSize
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import java.util.concurrent.ConcurrentHashMap

/**
 * The drives Bookmend has asked about on its own, for as long as each stays plugged in: a drive
 * whose automatic request was answered (or refused) isn't asked about again on a later visit to
 * the drive step, until it is unplugged. [unplugs] counts a path's unplugs (the app-wide
 * [UsbDetachLog]), so an unplug since the ask means a new attachment.
 */
class AskMemory(private val unplugs: (String) -> Int) {
    private val asked = ConcurrentHashMap<String, Int>()
    fun wasAsked(path: String): Boolean = asked[path]?.let { it == unplugs(path) } == true
    fun record(path: String) { asked[path] = unplugs(path) }
    fun forget(path: String) { asked.remove(path) }

    companion object {
        /** The app's own memory, for the process's lifetime. */
        val app = AskMemory(UsbDetachLog::mark)
    }
}

/**
 * What the drive step knows about the plugged-in drives, by device name: each
 * drive's size check, the drive whose erase is being confirmed, the
 * permission requests waiting on Android's answer (each marked as asked by the
 * app on its own or after a tap), the drives asked about on its own, and
 * whether access was refused.
 */
class DriveStepState(
    checks: Map<String, DriveCheck> = emptyMap(),
    confirming: String? = null,
    pending: Map<String, Boolean> = emptyMap(),
    permissionDenied: Boolean = false,
    askedAutomatically: Set<String> = emptySet(),
    private val asked: AskMemory = AskMemory.app,
) {
    val checks = mutableStateMapOf<String, DriveCheck>().apply { putAll(checks) }
    var confirming by mutableStateOf(confirming)
    var permissionDenied by mutableStateOf(permissionDenied)
    /** Requests waiting on Android, by drive: true when the app asked on its own. */
    private val pending = mutableStateMapOf<String, Boolean>().apply { putAll(pending) }
    private val askedAutomatically = askedAutomatically.toMutableSet()
    /** The drive tapped last: only its check may open the erase sheet. Checks end with the screen, so it isn't saved. */
    private var lastTapped: String? = null

    /** Whether a request for [name] is waiting on Android's answer. */
    fun isWaitingOn(name: String): Boolean = name in pending

    /** Drops what was known about drives that are no longer plugged in, and requests for them. */
    fun keepOnly(pluggedIn: Set<String>) {
        checks.keys.retainAll(pluggedIn)
        if (confirming != null && confirming !in pluggedIn) confirming = null
        pending.keys.retainAll(pluggedIn)
    }

    private fun alreadyAsked(name: String) = name in askedAutomatically || asked.wasAsked(name)

    /**
     * The sizes read without a tap. Every unchecked drive Android already lets the app use is read
     * at once ([readSize]). When exactly one drive is plugged in, the app may not use it yet, and
     * Bookmend is in front on the drive step ([inForeground]), its card says why access is wanted
     * and Android is asked shortly after ([askSoon], then [askNow]). A drive is asked about on its
     * own once for as long as it stays plugged in. Several drives wait for a tap.
     * Nothing here opens the erase sheet: a size read without a tap only shows the size.
     *
     * A permission ask is one sentence of why before the system's prompt. Here the sentence is
     * the card's one line, "Asking Android for access, to read its size", then Android's own
     * prompt, which the person can refuse. No Continue button is needed.
     */
    fun runAutomatic(pluggedIn: List<String>, hasPermission: (String) -> Boolean, inForeground: Boolean, readSize: (String) -> Unit, askSoon: (String) -> Unit) {
        val unchecked = pluggedIn.filter { (checks[it] ?: DriveCheck.NotChecked) == DriveCheck.NotChecked }
        unchecked.filter(hasPermission).forEach(readSize)
        if (!inForeground) return
        val lone = pluggedIn.singleOrNull()?.takeIf { it in unchecked && !hasPermission(it) } ?: return
        if (alreadyAsked(lone) || lone in pending) return
        askedAutomatically += lone
        asked.record(lone)
        checks[lone] = DriveCheck.AskingAccess
        pending[lone] = true
        askSoon(lone)
    }

    /**
     * The pause after the card's reason is over: true when Android should be asked about [name]
     * now. If Bookmend is no longer in front, the request is dropped, the card offers the tap
     * again, and the drive can be asked about once Bookmend is back.
     */
    fun askNow(name: String, inForeground: Boolean): Boolean {
        if (pending[name] != true) return false
        if (inForeground) return true
        pending.remove(name)
        askedAutomatically -= name
        asked.forget(name)
        if (checks[name] == DriveCheck.AskingAccess) checks[name] = DriveCheck.NotChecked
        return false
    }

    /**
     * A size check for [name] starts: its card shows it checking. Only a check a tap asked for
     * ([tapped]) is a selected read, which may reset a UAS drive's port, and only it may open the
     * erase sheet. A read the app starts on its own (on plug-in, or with "Always allow") is neither.
     */
    fun startCheck(name: String, tapped: Boolean): SizeRead {
        checks[name] = DriveCheck.Checking
        if (tapped) lastTapped = name
        return SizeRead(selected = tapped, openSheet = tapped)
    }

    /**
     * A size check for [name] ended with [size]: the card shows it, and the erase sheet opens only
     * when a tap asked for it ([openSheet]), no other drive was tapped since, and the size was read
     * and fits ([sheetOpensFor]). A sheet already open is never changed to another drive.
     */
    fun finishCheck(name: String, size: DriveSize, openSheet: Boolean, requiredBytes: Long?) {
        // Unplugged while it was read: nothing to show, and no sheet to open.
        if (name !in checks) return
        checks[name] = DriveCheck.Done(size)
        if (openSheet && name == lastTapped && confirming == null && sheetOpensFor(size, requiredBytes)) confirming = name
    }

    /** A tap asked Android for access to [name]. */
    fun askedByTap(name: String) {
        lastTapped = name
        pending[name] = false
    }

    /**
     * Android answered a request: for [name], the drive in its answer, or, when the answer names
     * none, the only request waiting. Granted, the size is read; the erase sheet opens only when a
     * tap asked, and no other drive was tapped since. Refused after a tap, the dialog says what to do; refused when the app asked on
     * its own, the card quietly offers a tap again.
     */
    fun onPermissionAnswer(name: String?, granted: Boolean): PermissionOutcome {
        val nothing = PermissionOutcome(read = null, openSheet = false)
        val drive = name?.takeIf { it in pending } ?: pending.keys.singleOrNull()?.takeIf { name == null } ?: return nothing
        val automatic = pending.remove(drive) ?: return nothing
        if (granted) return PermissionOutcome(read = drive, openSheet = !automatic && drive == (lastTapped ?: drive))
        if (automatic) {
            if (checks[drive] == DriveCheck.AskingAccess) checks[drive] = DriveCheck.NotChecked
        } else {
            permissionDenied = true
        }
        return nothing
    }

    companion object {
        /**
         * Saves the state as plain strings so it survives rotation and process
         * death. A check still running is saved as not checked: its coroutine
         * ends with the screen, and a card left "checking" could never be tapped;
         * a drive being asked about is saved the same way, and isn't asked again.
         * Device names are paths such as /dev/bus/usb/001/002, never empty, so
         * an empty string stands for no drive.
         */
        val Saver: Saver<DriveStepState, Any> = listSaver(
            save = { state ->
                listOf(
                    state.confirming.orEmpty(),
                    state.pending.entries.joinToString("\n") { (name, automatic) -> "$name\t$automatic" },
                    state.permissionDenied.toString(),
                    state.askedAutomatically.joinToString("\n"),
                ) +
                    state.checks.flatMap { (name, check) -> listOf(name) + encode(check) }
            },
            restore = { saved ->
                DriveStepState(
                    checks = saved.drop(HEADER).chunked(ENTRY).associate { (name, kind, value) -> name to decode(kind, value) },
                    confirming = saved[0].ifEmpty { null },
                    pending = saved[1].split('\n').filter { it.isNotEmpty() }.associate { it.substringBefore('\t') to it.substringAfter('\t').toBoolean() },
                    permissionDenied = saved[2].toBoolean(),
                    askedAutomatically = saved[3].split('\n').filter { it.isNotEmpty() }.toSet(),
                )
            }
        )

        private const val HEADER = 4
        private const val ENTRY = 3

        private fun encode(check: DriveCheck): List<String> = when (check) {
            DriveCheck.NotChecked, DriveCheck.Checking, DriveCheck.AskingAccess -> listOf("unchecked", "")
            is DriveCheck.Done -> when (val size = check.size) {
                is DriveSize.Known -> listOf("known", size.bytes.toString())
                DriveSize.Unknown -> listOf("unknown", "")
                is DriveSize.Unusable -> listOf("unusable", size.message)
                DriveSize.AwaitingSelection -> listOf("awaiting", "")
            }
        }

        private fun decode(kind: String, value: String): DriveCheck = when (kind) {
            "known" -> DriveCheck.Done(DriveSize.Known(value.toLong()))
            "unknown" -> DriveCheck.Done(DriveSize.Unknown)
            "unusable" -> DriveCheck.Done(DriveSize.Unusable(value))
            "awaiting" -> DriveCheck.Done(DriveSize.AwaitingSelection)
            else -> DriveCheck.NotChecked
        }
    }
}

/** How a size check runs: as the person's selection ([selected]), and whether it may open the sheet. */
data class SizeRead(val selected: Boolean, val openSheet: Boolean)

/** What to do once Android answers: read [read]'s size, and open the erase sheet only after a tap. */
data class PermissionOutcome(val read: String?, val openSheet: Boolean)

/** The drive step's state, saved with the instance state. */
@Composable
fun rememberDriveStepState(): DriveStepState = rememberSaveable(saver = DriveStepState.Saver) { DriveStepState() }
