package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.usb.fake.FakeDriveConnector
import com.merrimentlabs.bookmend.usb.fake.FakeMassStorage
import android.hardware.usb.UsbDevice
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
class DriveInspectorTest {

    private val device: UsbDevice = Shadow.newInstanceOf(UsbDevice::class.java)

    @Test
    fun aDriveReportsItsSizeAndIsReleased() = runTest {
        val connector = FakeDriveConnector(FakeMassStorage(totalSectors = 62_500_000))
        val size = DriveInspector(connector, StandardTestDispatcher(testScheduler), sectorSizeMessage = "sectors").capacity(device)
        assertEquals(DriveSize.Known(32_000_000_000), size)
        assertEquals(1, connector.releases)
    }

    @Test
    fun onlyAReadThePersonAskedForOpensTheDriveAsSelected() = runTest {
        // A port reset may happen only on a selected open; the reads the app starts on its own never ask for one.
        val calls = mutableListOf<String>()
        val drive = FakeMassStorage(totalSectors = 62_500_000)
        val connector = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim { calls += "plain"; return Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(drive)) {} }
            override fun connectSelected(device: UsbDevice): Claim { calls += "selected"; return Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(drive)) {} }
        }
        val inspector = DriveInspector(connector, StandardTestDispatcher(testScheduler), sectorSizeMessage = "")
        inspector.capacity(device)
        inspector.capacity(device, selected = true)
        assertEquals(listOf("plain", "selected"), calls)
    }

    @Test
    fun aUasDriveIsNotOpenedUntilThePersonSelectsIt() = runTest {
        // Plug-in, or a return to the app with "Always allow": a drive with a UAS setting is left
        // to the system until it is selected, then opened as selected (where a port reset may be made).
        val calls = mutableListOf<String>()
        val drive = FakeMassStorage(totalSectors = 62_500_000)
        val connector = object : DriveConnector {
            override fun connect(device: UsbDevice): Claim { calls += "plain"; return Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(drive)) {} }
            override fun connectSelected(device: UsbDevice): Claim { calls += "selected"; return Claim.Ok(com.merrimentlabs.bookmend.usb.bot.BotDevice(drive)) {} }
        }
        val inspector = DriveInspector(connector, StandardTestDispatcher(testScheduler), sectorSizeMessage = "", offersUas = { true })
        assertEquals(DriveSize.AwaitingSelection, inspector.capacity(device))
        assertEquals("nothing was opened", emptyList<String>(), calls)
        assertEquals(DriveSize.Known(32_000_000_000), inspector.capacity(device, selected = true))
        assertEquals(listOf("selected"), calls)
    }

    @Test
    fun readingTheSizeSendsNothingButCapacityQuestions() = runTest {
        // The drive step reads sizes without a tap; that read must never write or change the drive.
        val drive = FakeMassStorage(totalSectors = 62_500_000)
        DriveInspector(FakeDriveConnector(drive), StandardTestDispatcher(testScheduler), sectorSizeMessage = "sectors").capacity(device)
        val readCapacity = setOf(0x25, 0x9E)
        assertEquals("only READ CAPACITY was sent: ${drive.commands}", emptyList<Int>(), drive.commands.map { it.first }.filterNot { it in readCapacity })
        assertEquals(0L, drive.sectorsWritten)
    }

    @Test
    fun aDriveThatWontSayIsUnknown() = runTest {
        val connector = FakeDriveConnector(FakeMassStorage(totalSectors = 64).apply { capacityFails = true })
        assertEquals(DriveSize.Unknown, DriveInspector(connector, StandardTestDispatcher(testScheduler), sectorSizeMessage = "sectors").capacity(device))
        assertEquals(1, connector.releases)
    }

    @Test
    fun aDriveThatCantBeOpenedSaysWhy() = runTest {
        val inspector = DriveInspector({ Claim.Failed("busy") }, StandardTestDispatcher(testScheduler), sectorSizeMessage = "sectors")
        assertEquals(DriveSize.Unusable("busy"), inspector.capacity(device))
    }
}
