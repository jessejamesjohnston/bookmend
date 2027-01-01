package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.data.CatalogImage
import com.merrimentlabs.bookmend.data.CatalogResult
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.data.HardwareId
import com.merrimentlabs.bookmend.data.RecoveryRepository
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.WriteGrant
import android.os.PersistableBundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The catalog as a screen sees it. */
sealed interface CatalogState {
    data object Loading : CatalogState
    data class Ready(val images: List<CatalogImage>) : CatalogState
    data object Unavailable : CatalogState
}

/**
 * Where a picked file's check stands. Kept in memory only: a process Android
 * starts again has no check running, so it never shows one as running.
 */
sealed interface FileCheck {
    data object Idle : FileCheck
    data object Checking : FileCheck
    /** [message] says why the file can't be used and what to pick instead. */
    data class Refused(val message: Int) : FileCheck
    /** The file passed; the welcome screen takes it to the drive step. */
    data class Accepted(val uri: String) : FileCheck
}

/** What the Chromebook hardware-ID search found. */
sealed interface IdentifyResult {
    data class Match(val modelName: String) : IdentifyResult
    data class Several(val modelNames: List<String>) : IdentifyResult
    data class NoMatch(val input: String) : IdentifyResult
}

/**
 * Holds the person's choices across the wizard: the device family and the
 * image (a catalog entry or a local file). They live in [SavedStateHandle], so
 * rotation, resizing and process death keep them. A catalog image is saved by
 * its key and found again in the catalog, which is also how a choice travels
 * to another device with Continue On ([handoffExtras] / [restoreHandoff]).
 *
 * The drive is different: it arrives inside a [WriteGrant] from the hold and
 * stays in memory only, so a process Android starts again never resumes or
 * restarts a write. Each grant is handed out once ([takeFlashRequest],
 * [takeEraseGrant]).
 */
class WizardViewModel(
    private val saved: SavedStateHandle,
    private val repository: RecoveryRepository = RecoveryRepository.instance,
) : ViewModel() {

    private val _catalog = MutableStateFlow<CatalogState>(CatalogState.Loading)
    val catalog: StateFlow<CatalogState> = _catalog.asStateFlow()

    private val _image = MutableStateFlow<CatalogImage?>(null)
    /** The chosen catalog image; null while choosing, or when a local file is used. */
    val image: StateFlow<CatalogImage?> = _image.asStateFlow()

    val family: StateFlow<DeviceFamily?> = saved.getStateFlow<String?>(KEY_FAMILY, null)
        .map { name -> name?.let(DeviceFamily::valueOf) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, saved.get<String>(KEY_FAMILY)?.let(DeviceFamily::valueOf))

    /** A `content://` image picked with the file picker, when not using the catalog. */
    val localImage: StateFlow<String?> = saved.getStateFlow(KEY_LOCAL, null)

    /** The hold's permission, waiting for the write or erase screen to take it. Never saved. */
    private var grant: WriteGrant? = null

    private val _fileCheck = MutableStateFlow<FileCheck>(FileCheck.Idle)
    /** The picked file's check, for the welcome screen that started it. */
    val fileCheck: StateFlow<FileCheck> = _fileCheck.asStateFlow()
    private var fileJob: Job? = null

    private val _handoffRoute = MutableStateFlow<String?>(null)
    /** Where to take the person once a handed-off choice is loaded; consume with [handoffShown]. */
    val handoffRoute: StateFlow<String?> = _handoffRoute.asStateFlow()
    private var handoffPending = false
    /** The newest catalog load; an older one that ends later is ignored. */
    private var latestLoad = 0

    init {
        family.value?.let { load(it) }
    }

    fun chooseFamily(family: DeviceFamily) {
        if (saved.get<String>(KEY_FAMILY) != family.name) {
            saved[KEY_IMAGE] = null
            _image.value = null
        }
        saved[KEY_FAMILY] = family.name
        saved[KEY_LOCAL] = null
        dropHandoff()
        load(family)
    }

    fun retryCatalog() {
        family.value?.let { load(it) }
    }

    /** Looks up a Chromebook by the hardware ID its recovery screen shows. */
    fun identify(input: String): IdentifyResult {
        val images = (catalog.value as? CatalogState.Ready)?.images.orEmpty()
        val names = HardwareId.match(input, images)
        return when (names.size) {
            0 -> IdentifyResult.NoMatch(input.trim())
            1 -> IdentifyResult.Match(names.single())
            else -> IdentifyResult.Several(names)
        }
    }

    /** Chooses a catalog image. One with no checksum can't be proven, so it is never chosen. */
    fun chooseImage(image: CatalogImage) {
        if (!image.canBeChecked) return
        dropHandoff()
        _image.value = image
        saved[KEY_IMAGE] = image.key
        saved[KEY_LOCAL] = null
    }

    fun chooseLocalImage(uri: String) {
        dropHandoff()
        _image.value = null
        saved[KEY_IMAGE] = null
        saved[KEY_LOCAL] = uri
    }

    /** True once there is something to write: a catalog image found in the loaded catalog, or a picked file. */
    fun hasImage(): Boolean = image.value != null || localImage.value != null

    /**
     * Keeps a finished hold's permission for a write, if there is something to
     * write. A restored catalog choice is found again only once the catalog
     * loads; a hold before then keeps nothing and returns false.
     */
    fun confirmWrite(grant: WriteGrant): Boolean {
        if (!hasImage()) return false
        holdConfirmed(grant)
        return true
    }

    /** Keeps the permission a finished hold gave, until the write or erase screen takes it. */
    fun holdConfirmed(grant: WriteGrant) {
        this.grant = grant
    }

    /**
     * Everything a write needs, handed out once per hold: the grant is used up
     * here. Null when there was no hold in this process, or nothing to write.
     */
    fun takeFlashRequest(): FlashRequest? {
        val grant = this.grant ?: return null
        this.grant = null
        val image = image.value
        val local = localImage.value
        val digest = image?.digest
        return when {
            // ChromeOS Flex is listed with the Chromebooks but installs on a PC or a Mac, which has
            // no Chromebook recovery keys: like a picked file, it carries no family, so no guide.
            image != null && digest != null -> FlashRequest(grant, ImageToWrite.Download(image.url, digest, image.imageBytes), image.family.takeUnless { image.isFlex }, image.name)
            // A picked file could be for either family, so no recovery-key guide is shown for it.
            local != null -> FlashRequest(grant, ImageToWrite.LocalFile(local), null, null)
            else -> null
        }
    }

    /** The hold's permission for an erase, handed out once. Null when there was no hold in this process. */
    fun takeEraseGrant(): WriteGrant? = grant.also { grant = null }

    /**
     * The welcome screen is showing. A visit lasts until the person leaves it;
     * a screen Android rebuilds mid-visit (after closing the app while the
     * system picker was open) is the same visit, so the picker's answer still
     * counts. Visits are numbered in saved state for that reason.
     */
    fun welcomeShown() {
        if (saved.get<Boolean>(KEY_ON_WELCOME) == true) return
        saved[KEY_VISIT] = (saved.get<Long>(KEY_VISIT) ?: 0L) + 1
        saved[KEY_ON_WELCOME] = true
    }

    /** The person left the welcome screen: the visit is over, and so is any pick or check made in it. */
    fun welcomeLeft() {
        saved[KEY_ON_WELCOME] = false
        saved[KEY_PICK_VISIT] = null
        cancelFileCheck()
    }

    /** The system picker is opening: its answer belongs to this visit of the welcome screen. */
    fun pickStarted() {
        saved[KEY_PICK_VISIT] = saved.get<Long>(KEY_VISIT)
    }

    /** The visit a pick or check belongs to, if the welcome screen is showing it now. */
    private fun currentVisit(): Long? = saved.get<Long>(KEY_VISIT)?.takeIf { saved.get<Boolean>(KEY_ON_WELCOME) == true }

    /**
     * Checks a picked file with [check] (which returns a refusal message, or
     * null when the file may be written). The pick belongs to the visit of the
     * welcome screen that opened the picker: an answer for any other visit (the
     * person left and maybe came back) is dropped unread. The check runs here,
     * not in the screen, so a rotation doesn't cut it off, and its result is
     * kept only while its visit lasts.
     */
    fun checkPickedFile(uri: String, check: suspend (String) -> Int?) {
        val visit = saved.get<Long>(KEY_PICK_VISIT)
        saved[KEY_PICK_VISIT] = null
        if (visit == null || visit != currentVisit()) return
        fileJob?.cancel()
        _fileCheck.value = FileCheck.Checking
        fileJob = viewModelScope.launch {
            val refusal = check(uri)
            if (visit != currentVisit()) return@launch
            _fileCheck.value = if (refusal == null) FileCheck.Accepted(uri) else FileCheck.Refused(refusal)
        }
    }

    /**
     * The accepted file, handed out once, while the visit it was picked in is
     * showing; null otherwise.
     */
    fun takeAcceptedFile(): String? {
        val accepted = _fileCheck.value as? FileCheck.Accepted ?: return null
        if (currentVisit() == null) return null
        _fileCheck.value = FileCheck.Idle
        return accepted.uri
    }

    private fun cancelFileCheck() {
        fileJob?.cancel()
        fileJob = null
        _fileCheck.value = FileCheck.Idle
    }

    /** Starts over without forgetting the catalog. */
    fun reset() {
        saved[KEY_IMAGE] = null
        saved[KEY_LOCAL] = null
        saved[KEY_PICK_VISIT] = null
        grant = null
        dropHandoff()
        _image.value = null
        cancelFileCheck()
    }

    /**
     * The choices so far, for Continue On. Only catalog choices travel: a
     * local file and a USB drive belong to this device.
     */
    fun handoffExtras(): PersistableBundle = PersistableBundle().apply {
        family.value?.let { putString(KEY_FAMILY, it.name) }
        _image.value?.let { putString(KEY_IMAGE, it.key) }
    }

    /** Applies choices made on another device. Returns false if there were none. */
    fun restoreHandoff(familyName: String?, imageKey: String?): Boolean {
        val family = familyName?.let { runCatching { DeviceFamily.valueOf(it) }.getOrNull() } ?: return false
        reset()
        saved[KEY_FAMILY] = family.name
        saved[KEY_IMAGE] = imageKey
        handoffPending = true
        load(family)
        return true
    }

    fun handoffShown() {
        _handoffRoute.value = null
    }

    /** A choice made here wins over one from another device that is still loading. */
    private fun dropHandoff() {
        handoffPending = false
        _handoffRoute.value = null
    }

    private fun load(family: DeviceFamily) {
        _catalog.value = CatalogState.Loading
        val load = ++latestLoad
        viewModelScope.launch {
            val result = repository.load(family)
            if (load != latestLoad) return@launch
            _catalog.value = when (result) {
                is CatalogResult.Loaded -> {
                    val key = saved.get<String>(KEY_IMAGE)
                    if (key != null && _image.value?.key != key) {
                        // The same rule as chooseImage: a saved or handed-off key that now names an
                        // entry without a checksum is not taken up.
                        _image.update { result.images.firstOrNull { it.key == key && it.canBeChecked } }
                    }
                    if (handoffPending) {
                        handoffPending = false
                        _handoffRoute.value = Route.Models.withQuery(_image.value?.name)
                    }
                    CatalogState.Ready(result.images)
                }
                CatalogResult.Unavailable -> CatalogState.Unavailable
            }
        }
    }

    companion object {
        const val KEY_FAMILY = "bookmend.family"
        const val KEY_IMAGE = "bookmend.image"
        private const val KEY_LOCAL = "bookmend.local"
        private const val KEY_VISIT = "bookmend.welcome.visit"
        private const val KEY_ON_WELCOME = "bookmend.welcome.showing"
        private const val KEY_PICK_VISIT = "bookmend.pick.visit"
    }
}

/** What the flash screen needs, gathered from the wizard. [grant] names the drive. */
data class FlashRequest(
    val grant: WriteGrant,
    val image: ImageToWrite,
    val family: DeviceFamily?,
    val modelName: String?,
)
