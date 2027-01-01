package com.merrimentlabs.bookmend.ui

import org.junit.Assert.assertEquals
import com.merrimentlabs.bookmend.ui.screens.HoldToConfirmButton
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.merrimentlabs.bookmend.ui.screens.EveryWriteReturns
import com.merrimentlabs.bookmend.usb.fake.diskImage
import com.merrimentlabs.bookmend.usb.ImageToWrite
import com.merrimentlabs.bookmend.usb.WriteGrant
import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.DeviceFamily
import com.merrimentlabs.bookmend.ui.screens.FlashScreen
import com.merrimentlabs.bookmend.ui.screens.MorphingSuccessBadge
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import com.merrimentlabs.bookmend.usb.ImageSourceOpener
import com.merrimentlabs.bookmend.usb.OpenedSource
import com.merrimentlabs.bookmend.usb.SourceResult
import com.merrimentlabs.bookmend.usb.UsbFlasher
import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.content.Context
import android.hardware.usb.UsbDevice
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TestName
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow

/**
 * With Android's "Remove animations" on (animator duration scale 0), nothing
 * on screen moves: two frames seconds apart are the same picture. Each case
 * also runs at normal scale and must differ there, which proves the
 * comparison can see motion at all.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class ReducedMotionTest {

    /** Compose reads the platform scale through this; the test sets it directly. */
    private class Scale(var factor: Float) : MotionDurationScale {
        override val scaleFactor: Float get() = factor
    }

    private val scale = Scale(1f)

    @get:Rule(order = 0) val writes = EveryWriteReturns()
    @get:Rule(order = 1) val compose = createComposeRule(effectContext = scale)
    @get:Rule val test = TestName()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)
    private val release = CountDownLatch(1)

    @After fun releaseTheDownload() = release.countDown()

    private fun animations(on: Boolean) {
        scale.factor = if (on) 1f else 0f
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale.factor)
    }

    private fun show(content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            BookmendTheme() { Surface(color = MaterialTheme.colorScheme.background) { content() } }
        }
    }

    private var frames = 0

    /** Renders the screen as it is now; frames compare by their PNG bytes. */
    private fun frame(): ByteArray {
        val file = File("build/outputs/reduced-motion/${test.methodName}-${frames++}.png")
        compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        return file.readBytes()
    }

    /** Frames a moment after [settle] ms and again [gap] ms later: true when they are the same picture. */
    private fun sameAfter(settle: Long, gap: Long): Boolean {
        compose.mainClock.advanceTimeBy(settle)
        val first = frame()
        compose.mainClock.advanceTimeBy(gap)
        return first.contentEquals(frame())
    }

    @Test
    fun theEraseHoldTakesItsWholeTimeWithAnimationsOff() {
        animations(on = false)
        var confirmed = 0
        show { HoldToConfirmButton(label = "Hold", holdingLabel = "Holding", onConfirm = { confirmed++ }) }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Hold").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("a second is not a whole hold", 0, confirmed)
        compose.mainClock.advanceTimeBy(400)
        assertEquals(1, confirmed)
    }

    private val stalled = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * A download that delivers a third of the image, slowly enough for the
     * write to report progress, then waits until the test ends.
     */
    private val head = diskImage(1024)

    private val stalledDownload = ImageSourceOpener { _, _ ->
        val total = 12L * 1024 * 1024
        var served = 0L
        SourceResult.Ok(OpenedSource(object : InputStream() {
            override fun read(): Int = throw IOException("single bytes are not used")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served >= total / 3) {
                    stalled.set(true)
                    release.await()
                    throw IOException("test over")
                }
                Thread.sleep(15)
                val n = minOf(len.toLong(), total / 3 - served).toInt()
                // It starts like a recovery image, as a picked file must.
                for (i in 0 until n) if (served + i < head.size) b[off + i] = head[(served + i).toInt()]
                served += n
                return n
            }
        }, total, isZip = false))
    }

    private fun showStalledFlash() {
        val request = FlashRequest(WriteGrant(device), ImageToWrite.LocalFile("content://test/r.bin"), DeviceFamily.CHROMEBOOK, null)
        show { FlashScreen({ request }, onFinish = {}, flasher = { app -> UsbFlasher(app, FakeDriveConnector(FakeMassStorage(32_768)), stalledDownload) }) }
        // Wait for the write to report some progress and reach the stall, after which nothing changes.
        val deadline = System.currentTimeMillis() + 20_000
        while (!(stalled.get() && compose.onAllNodesWithText("0%").fetchSemanticsNodes().isEmpty())) {
            check(System.currentTimeMillis() < deadline) { "the write never reached the stall" }
            Thread.sleep(20)
            compose.mainClock.advanceTimeByFrame()
        }
    }

    @Test
    fun theSuccessBadgeIsStillWithAnimationsOff() {
        animations(on = false)
        show { MorphingSuccessBadge(contentDescription = null) }
        assertTrue("the badge moved", sameAfter(settle = 16, gap = 2_000))
    }

    @Test
    fun theSuccessBadgeMovesWithAnimationsOn() {
        animations(on = true)
        show { MorphingSuccessBadge(contentDescription = null) }
        assertFalse("the comparison can't see motion", sameAfter(settle = 16, gap = 2_000))
    }

    @Test
    fun theWriteScreenIsStillWithAnimationsOff() {
        animations(on = false)
        showStalledFlash()
        assertTrue("the write screen moved", sameAfter(settle = 1_000, gap = 3_000))
    }

    @Test
    fun theWriteScreenMovesWithAnimationsOn() {
        animations(on = true)
        showStalledFlash()
        assertFalse("the comparison can't see motion", sameAfter(settle = 1_000, gap = 3_000))
    }
}
