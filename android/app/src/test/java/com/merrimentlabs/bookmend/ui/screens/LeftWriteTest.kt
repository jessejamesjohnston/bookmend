package com.merrimentlabs.bookmend.ui.screens

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.hardware.usb.UsbDevice
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.FlashRequest
import com.merrimentlabs.bookmend.usb.Claim
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.KeepAlive
import com.merrimentlabs.bookmend.usb.KeepAliveService
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbDetachLog
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.usb.WriteRecord
import com.merrimentlabs.bookmend.usb.bot.BotDevice
import com.merrimentlabs.bookmend.usb.bot.BulkTransport
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.imageBytes
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * The write screen is destroyed while its write, check or erase still runs: the app is swiped out
 * of Recents, or Android reclaims the activity. Nothing may go on saying the work continues, and
 * the person is told once, with a sentence that is true, what the drive holds. Two writes to two
 * drives share one foreground service, and neither ends the other's. These run on the real main
 * looper, as the app does.
 */
@RunWith(RobolectricTestRunner::class)
class LeftWriteTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val screens = FlashViewModels(app)
    private val held = mutableListOf<Held>()
    private val image = diskImage(2_000_000)
    /** As Google serves one, with more after the image: the download isn't over when the last of the image is written. */
    private val zip = zipOf("image.bin" to image, "notes.txt" to imageBytes(20_000))
    private var stops = 0

    @Before fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /** Nothing a test left waiting outlives it. */
    @After fun letEverythingGo() {
        held.forEach { it.letGo() }
        screens.leaveAll()
    }

    private fun device(path: String): UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also { ReflectionHelpers.setField(it, "mName", path) }

    /** Where a write is held until [letGo], so a test can act while it is there. */
    private enum class Spot { FIRST_READ, MID_WRITE, FLUSH, CHECK, ERASE }

    /** One drive and one image, and a write between them that stops and waits at [spot]. */
    private inner class Held(private val spot: Spot, path: String = "/dev/bus/usb/001/002", private val download: Boolean = false) : BulkTransport, ImageSourceOpener {
        val drive = FakeMassStorage(65_536)
        private val device = device(path)
        private val reached = CountDownLatch(1)
        private val mayGoOn = CountDownLatch(1)
        private val stopAsked = CountDownLatch(1)
        @Volatile private var holdTheFirstRead = false
        /** The held read ends in an error, as a file that can't be read does. */
        @Volatile var failTheRead = false
        @Volatile var claimed = 0
        @Volatile var released = 0
        /** What was stored as each attempt sent its first byte. */
        val storedAtTheFirstByte = CopyOnWriteArrayList<List<Any?>>()
        val vm: FlashViewModel

        init {
            held += this
            val picked = ImageToWrite.LocalFile("content://test/r.bin")
            val official = ImageToWrite.Download("https://example.test/r.zip", ExpectedDigest.sha1(sha1Hex(zip)), image.size.toLong())
            val flasher = UsbFlasher(app, { claimed++; Claim.Ok(BotDevice(this)) { released++ } }, this)
            vm = screens.make(FlashRequest(WriteGrant(device), if (download) official else picked, DeviceFamily.CHROMEBOOK, null), flasher)
        }

        private fun hold() {
            reached.countDown()
            mayGoOn.await(20, TimeUnit.SECONDS)
        }

        fun letGo() {
            stopAsked.countDown()
            mayGoOn.countDown()
        }

        /** Stops the write part way, as Stop and erase does, and waits until its erase is held. */
        fun stopAndHoldTheErase() = apply {
            vm.start()
            waitUntil("some of the image to be on the drive") { drive.sectorsWritten > 0 }
            vm.cancelFlashAndReset()
            stopAsked.countDown()
            waitUntil("the erase to begin") { claimed == 2 }
            waitUntilHeld()
        }

        /** Starts the write with the person in another app, and waits until it is held. */
        fun start() = apply {
            vm.start()
            vm.onBackgroundedChanged(true)
            waitUntilHeld()
        }

        /** Stops the write before it has sent anything, and waits until its erase is held. */
        fun eraseBeforeWriting() {
            holdTheFirstRead = true
            vm.start()
            waitUntil("the write to be announced") { vm.uiState.value.stepText == s(R.string.step_writing_usb) }
            vm.cancelFlashAndReset()
            stopAsked.countDown()
            waitUntil("the erase to begin") { claimed == 2 }
            waitUntilHeld()
        }

        fun waitUntilHeld() {
            assertTrue("the write reached $spot", reached.await(10, TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
        }

        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            when (if (length == 31) buffer[15].toInt() and 0xff else null) {
                FakeMassStorage.OP_SYNCHRONIZE_CACHE10 -> if (spot == Spot.FLUSH) hold()
                FakeMassStorage.OP_READ10 -> if (spot == Spot.CHECK) hold()
                FakeMassStorage.OP_WRITE10 -> {
                    if (buffer.slice(17..20).all { it == 0.toByte() }) storedAtTheFirstByte += stored()
                    if (spot == Spot.ERASE && claimed == 2) hold()
                }
            }
            return drive.bulkOut(buffer, length, timeoutMs)
        }

        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)

        override fun open(url: String, onStep: (String) -> Unit): SourceResult {
            val bytes = if (download) zip else image
            return SourceResult.Ok(OpenedSource(object : InputStream() {
                private var pos = 0
                override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    // A quarter in, some of the image is on the drive.
                    if ((spot == Spot.FIRST_READ && pos == 0) || (spot == Spot.MID_WRITE && pos >= bytes.size / 4)) hold()
                    if (failTheRead) throw java.io.IOException("unreadable")
                    if (spot == Spot.ERASE && (holdTheFirstRead || pos >= bytes.size / 4)) stopAsked.await(20, TimeUnit.SECONDS)
                    if (pos >= bytes.size) return -1
                    val n = minOf(len, bytes.size - pos, 64 * 1024)
                    System.arraycopy(bytes, pos, b, off, n)
                    pos += n
                    return n
                }
            }, bytes.size.toLong(), isZip = download))
        }
    }

    /** How often the app has asked Android to stop the foreground service. */
    private fun stops(): Int {
        while (true) {
            val stopped = shadowOf(app).nextStoppedService ?: return stops
            if (stopped.component?.className == KeepAliveService::class.java.name) stops++
        }
    }

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun showing(): List<Notification> = shadowOf(manager).allNotifications
    private fun ongoing() = showing().filter { it.flags and Notification.FLAG_ONGOING_EVENT != 0 }
    private fun results() = showing().filter { it.flags and Notification.FLAG_ONGOING_EVENT == 0 }
    private fun s(id: Int) = app.getString(id)

    /** Leaves [write]'s screen, lets it return, and expects no more "still working" and [text], said once. */
    private fun leftBehindSays(write: Held, title: Int, text: String) {
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals("nothing says it is still working", emptyList<String>(), ongoing().map { it.title() })
        assertEquals("one result: ${results().map { it.text() }}", 1, results().size)
        assertEquals(text, results().single().text())
        assertEquals(s(title), results().single().title())
    }

    private val partlyWritten = "Stopped. The drive may be partly written. Erase it before using it."

    @Test
    fun leavingMidWriteSaysTheDriveMayBePartlyWritten() {
        leftBehindSays(Held(Spot.MID_WRITE).start(), R.string.notif_error_title, partlyWritten)
    }

    @Test
    fun leavingMidDownloadSaysTheDriveMayBePartlyWritten() {
        leftBehindSays(Held(Spot.MID_WRITE, download = true).start(), R.string.notif_error_title, partlyWritten)
    }

    @Test
    fun leavingBeforeTheFirstByteSaysNothingWasWritten() {
        val write = Held(Spot.FIRST_READ, download = true).start()
        leftBehindSays(write, R.string.notif_error_title, "Stopped. Nothing was written to the drive.")
        assertEquals("true of the drive", 0L, write.drive.sectorsWritten)
    }

    @Test
    fun leavingADownloadDuringTheFlushSaysTheDriveWasNotChecked() {
        // Every byte is on the drive, but the download was never compared with Google's checksum.
        val write = Held(Spot.FLUSH, download = true).start()
        leftBehindSays(write, R.string.notif_error_title, "Stopped before the drive was checked. Erase it before using it.")
        assertTrue("the whole image is there", write.drive.read(0, image.size).contentEquals(image))
    }

    @Test
    fun leavingADownloadWhoseFlushIsNeverConfirmedSaysPartlyWritten() {
        val write = Held(Spot.FLUSH, download = true).apply { drive.sync = FakeMassStorage.Sync.UNIT_ATTENTION }.start()
        leftBehindSays(write, R.string.notif_error_title, partlyWritten)
    }

    @Test
    fun leavingAPickedFileDuringTheFlushSaysTheFileIsOnTheDrive() {
        leftBehindSays(Held(Spot.FLUSH).start(), R.string.notif_success_title_file, s(R.string.flash_success_file))
    }

    @Test
    fun leavingDuringTheCheckSaysTheDriveIsReadyAndTheCheckWasSkipped() {
        // The download matched Google's checksum before the read-back began, as when Skip the check is pressed.
        val write = Held(Spot.CHECK, download = true).start()
        leftBehindSays(write, R.string.notif_success_title, "Download matches Google's checksum. The check was skipped.")
    }

    @Test
    fun stoppingThenLeavingAtOnceErasesNothingAndSaysPartlyWritten() {
        val write = Held(Spot.MID_WRITE).start()
        write.vm.cancelFlashAndReset()
        leftBehindSays(write, R.string.notif_error_title, partlyWritten)
        assertEquals("the erase never began", 1, write.claimed)
    }

    @Test
    fun leavingDuringTheEraseLetsItFinishAndSaysTheDriveWasErased() {
        val write = Held(Spot.ERASE).stopAndHoldTheErase()
        screens.leave(write.vm)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the erase still runs, so it keeps the foreground", 0, stops())

        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(emptyList<String>(), ongoing().map { it.title() })
        assertEquals(s(R.string.flash_reset_success), results().single().text())
        assertTrue("the erase ran to its end", write.drive.read(0, 512).all { it == 0.toByte() })
    }

    @Test
    fun aDriveUnpluggedAfterLeavingIsStillCalledPartlyWritten() {
        val write = Held(Spot.MID_WRITE).start()
        screens.leave(write.vm)
        UsbDetachLog.detached("/dev/bus/usb/001/002")
        write.drive.transportDead = true
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(partlyWritten, results().single().text())
    }

    @Test
    fun untilTheLeftWriteReturnsTheNotificationSaysItIsStopping() {
        // A drive can take two minutes to answer a flush; "Writing 43%" would be false all that time.
        for (spot in listOf(Spot.MID_WRITE, Spot.FLUSH)) {
            val write = Held(spot).start()
            screens.leave(write.vm)
            assertEquals(listOf(s(R.string.notif_stopping_title)), ongoing().map { it.title() })
            assertEquals("the write still holds the drive", 0, stops())
            write.letGo()
            waitUntil("the foreground service to be stopped") { stops() == 1 }
            stops = 0
        }
    }

    @Test
    fun leavingAfterTheWriteFinishedChangesNothing() {
        val write = Held(Spot.CHECK).start()
        write.letGo()
        waitUntil("the write to finish") { write.vm.uiState.value.isFinished }
        assertEquals(1, stops())
        val before = results().single()
        screens.leave(write.vm)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the result is still there to read", listOf(before), showing())
        assertEquals("the service isn't stopped twice", 1, stops())
    }

    @Test
    fun aLeftWriteThatReturnsLateLeavesTheSecondWritesServiceAndNotificationAlone() {
        val first = Held(Spot.FLUSH, path = "/dev/bus/usb/001/002", download = true).start()
        screens.leave(first.vm)
        val second = Held(Spot.MID_WRITE, path = "/dev/bus/usb/001/003").start()
        assertEquals("the second write's progress shows", listOf(s(R.string.notif_writing_title)), ongoing().map { it.title() })

        first.letGo()
        waitUntil("the first write's result") { results().size == 1 }

        assertEquals("the second write keeps its foreground service", 0, stops())
        assertEquals("and its notification", listOf(s(R.string.notif_writing_title)), ongoing().map { it.title() })
        assertEquals("Stopped before the drive was checked. Erase it before using it.", results().single().text())

        second.letGo()
        waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }
        assertEquals("the last write ends the service", 1, stops())
        assertEquals(emptyList<String>(), ongoing().map { it.title() })
        assertEquals("each drive has its own result", 2, results().size)
    }

    @Test
    fun aSecondWriteThatFinishesFirstLeavesTheServiceToTheOneStillReturning() {
        val first = Held(Spot.FLUSH, path = "/dev/bus/usb/001/002").start()
        screens.leave(first.vm)
        val second = Held(Spot.CHECK, path = "/dev/bus/usb/001/003").start()
        second.letGo()
        waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }

        assertEquals("the first write still needs the foreground", 0, stops())
        assertEquals("and the notification goes back to it", listOf(s(R.string.notif_stopping_title)), ongoing().map { it.title() })

        first.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(emptyList<String>(), ongoing().map { it.title() })
    }

    @Test
    fun lookingAtTheSecondWriteKeepsTheFirstOnesWarning() {
        val first = Held(Spot.MID_WRITE, path = "/dev/bus/usb/001/002").start()
        screens.leave(first.vm)
        val second = Held(Spot.MID_WRITE, path = "/dev/bus/usb/001/003").start()
        first.letGo()
        waitUntil("the first write's result") { results().size == 1 }
        second.vm.onBackgroundedChanged(false)
        assertEquals(listOf(partlyWritten), results().map { it.text() })
        second.letGo()
        waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }
    }

    private fun waitingForTheNextOpening() = WriteRecord(app).untold().values.toList()

    @Test
    fun withNotificationsRefusedTheWordsWaitForTheNextOpening() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val write = Held(Spot.MID_WRITE).start()
        assertEquals("the write is still running", emptyList<String>(), waitingForTheNextOpening())
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(emptyList<Notification>(), showing())
        assertEquals(listOf(partlyWritten), waitingForTheNextOpening())
    }

    @Test
    fun withOnlyThisChannelBlockedTheWordsWaitForTheNextOpening() {
        val write = Held(Spot.MID_WRITE).start()
        manager.notificationChannels.single().importance = NotificationManager.IMPORTANCE_NONE
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(listOf(partlyWritten), waitingForTheNextOpening())
    }

    @Test
    fun toldByANotificationNothingWaitsForTheNextOpening() {
        val write = Held(Spot.MID_WRITE).start()
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(emptyList<String>(), waitingForTheNextOpening())
    }

    @Test
    fun withNothingWrittenNothingWaitsForTheNextOpening() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val write = Held(Spot.FIRST_READ).start()
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(emptyList<String>(), waitingForTheNextOpening())
    }

    /** The screen is still there, but the person is in another app and no notification can reach them. */
    @Test
    fun aFailureNobodyCanSeeWaitsUntilTheScreenIsLookedAt() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val write = Held(Spot.MID_WRITE).start()
        write.drive.failWriteAtLba = 2_000
        write.letGo()
        waitUntil("the write to fail") { write.vm.uiState.value.hasError }
        val words = listOf(s(R.string.error_hardware_write) + " The drive may be partly written. Erase it before using it.")
        assertEquals(words, waitingForTheNextOpening())
        write.vm.onBackgroundedChanged(false)
        assertEquals("the screen says it", emptyList<String>(), waitingForTheNextOpening())
    }

    @Test
    fun aPickedFilesDrivePulledDuringTheFlushIsNotCalledWritten() {
        val write = Held(Spot.FLUSH).start()
        screens.leave(write.vm)
        write.drive.transportDead = true
        write.letGo()
        waitUntil("the foreground service to be stopped") { stops() == 1 }
        assertEquals(partlyWritten, results().single().text())
    }

    @Test
    fun aLaterWriteToTheSameDriveReplacesWhatTheFirstOneSaid() {
        for (notificationsOn in listOf(true, false)) {
            if (!notificationsOn) shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val first = Held(Spot.MID_WRITE).start()
            screens.leave(first.vm)
            first.letGo()
            waitUntil("the first write to be told") { if (notificationsOn) results().size == 1 else waitingForTheNextOpening().size == 1 }

            val second = Held(Spot.FIRST_READ)
            second.vm.start()
            second.waitUntilHeld()
            assertEquals("true until something is sent", if (notificationsOn) listOf(partlyWritten) else emptyList(), results().map { it.text() })
            second.letGo()
            waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }
            assertEquals("the drive is good now", emptyList<String>(), results().map { it.text() } + waitingForTheNextOpening())
        }
    }

    /** What the first write left stands until a later one has sent something, whatever becomes of that one. */
    @Test
    fun aSecondWriteThatNeverReachedTheDriveKeepsTheFirstOnesWarning() {
        for (notificationsOn in listOf(true, false)) for (thenLeft in listOf(true, false)) {
            val case = "notifications $notificationsOn, left $thenLeft"
            if (notificationsOn) allowNotifications() else shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val first = Held(Spot.MID_WRITE).start()
            screens.leave(first.vm)
            first.letGo()
            waitUntil("the first write to be told") { if (notificationsOn) results().size == 1 else waitingForTheNextOpening().size == 1 }

            val second = Held(Spot.FIRST_READ)
            // As the screen does when it appears.
            second.vm.onBackgroundedChanged(false)
            second.vm.start()
            second.waitUntilHeld()
            if (thenLeft) screens.leave(second.vm) else second.failTheRead = true
            second.letGo()
            waitUntil("the second write to end") { second.released == 1 && !KeepAlive.isHeld() }

            val said = results().map { it.text() } + waitingForTheNextOpening()
            assertTrue("$case: $said", partlyWritten in said)
            assertEquals("$case: the second one's own words beside it", if (thenLeft && notificationsOn) 2 else 1, said.size)
            manager.cancelAll()
            app.getSharedPreferences("writes", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun aGoodWriteTakesAwayTheResultOfOneThatSentNothing() {
        val first = Held(Spot.FIRST_READ).start()
        screens.leave(first.vm)
        first.letGo()
        waitUntil("the first write's result") { results().size == 1 }
        val second = Held(Spot.CHECK)
        second.vm.start()
        second.waitUntilHeld()
        second.letGo()
        waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }
        assertEquals(emptyList<String>(), results().map { it.text() })
    }

    @Test
    fun aFirstWriteThatReturnsWhileASecondConnectsIsStillToldWhenTheSecondFails() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val first = Held(Spot.MID_WRITE).start()
        screens.leave(first.vm)
        val second = Held(Spot.FIRST_READ)
        second.vm.start()
        second.waitUntilHeld()
        first.letGo()
        waitUntil("the first write to return") { first.released == 1 }
        shadowOf(Looper.getMainLooper()).idle()
        second.failTheRead = true
        second.letGo()
        waitUntil("the second write to fail") { second.vm.uiState.value.hasError }
        assertEquals(listOf(partlyWritten), waitingForTheNextOpening())
    }

    @Test
    fun aFirstWriteThatReturnsAfterTheDriveWasWrittenAgainSaysNothing() {
        val first = Held(Spot.FLUSH, download = true).start()
        screens.leave(first.vm)
        val second = Held(Spot.CHECK)
        second.vm.start()
        second.waitUntilHeld()
        first.letGo()
        waitUntil("the first write to return") { first.released == 1 }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the second write speaks for the drive", emptyList<String>(), results().map { it.text() })
        second.letGo()
        waitUntil("the second write to finish") { second.vm.uiState.value.isFinished }
    }

    @Test
    fun erasingTheDriveTakesTheWarningAway() {
        val write = Held(Spot.MID_WRITE).start()
        screens.leave(write.vm)
        write.letGo()
        waitUntil("the warning") { results().size == 1 }
        val erase = EraseViewModel(app, WriteGrant(device("/dev/bus/usb/001/002")), UsbFlasher(app, { Claim.Ok(BotDevice(write.drive)) {} }, write))
        erase.start()
        waitUntil("the erase to finish") { erase.uiState.value.isFinished }
        assertFalse(erase.uiState.value.stepText, erase.uiState.value.hasError)
        assertEquals(emptyList<String>(), results().map { it.text() })
    }

    /** What is stored for the running write, which a process that dies now leaves behind. */
    private fun stored() = app.getSharedPreferences("writes", Context.MODE_PRIVATE).all.values.toList()

    @Test
    fun theWordsForAProcessThatDiesAreStoredBeforeTheFirstByteAndFollowTheWrite() {
        val opening = Held(Spot.FIRST_READ).start()
        assertEquals("nothing sent, nothing to say", emptyList<Any>(), stored())
        opening.letGo()
        waitUntil("the write to finish") { opening.vm.uiState.value.isFinished }

        val writing = Held(Spot.MID_WRITE).start()
        assertEquals(listOf(partlyWritten), stored())
        writing.letGo()
        waitUntil("the write to finish") { writing.vm.uiState.value.isFinished }
        assertEquals("the screen said how it ended", emptyList<Any>(), stored())

        Held(Spot.CHECK).start()
        assertEquals(listOf("Stopped before the drive was checked. Erase it before using it."), stored())
    }

    @Test
    fun anEraseAfterAStopThatSentNothingIsRememberedWhileItRuns() {
        val write = Held(Spot.ERASE)
        write.eraseBeforeWriting()
        assertEquals(listOf("The drive may be partly erased. Erase it again."), stored())
        write.letGo()
        waitUntil("the erase to finish") { write.vm.uiState.value.isErased }
        assertEquals(emptyList<Any>(), stored())
    }

    @Test
    fun aRetryIsRememberedLikeAFirstWrite() {
        val write = Held(Spot.CHECK)
        write.drive.corruptReadAtLba = 5
        write.vm.start()
        write.waitUntilHeld()
        write.letGo()
        waitUntil("the check to fail") { write.vm.uiState.value.canRetry }
        assertEquals("the screen said how it ended", emptyList<Any>(), stored())
        write.vm.retryFlash()
        assertEquals("the failed image is still there until the retry's first byte", listOf(partlyWritten), stored())
        waitUntil("the retry to end") { write.vm.uiState.value.isFinished }
        assertEquals(listOf(listOf(partlyWritten), listOf(partlyWritten)), write.storedAtTheFirstByte.toList())
    }
}
