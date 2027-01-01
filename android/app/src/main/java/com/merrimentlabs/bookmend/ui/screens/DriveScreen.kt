package com.merrimentlabs.bookmend.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.NotificationAsk
import com.merrimentlabs.bookmend.ui.art.DriveAndAdapter
import com.merrimentlabs.bookmend.ui.isShortWindow
import com.merrimentlabs.bookmend.ui.rememberTouchAdapted
import com.merrimentlabs.bookmend.usb.DriveInspector
import com.merrimentlabs.bookmend.usb.DriveRequirement
import com.merrimentlabs.bookmend.usb.DriveSize
import com.merrimentlabs.bookmend.usb.UsbDriveConnector
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.util.CoverageExempt
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.ViewTreeObserver
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.merrimentlabs.bookmend.ui.minButtonHeight
import com.merrimentlabs.bookmend.ui.theme.focusRing
import com.merrimentlabs.bookmend.ui.closeOnEscape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.withFrameNanos
import com.merrimentlabs.bookmend.ui.awaitFocus

/** A drive on screen: unchecked until permission allows reading its size. */
sealed interface DriveCheck {
    data object NotChecked : DriveCheck
    data object Checking : DriveCheck
    /** The card says why access is wanted, and Android's question follows. */
    data object AskingAccess : DriveCheck
    data class Done(val size: DriveSize) : DriveCheck
}

/** A plugged-in drive as the picker shows it. */
data class DriveItem(val id: String, val name: String, val check: DriveCheck = DriveCheck.NotChecked)

/**
 * Plug in a drive, see what it is, and confirm the erase. Only USB storage is
 * listed, and the list follows plugging and unplugging live. Sizes are read
 * without a tap where they can be: at once for a drive the app may already
 * use, and for a lone drive after one permission request that its card
 * explains first. Tapping a drive asks Android for access if needed, reads its
 * size, and stops right there if it's too small for the image. A drive that fits opens a sheet that names it and asks
 * for a deliberate hold before anything is erased (or, with a service that
 * changes how touch works, a button and a confirmation dialog); the finished
 * hold or the confirmed dialog is what makes the [WriteGrant] every write and
 * erase needs.
 *
 * @param requiredBytes The image size; null when unknown (a local file, or erase only).
 * @param targetName The model the drive is for, shown in the confirmation.
 */
@CoverageExempt("Listens for USB attach, detach and permission broadcasts and asks for access: real USB events only.")
@Composable
fun DriveScreen(
    requiredBytes: Long?,
    targetName: String?,
    eraseOnly: Boolean,
    onConfirmed: (WriteGrant) -> Unit,
) {
    val context = LocalContext.current
    val usb = remember { context.getSystemService(Context.USB_SERVICE) as UsbManager }
    val sectorSizeWords = stringResource(R.string.error_drive_sector_size)
    val inspector = remember(sectorSizeWords) { DriveInspector(UsbDriveConnector(usb, context), sectorSizeMessage = sectorSizeWords) }
    val scope = rememberCoroutineScope()

    fun storageDrives() = usb.deviceList.values.filter(DriveInspector::isStorage).sortedBy { it.deviceName }
    var drives by remember { mutableStateOf(storageDrives()) }
    val state = rememberDriveStepState()
    // Restored by Android, it may still know a drive that was unplugged meanwhile.
    LaunchedEffect(state) { state.keepOnly(drives.map { it.deviceName }.toSet()) }

    // Reads the size only (READ CAPACITY, then the drive is let go): nothing is written here. The
    // limit and a read still running are [SizeReader]'s; the sheet is [DriveStepState.finishCheck]'s.
    val sizes = remember(scope) { SizeReader(scope, CHECK_LIMIT_MILLIS) }
    fun check(device: UsbDevice, tapped: Boolean) {
        val read = state.startCheck(device.deviceName, tapped)
        scope.launch {
            val size = sizes.size(device.deviceName) { inspector.capacity(device, selected = read.selected) }
            state.finishCheck(device.deviceName, size, read.openSheet, requiredBytes)
        }
    }

    fun requestPermission(device: UsbDevice) {
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            else PendingIntent.FLAG_UPDATE_CURRENT
        )
        usb.requestPermission(device, intent)
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        drives = storageDrives()
                        state.keepOnly(drives.map { it.deviceName }.toSet())
                    }
                    ACTION_USB_PERMISSION -> {
                        // Matched to the drive Android answered for, not to the latest request.
                        val outcome = state.onPermissionAnswer(answeredFor(intent)?.deviceName, intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                        drives.firstOrNull { it.deviceName == outcome.read }?.let { check(it, tapped = outcome.openSheet) }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        // NOT_EXPORTED still receives system broadcasts; it only blocks other apps.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    fun select(device: UsbDevice) {
        if (usb.hasPermission(device)) {
            check(device, tapped = true)
        } else {
            state.askedByTap(device.deviceName)
            requestPermission(device)
        }
    }

    // Sizes without a tap: read the drives the app may already use, and ask once for a lone drive,
    // a moment after its card says why, only while Bookmend is in front (no USB prompt over another
    // app). Again whenever the plugged-in drives change or Bookmend comes back to the front. The
    // card's line is the sentence of why that comes before Android's own prompt (see
    // DriveStepState.runAutomatic).
    val inFront = rememberInFront()
    LaunchedEffect(drives, inFront.value) {
        state.runAutomatic(
            pluggedIn = drives.map { it.deviceName },
            hasPermission = { name -> drives.firstOrNull { it.deviceName == name }?.let(usb::hasPermission) == true },
            inForeground = inFront.value,
            readSize = { name -> drives.firstOrNull { it.deviceName == name }?.let { check(it, tapped = false) } },
            askSoon = { name ->
                // In the screen's scope, so a list change during the pause doesn't drop the request.
                scope.launch {
                    delay(ASK_AFTER_REASON_MILLIS)
                    if (state.askNow(name, inFront.value)) drives.firstOrNull { it.deviceName == name }?.let(::requestPermission)
                }
            },
        )
    }

    val unknown = stringResource(R.string.drive_unknown_name)
    DrivePicker(
        drives = drives.map { DriveItem(it.deviceName, driveName(it.manufacturerName, it.productName, unknown), state.checks[it.deviceName] ?: DriveCheck.NotChecked) },
        requiredBytes = requiredBytes,
        targetName = targetName,
        eraseOnly = eraseOnly,
        confirming = state.confirming,
        permissionDenied = state.permissionDenied,
        onSelect = { id -> drives.firstOrNull { it.deviceName == id }?.let(::select) },
        onConfirm = confirm@{ id ->
            // Once per confirmation: a second activation (a repeat, a rescan) finds it already taken.
            if (state.confirming != id) return@confirm
            state.confirming = null
            // The one place a grant is made: the hold on this drive has just finished, or its
            // confirmation dialog was answered.
            drives.firstOrNull { it.deviceName == id }?.let { device ->
                val size = ((state.checks[id] as? DriveCheck.Done)?.size as? DriveSize.Known)?.bytes
                onConfirmed(WriteGrant.atHold(device, size))
            }
        },
        onDismissConfirm = { state.confirming = null },
        onDismissDenied = { state.permissionDenied = false },
        asksForNotifications = NotificationAsk.androidWillAsk(context),
        touchAdapted = rememberTouchAdapted(),
    )
}

/**
 * The drive step's whole interface, with no USB in it: the list, each drive's
 * state, the confirmation sheet and the permission dialog. [DriveScreen] feeds
 * it real drives; tests feed it fakes.
 *
 * @param asksForNotifications The write screen will ask for the notification
 *   permission, so the confirmation says why first.
 * @param touchAdapted An accessibility service changes how touch works: the
 *   sheet confirms with a button and a dialog instead of the hold.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DrivePicker(
    drives: List<DriveItem>,
    requiredBytes: Long?,
    targetName: String?,
    eraseOnly: Boolean,
    confirming: String?,
    permissionDenied: Boolean,
    onSelect: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onDismissConfirm: () -> Unit,
    onDismissDenied: () -> Unit,
    asksForNotifications: Boolean = false,
    touchAdapted: Boolean = false,
) {
    StepLayout {
        StepTitle(stringResource(if (eraseOnly) R.string.menu_erase_drive else R.string.drive_title), Modifier.padding(top = 8.dp))
        StepBody(stringResource(R.string.drive_body))
        requiredBytes?.let {
            Text(
                stringResource(R.string.drive_requirement, formatNeeded(DriveRequirement(it)), "${DriveRequirement(it).suggestedDriveGb} GB"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        if (drives.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 24.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!isShortWindow()) DriveAndAdapter(Modifier.fillMaxWidth().height(140.dp))
                Text(stringResource(R.string.drive_empty_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.drive_empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            drives.forEach { drive ->
                DriveCard(drive = drive, requiredBytes = requiredBytes, onClick = { onSelect(drive.id) })
            }
        }
    }

    // Never for a drive whose size wasn't read: the sheet names the drive by its size too.
    drives.firstOrNull { it.id == confirming && (it.check as? DriveCheck.Done)?.size is DriveSize.Known }?.let { drive ->
        // Another drive is another confirmation: nothing held or asked for one carries over to the next.
        key(drive.id) {
            val size = (drive.check as DriveCheck.Done).size as DriveSize.Known
            val name = "${drive.name} (${formatCapacity(size.bytes)})"
            val sheet = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                // No half-open state: the sheet opens fully or not at all.
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
            )
            ModalBottomSheet(onDismissRequest = onDismissConfirm, sheetState = sheet) {
                Column(
                    Modifier.fillMaxWidth().closeOnEscape(onDismissConfirm).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        stringResource(R.string.drive_confirm_title, name),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() }
                    )
                    val body = when {
                        eraseOnly -> stringResource(R.string.drive_confirm_body_erase)
                        targetName != null -> stringResource(R.string.drive_confirm_body, targetName)
                        else -> stringResource(R.string.drive_confirm_body_file)
                    }
                    DialogText(body)
                    // Android's question comes as the write starts; this is the sentence of why, before it.
                    if (asksForNotifications && !eraseOnly) {
                        DialogText(stringResource(R.string.drive_confirm_notifications), muted = true)
                    }
                    if (touchAdapted) {
                        ConfirmByDialog(name, stringResource(if (eraseOnly) R.string.drive_confirm_action_erase else R.string.drive_confirm_action)) { onConfirm(drive.id) }
                    } else {
                        HoldToConfirmButton(
                            label = stringResource(if (eraseOnly) R.string.drive_confirm_hold_erase else R.string.drive_confirm_hold),
                            holdingLabel = stringResource(R.string.drive_confirm_holding),
                            onConfirm = { onConfirm(drive.id) }
                        )
                    }
                    // Cancel takes focus as the sheet opens, so Enter or Space pressed by habit erases nothing.
                    val cancelFocus = remember { FocusRequester() }
                    TextButton(onClick = onDismissConfirm, modifier = Modifier.fillMaxWidth().focusRequester(cancelFocus).minButtonHeight().focusRing(CircleShape)) {
                        Text(stringResource(R.string.drive_cancel))
                    }
                    val sheetView = LocalView.current
                    LaunchedEffect(Unit) {
                        cancelFocus.requestFocus()
                        // Refused when it comes before the sheet's own window has focus: Material's drag handle would take it then.
                        sheetView.awaitFocus()
                        withFrameNanos { }
                        cancelFocus.requestFocus()
                    }
                }
            }
        }
    }

    if (permissionDenied) {
        AlertDialog(
            onDismissRequest = onDismissDenied,
            modifier = Modifier.closeOnEscape(onDismissDenied),
            title = { Text(stringResource(R.string.permission_required_title)) },
            text = { DialogText(stringResource(R.string.permission_denied_usb)) },
            confirmButton = { Button(modifier = Modifier.minButtonHeight().focusRing(CircleShape), onClick = onDismissDenied) { Text(stringResource(R.string.action_ok)) } }
        )
    }
}

/**
 * The confirm for someone whose accessibility service changes how touch works: an ordinary button,
 * then a dialog that names the drive and says everything on it will be erased. Cancel has focus,
 * and the warning is the dialog's pane title, so a screen reader says it as the dialog appears,
 * before "Cancel". Only the dialog's confirm calls [onConfirm], once however often it is
 * activated (a double activation, a held Enter, a switch-access rescan); the button alone writes
 * nothing. The confirm says [action], as the button did: "Erase and write", or "Erase".
 */
@Composable
private fun ConfirmByDialog(driveName: String, action: String, onConfirm: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    // A plain holder, not state: a second activation in the same frame must already see it.
    val confirmed = remember { BooleanArray(1) }
    val erase = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
    Button(onClick = { asking = true }, colors = erase, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CircleShape)) {
        Text(action)
    }
    if (!asking) return
    val cancelFocus = remember { FocusRequester() }
    val cancel = { asking = false }
    val warning = stringResource(R.string.drive_confirm_dialog_body, driveName)
    AlertDialog(
        onDismissRequest = cancel,
        modifier = Modifier.closeOnEscape(cancel).semantics { paneTitle = warning },
        title = { Text(stringResource(R.string.drive_confirm_title, driveName)) },
        text = { DialogText(warning) },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!confirmed[0]) {
                        confirmed[0] = true
                        asking = false
                        onConfirm()
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.minButtonHeight().focusRing(CircleShape)
            ) { Text(action) }
        },
        dismissButton = {
            TextButton(onClick = cancel, modifier = Modifier.focusRequester(cancelFocus).minButtonHeight().focusRing(CircleShape)) {
                Text(stringResource(R.string.drive_cancel))
            }
            // Inside the dialog's own composition, so the button exists when focus is asked for.
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
        }
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DriveCard(drive: DriveItem, requiredBytes: Long?, onClick: () -> Unit) {
    val check = drive.check
    val size = (check as? DriveCheck.Done)?.size
    val requirement = requiredBytes?.let(::DriveRequirement)
    val tooSmall = size is DriveSize.Known && requirement != null && !requirement.fits(size.bytes)
    val problem = tooSmall || size is DriveSize.Unusable
    OutlinedCard(
        onClick = onClick,
        enabled = check !is DriveCheck.Checking && check !is DriveCheck.AskingAccess,
        border = BorderStroke(1.dp, if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().focusRing(CardDefaults.shape)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(
                if (problem) Icons.Outlined.ErrorOutline else Icons.Outlined.Usb,
                contentDescription = null,
                tint = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(drive.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        check is DriveCheck.Checking -> stringResource(R.string.drive_checking)
                        check is DriveCheck.AskingAccess -> stringResource(R.string.drive_asking_access)
                        tooSmall -> stringResource(R.string.drive_too_small, formatCapacity(size.bytes), formatNeeded(requirement))
                        size is DriveSize.Known -> stringResource(R.string.drive_size, formatCapacity(size.bytes))
                        size is DriveSize.Unusable -> size.message
                        size == DriveSize.Unknown -> stringResource(R.string.drive_size_unread)
                        size == DriveSize.AwaitingSelection -> stringResource(R.string.drive_select_to_read)
                        else -> stringResource(R.string.drive_tap_to_check)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (check is DriveCheck.Checking) LoadingIndicator(Modifier.size(32.dp))
        }
    }
}

/**
 * "SanDisk Ultra" from the drive's own strings, or [fallback] when it gives none. A product name
 * that already starts with the maker's ("SSK" and "SSK Storage") is shown alone, so the maker
 * isn't said twice.
 */
fun driveName(manufacturer: String?, product: String?, fallback: String): String {
    val maker = manufacturer?.trim().orEmpty()
    val model = product?.trim().orEmpty()
    val makerSaid = maker.isNotEmpty() && (model.equals(maker, ignoreCase = true) || model.startsWith("$maker ", ignoreCase = true))
    return listOf(if (makerSaid) "" else maker, model).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { fallback }
}

/**
 * Whether the erase sheet may open for a drive whose check ended with [size]: only for a size that
 * was read and fits the image ([requiredBytes], null when there is none to fit). A drive whose
 * size couldn't be read says so on its card instead, and selecting it asks again.
 */
fun sheetOpensFor(size: DriveSize, requiredBytes: Long?): Boolean =
    size is DriveSize.Known && (requiredBytes == null || DriveRequirement(requiredBytes).fits(size.bytes))

private const val ACTION_USB_PERMISSION = "com.merrimentlabs.bookmend.USB_PERMISSION"

/** The drive Android's permission answer is about. */
private fun answeredFor(intent: Intent): UsbDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE) // Before Android 13 this untyped read is the only one.

/**
 * Whether Bookmend is in front: resumed and holding its window's focus (on a laptop, a resumed
 * window behind another app's isn't in front). Read again as either changes.
 */
@CoverageExempt("Follows the real lifecycle and window focus: the decision it feeds is tested in DriveStepAutomaticTest.")
@Composable
private fun rememberInFront(): androidx.compose.runtime.State<Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val resumed by lifecycle.currentStateFlow.collectAsState()
    var focused by remember { mutableStateOf(view.hasWindowFocus()) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused = it }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
    }
    return rememberUpdatedState(resumed.isAtLeast(Lifecycle.State.RESUMED) && focused)
}

/** How long a size read may take before the card says it couldn't be read: longer than a slow drive's first contact. */
private const val CHECK_LIMIT_MILLIS = 30_000L

/** How long the card's reason is on screen before Android asks. */
private const val ASK_AFTER_REASON_MILLIS = 1_000L
