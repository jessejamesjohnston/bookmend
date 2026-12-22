package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.ui.screens.EveryWriteReturns
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.EraseScreen
import com.merrimentlabs.bookmend.ui.screens.FlashScreen
import com.merrimentlabs.bookmend.usb.ExpectedDigest
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.fake.BytesSource
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.fake.sha1Hex
import com.merrimentlabs.bookmend.usb.fake.zipOf
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow

/**
 * The write and erase screens: progress, stopping, the check, the reset after a stop, a pulled
 * drive, and the way back from each ending. Split from [ScreensTest], which covers the choosing
 * steps and the walk through the wizard.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class WriteScreensTest {
    @get:Rule(order = 0) val writes = EveryWriteReturns()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg args: Any) = context.getString(id, *args)

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            BookmendTheme() {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }

    /**
     * Draws the screen for real (so drawing code runs and counts) and saves it
     * under build/outputs/roborazzi, where the README's screenshots come from.
     */
    private fun capture(name: String) =
        compose.onRoot().captureRoboImage(
            "build/outputs/roborazzi/$name.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
        )

    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java).also {
        org.robolectric.util.ReflectionHelpers.setField(it, "mName", "/dev/bus/usb/001/002")
    }

    @Test
    fun aGoodEraseSaysTheDriveIsClear() {
        val drive = FakeMassStorage(65_536)
        show { EraseScreen({ WriteGrant(device) }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(drive), BytesSource(ByteArray(0), false)) }) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.erase_success)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.erase_success_detail)).assertExists()
    }

    @Test
    fun backAfterAnEraseGoesToTheStart() {
        var finished = 0
        val drive = FakeMassStorage(65_536)
        show { EraseScreen({ WriteGrant(device) }, onFinish = { finished++ }, flasher = { app -> UsbFlasher(app, FakeDriveConnector(drive), BytesSource(ByteArray(0), false)) }) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.erase_success)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, finished)
    }
    @Test
    fun aFinishedFlashShowsTheGuide() {
        val image = diskImage(100_000)
        val zip = zipOf("image.bin" to image)
        val request = FlashRequest(WriteGrant(device), ImageToWrite.Download("https://x/r.zip", ExpectedDigest.sha1(sha1Hex(zip)), image.size.toLong()), DeviceFamily.CHROMEBOOK, "Acer Chromebook 514")
        show {
            FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(zip, true)) })
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_verified_chip)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.guide_title, s(R.string.guide_device_chromebook))).assertExists()
        capture("ready")
    }

    @Test
    fun aFailedFlashOffersTheWayBack() {
        var home = false
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.zip"), DeviceFamily.CHROMEBOOK, null)
        show {
            FlashScreen({ request }, onFinish = { home = true }, flasher = { app ->
                UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096).apply { failWriteAtLba = 0 }), BytesSource(diskImage(100_000), false))
            })
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.action_back_to_home)).performClick()
        assertTrue(home)
    }

    @Test
    fun aWriteUnderWayShowsHowFarItHasGot() {
        // A file that arrives steadily up to 40%, then waits until the test is
        // done, so the picture shows a write under way (the README's flashing.png comes from here).
        val image = diskImage(4_000_000)
        val stopAt = image.size * 4 / 10
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val steady = object : com.merrimentlabs.bookmend.usb.ImageSourceOpener {
            override fun open(url: String, onStep: (String) -> Unit) = com.merrimentlabs.bookmend.usb.SourceResult.Ok(
                com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                    var at = 0
                    override fun read(): Int = -1
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        while (at >= stopAt) {
                            if (done.get()) throw java.io.IOException("test over")
                            Thread.sleep(20)
                        }
                        Thread.sleep(30)
                        val n = minOf(len, 16 * 1024, stopAt - at)
                        System.arraycopy(image, at, b, off, n)
                        at += n
                        return n
                    }
                }, image.size.toLong(), isZip = false)
            )
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(16_384)), steady) }) }
        val shares = (20..40).map { s(R.string.flash_progress_percent, it) }
        try {
            compose.waitUntil(10_000) { shares.any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
            compose.onNodeWithText(s(R.string.step_writing_usb)).assertExists()
            compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).assertExists()
            capture("flashing")
        } finally {
            done.set(true)
        }
    }

    @Test
    fun aWriteInProgressShowsItsProgressAndCanBeStopped() {
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        // A download that trickles until the test is done, then drops for good,
        // so no flash outlives the test.
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val stall = object : com.merrimentlabs.bookmend.usb.ImageSourceOpener {
            override fun open(url: String, onStep: (String) -> Unit) = com.merrimentlabs.bookmend.usb.SourceResult.Ok(
                com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                    override fun read(): Int = read(ByteArray(1), 0, 1)
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (done.get()) throw java.io.IOException("test over")
                        Thread.sleep(20); b[off] = 0; return 1
                    }
                }, -1, isZip = false)
            )
        }
        compose.mainClock.autoAdvance = false
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), stall) }) }
        compose.mainClock.advanceTimeBy(500)
        repeat(30) { compose.mainClock.advanceTimeByFrame() }
        // Stopping erases the drive, so it asks first (KeyboardTest checks that Cancel has focus).
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).performClick()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()
        compose.onNodeWithText(s(R.string.drive_cancel)).performClick()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.step_writing_usb)).assertExists()
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).performClick()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        // The button and the dialog's confirm share one name; this is the dialog's.
        compose.onNode(hasText(s(R.string.flash_stop_confirm)) and hasAnyAncestor(isDialog())).performClick()
        val deadline = System.currentTimeMillis() + 10_000
        while (compose.onAllNodesWithText(s(R.string.flash_reset_success)).fetchSemanticsNodes().isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            compose.mainClock.advanceTimeByFrame()
        }
        done.set(true)
        compose.onNodeWithText(s(R.string.flash_reset_success)).assertExists()
        // The drive is now blank: its badge is read out as erased, never as ready.
        compose.onNodeWithContentDescription("Erased").assertExists()
        compose.onNodeWithContentDescription(s(R.string.flash_success_icon)).assertDoesNotExist()
    }

    @Test
    fun backOrEscapeMidWriteAsksBeforeAbandoningTheDrive() {
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val stall = object : com.merrimentlabs.bookmend.usb.ImageSourceOpener {
            override fun open(url: String, onStep: (String) -> Unit) = com.merrimentlabs.bookmend.usb.SourceResult.Ok(
                com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                    override fun read(): Int = read(ByteArray(1), 0, 1)
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (done.get()) throw java.io.IOException("test over")
                        Thread.sleep(20); b[off] = 0; return 1
                    }
                }, -1, isZip = false)
            )
        }
        var finished = 0
        compose.mainClock.autoAdvance = false
        show { FlashScreen({ request }, onFinish = { finished++ }, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), stall) }) }
        compose.mainClock.advanceTimeBy(500)
        // Back (and Escape, which the activity turns into Back) must not leave a half-written drive.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()
        assertEquals(0, finished)
        compose.onNodeWithText(s(R.string.drive_cancel)).performClick()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText(s(R.string.step_writing_usb)).assertExists()
        done.set(true)
    }

    @Test
    fun backOnTheFinishedScreenGoesToTheStart() {
        val image = diskImage(100_000)
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        var finished = 0
        show { FlashScreen({ request }, onFinish = { finished++ }, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(image, false)) }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, finished)
    }

    @Test
    fun aBadCheckOffersATryAgainThatWorks() {
        val image = diskImage(100_000)
        val drive = FakeMassStorage(4096).apply { corruptReadAtLba = 3 }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(drive), BytesSource(image, false)) }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_retry)).fetchSemanticsNodes().isNotEmpty() }
        drive.corruptReadAtLba = null
        compose.onNodeWithText(s(R.string.flash_retry)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_checked_chip)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theCheckCanBeSkipped() {
        val image = diskImage(400_000)
        val drive = FakeMassStorage(4096)
        // Reads crawl, so the check is still running when Skip is tapped.
        val slowReads = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10) Thread.sleep(40)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show {
            FlashScreen({ request }, onFinish = {}, flasher = { app ->
                UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowReads)) {} }, BytesSource(image, false))
            })
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_skip_verification)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.flash_skip_verification)).performClick()
        // A picked file: the words say what is known, that the file is on the drive.
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_success_file)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aStopQuestionStillOpenWhenWritingFinishesIsAnsweredOnTheCheck() {
        // The person asked to stop, but the write finished first: the question closes, the drive
        // keeps its image, and the check says why there is nothing to stop.
        val image = diskImage(1_000_000)
        val drive = FakeMassStorage(4096)
        val slow = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && (buffer[15].toInt() == FakeMassStorage.OP_WRITE10 || buffer[15].toInt() == FakeMassStorage.OP_READ10)) Thread.sleep(60)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show {
            FlashScreen({ request }, onFinish = {}, flasher = { app ->
                UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slow)) {} }, BytesSource(image, false))
            })
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.step_writing_usb)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()

        compose.waitUntil(20_000) { compose.onAllNodesWithText(s(R.string.flash_skip_verification)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        compose.onNodeWithText("Writing finished, so there's nothing to stop. The drive is being checked.").assertExists()

        compose.waitUntil(30_000) { compose.onAllNodesWithText(s(R.string.flash_checked_chip)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the drive keeps its image", drive.read(0, 512).contentEquals(image.copyOf(512)))
    }

    @Test
    fun backDuringTheCheckWaitsAndNeverErasesTheDrive() {
        val image = diskImage(400_000)
        val drive = FakeMassStorage(4096)
        val slowReads = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
            override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                if (length == 31 && buffer[15].toInt() == FakeMassStorage.OP_READ10) Thread.sleep(40)
                return drive.bulkOut(buffer, length, timeoutMs)
            }
            override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
        }
        var finished = 0
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show {
            FlashScreen({ request }, onFinish = { finished++ }, flasher = { app ->
                UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowReads)) {} }, BytesSource(image, false))
            })
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_skip_verification)).fetchSemanticsNodes().isNotEmpty() }

        // Back, Escape and Close all arrive as Back.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.flash_check_back_waits)).assertExists()
        assertEquals("Back waits for the check", 0, finished)

        compose.waitUntil(20_000) { compose.onAllNodesWithText(s(R.string.flash_checked_chip)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("the drive still holds the image", drive.read(0, 512).contentEquals(image.copyOf(512)))
    }

    @Test
    fun theStopQuestionLeftOpenDoesNotComeBackOnTheRetry() {
        val image = diskImage(400_000)
        val drive = FakeMassStorage(4096).apply { corruptReadAtLba = 3 }
        val gate = java.util.concurrent.CountDownLatch(1)
        val retryGate = java.util.concurrent.CountDownLatch(1)
        var opens = 0
        // Each write waits partway until the test lets it go.
        val source = com.merrimentlabs.bookmend.usb.ImageSourceOpener { _, _ ->
            val first = opens++ == 0
            com.merrimentlabs.bookmend.usb.SourceResult.Ok(com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                var pos = 0
                var reads = 0
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (reads++ == 1) (if (first) gate else retryGate).await()
                    if (pos >= image.size) return -1
                    val n = minOf(len, image.size - pos, 64 * 1024)
                    System.arraycopy(image, pos, b, off, n); pos += n; return n
                }
            }, image.size.toLong(), isZip = false))
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(drive), source) }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.step_writing_usb)).fetchSemanticsNodes().isNotEmpty() }

        // Back mid-write opens the question; it is left unanswered while the write goes on and its check fails.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertExists()
        gate.countDown()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_retry)).fetchSemanticsNodes().isNotEmpty() }
        drive.corruptReadAtLba = null
        compose.onNodeWithText(s(R.string.flash_retry)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.step_writing_usb)).fetchSemanticsNodes().isNotEmpty() }

        // The retry is writing, and nobody has pressed anything since.
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        retryGate.countDown()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.flash_checked_chip)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
    }

    /** A drive whose writes crawl, so an erase is still running when the test acts. */
    private fun slowWrites(drive: FakeMassStorage) = object : com.merrimentlabs.bookmend.usb.bot.BulkTransport {
        override fun bulkOut(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
            if (length == 31 && buffer[15].toInt() == 0x2A) Thread.sleep(30)
            return drive.bulkOut(buffer, length, timeoutMs)
        }
        override fun bulkIn(buffer: ByteArray, length: Int, timeoutMs: Int) = drive.bulkIn(buffer, length, timeoutMs)
    }

    @Test
    fun backDuringAnEraseSaysItIsFinishing() {
        var finished = 0
        val drive = FakeMassStorage(65_536)
        show {
            EraseScreen({ WriteGrant(device) }, onFinish = { finished++ }, flasher = { app ->
                UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowWrites(drive))) {} }, BytesSource(ByteArray(0), false))
            })
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.erase_do_not_remove)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.erase_back_waits)).assertExists()
        assertEquals(0, finished)
        compose.waitUntil(20_000) { compose.onAllNodesWithText(s(R.string.erase_success)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun backDuringTheResetAfterAStopSaysItIsFinishing() {
        val drive = FakeMassStorage(65_536)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val stall = com.merrimentlabs.bookmend.usb.ImageSourceOpener { _, _ ->
            com.merrimentlabs.bookmend.usb.SourceResult.Ok(com.merrimentlabs.bookmend.usb.OpenedSource(object : java.io.InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (done.get()) throw java.io.IOException("test over")
                    Thread.sleep(20); return 1
                }
            }, -1, isZip = false))
        }
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show {
            FlashScreen({ request }, onFinish = {}, flasher = { app ->
                UsbFlasher(app, { com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(slowWrites(drive))) {} }, stall)
            })
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_cancel_and_reset)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.flash_cancel_and_reset)).performClick()
        compose.onNode(hasText(s(R.string.flash_stop_confirm)) and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.flash_step_erasing)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.erase_back_waits)).assertExists()
        compose.onNodeWithText(s(R.string.flash_stop_title)).assertDoesNotExist()
        done.set(true)
        compose.waitUntil(20_000) { compose.onAllNodesWithText(s(R.string.flash_reset_success)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun onARebuiltEraseScreenCloseGoesWhereItsLabelSays() {
        var startedOver = 0
        var driveStep = 0
        show { EraseScreen({ null }, onFinish = { startedOver++ }, onChooseDriveAgain = { driveStep++ }) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, startedOver)
        assertEquals(0, driveStep)
    }

    @Test
    fun aDriveThatWasUnpluggedLeadsOnlyToTheDriveStep() {
        var drives = 0
        var retries = 0
        show {
            androidx.compose.foundation.layout.Column {
                com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                    com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = s(R.string.error_drive_unplugged), isFinished = true, hasError = true, needsNewDrive = true),
                    null, onRetry = { retries++ }, onFinish = {}, onChooseDrive = { drives++ }
                )
            }
        }
        compose.onNodeWithText(s(R.string.flash_retry)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.interrupted_choose_drive)).performClick()
        assertEquals(1, drives)
        assertEquals(0, retries)
    }

    @Test
    fun backWhileStoppingSaysOnlyThatTheWriteIsStopping() {
        // Before the write answers, nobody knows whether the drive gets erased.
        show { androidx.compose.foundation.layout.Column { com.merrimentlabs.bookmend.ui.screens.EraseProgress(0f, { 0f }, backPressed = true, stopping = true) } }
        compose.onNodeWithText(s(R.string.flash_stopping_back_waits)).assertExists()
        compose.onNodeWithText(s(R.string.erase_back_waits)).assertDoesNotExist()
    }

    @Test
    fun anEraseRefusedForAnotherDriveLeadsToTheDriveStep() {
        // The drive at the held port isn't the one held for: the erase-only screen says so and
        // leads to the drive step, where the drive is named and held for again.
        var drives = 0
        val other = object : com.merrimentlabs.bookmend.usb.DriveConnector {
            override fun connect(device: UsbDevice) = com.merrimentlabs.bookmend.usb.Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(FakeMassStorage(4096))) {}
            override fun deviceAt(path: String, held: UsbDevice) = com.merrimentlabs.bookmend.usb.DeviceNow(held, 0x0951, 0x1666, null)
        }
        show { EraseScreen({ WriteGrant(device) }, onFinish = {}, onChooseDriveAgain = { drives++ }, flasher = { app -> UsbFlasher(app, other, BytesSource(ByteArray(0), false)) }) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.error_drive_changed)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(s(R.string.interrupted_choose_drive)).performClick()
        assertEquals(1, drives)
    }

    @Test
    fun aFailedCheckOffersAnotherDriveThroughTheDriveStep() {
        var drives = 0
        show {
            androidx.compose.foundation.layout.Column {
                com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                    com.merrimentlabs.bookmend.ui.screens.FlashUiState(isFinished = true, hasError = true, canRetry = true), null, {}, {}, onChooseDrive = { drives++ }
                )
            }
        }
        compose.onNodeWithText(s(R.string.flash_retry)).assertExists()
        compose.onNodeWithText(s(R.string.flash_choose_other_drive)).performClick()
        assertEquals(1, drives)
    }

    @Test
    fun withNoGuideTheChipKeepsItsDistanceFromTheButton() {
        // A picked file shows no recovery guide; the chip used to sit on the button.
        show {
            androidx.compose.foundation.layout.Column {
                com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                    com.merrimentlabs.bookmend.ui.screens.FlashUiState(isFinished = true, verification = UsbFlasher.Verification.WRITE_VERIFIED), null, {}, {}
                )
            }
        }
        val chip = compose.onNodeWithText(s(R.string.flash_checked_chip)).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText(s(R.string.action_back_to_home)).fetchSemanticsNode().boundsInRoot
        val gap = with(compose.density) { (button.top - chip.bottom).toDp() }
        assertTrue("gap $gap", gap >= 16.dp)
    }

    @Test
    fun aCheckedDownloadWithNoFamilyEndsReadyWithNoKeyGuide() {
        // A ChromeOS Flex installer: checked against Google's checksum, and no Chromebook recovery keys to press.
        show {
            com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = s(R.string.flash_success_verified), isFinished = true, verification = UsbFlasher.Verification.AUTHENTIC), null, {}, {}
            )
        }
        compose.onNodeWithText(s(R.string.flash_success_verified)).assertExists()
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertExists()
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertExists()
        compose.onNodeWithText(s(R.string.guide_keys_chromebook)).assertDoesNotExist()
        compose.onNodeWithText(s(R.string.guide_insert)).assertDoesNotExist()
    }

    @Test
    fun aStopThatCouldntEraseOffersTheErase() {
        var erase = 0
        show {
            com.merrimentlabs.bookmend.ui.screens.FinishedLayout(
                com.merrimentlabs.bookmend.ui.screens.FlashUiState(stepText = "Couldn't erase the drive after the stop. It may be write-protected, busy, or unplugged. The drive may be partly written. Erase it again.", isFinished = true, hasError = true, offersErase = true),
                null, onRetry = {}, onFinish = {}, onEraseDrive = { erase++ }
            )
        }
        compose.onNodeWithText(s(R.string.menu_erase_drive)).performClick()
        assertEquals(1, erase)
        compose.onNodeWithText(s(R.string.action_back_to_home)).assertExists()
    }

    @Test
    fun aFileThatDeclaredNoSizeIsCheckedOnlyAsFarAsItWasRead() {
        show { com.merrimentlabs.bookmend.ui.screens.VerificationChip(UsbFlasher.Verification.WRITE_VERIFIED, sizeKnown = false) }
        compose.onNodeWithText("Every byte read matches the drive").assertExists()
        compose.onNodeWithText(s(R.string.flash_checked_chip)).assertDoesNotExist()
    }

    @Test
    fun aSkippedCheckSaysOnlyTheDownloadMatched() {
        // Only the download was compared with Google's checksum, so the chip says so; a checked drive's chip says the drive matches.
        show { com.merrimentlabs.bookmend.ui.screens.VerificationChip(UsbFlasher.Verification.CHECKSUM_ONLY) }
        compose.onNodeWithText(s(R.string.flash_download_verified_chip)).assertExists()
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertDoesNotExist()
    }

    @Test
    fun aCheckedCatalogDriveSaysItMatchesGoogle() {
        show { com.merrimentlabs.bookmend.ui.screens.VerificationChip(UsbFlasher.Verification.AUTHENTIC) }
        compose.onNodeWithText(s(R.string.flash_verified_chip)).assertExists()
    }

    @Test
    fun startingAWriteRemembersThatItAskedAboutNotifications() {
        // The write sheet tells "Android will ask" from "refused for good" by this record.
        assertTrue(!NotificationAsk.askedBefore(context))
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), null, null)
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(4096)), BytesSource(diskImage(100_000), false)) }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(NotificationAsk.askedBefore(context))
    }

    @Test
    fun onARebuiltScreenCloseGoesWhereItsLabelSays() {
        // The top bar's Close is labeled "Start over" and, like Back and Escape, arrives as Back.
        var startedOver = 0
        var driveStep = 0
        show { FlashScreen({ null }, onFinish = { startedOver++ }, onChooseDriveAgain = { driveStep++ }) }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, startedOver)
        assertEquals(0, driveStep)
    }

    @Test
    fun eraseRendersAndReportsADriveItCannotOpen() {
        show { EraseScreen({ WriteGrant(device) }, onFinish = {}) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(s(R.string.action_back_to_home)).fetchSemanticsNodes().isNotEmpty() }
    }
}
