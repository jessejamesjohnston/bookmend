package com.merrimentlabs.bookmend.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.os.Parcelable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Which interface and pipes a drive is spoken to through. */
@RunWith(RobolectricTestRunner::class)
class BulkOnlyPipesTest {

    private fun endpoint(address: Int, type: Int): UsbEndpoint = ReflectionHelpers.callConstructor(
        UsbEndpoint::class.java,
        ClassParameter.from(Int::class.javaPrimitiveType, address),
        ClassParameter.from(Int::class.javaPrimitiveType, type),
        ClassParameter.from(Int::class.javaPrimitiveType, 512),
        ClassParameter.from(Int::class.javaPrimitiveType, 0),
    )

    private val bulkIn get() = endpoint(0x81, UsbConstants.USB_ENDPOINT_XFER_BULK)
    private val bulkOut get() = endpoint(0x02, UsbConstants.USB_ENDPOINT_XFER_BULK)
    private val interruptIn get() = endpoint(0x83, UsbConstants.USB_ENDPOINT_XFER_INT)

    private fun usbInterface(id: Int, cls: Int, protocol: Int, vararg endpoints: UsbEndpoint): UsbInterface =
        ReflectionHelpers.callConstructor(
            UsbInterface::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, id),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(String::class.java, null),
            ClassParameter.from(Int::class.javaPrimitiveType, cls),
            ClassParameter.from(Int::class.javaPrimitiveType, 6),
            ClassParameter.from(Int::class.javaPrimitiveType, protocol),
        ).also { it.javaClass.getDeclaredMethod("setEndpoints", Array<Parcelable>::class.java).apply { isAccessible = true }.invoke(it, endpoints.map { e -> e as Parcelable }.toTypedArray()) }

    private val storage = UsbConstants.USB_CLASS_MASS_STORAGE

    @Test
    fun aBulkOnlyInterfaceWithABulkPipeEachWayIsChosen() {
        val drive = usbInterface(0, storage, 0x50, interruptIn, bulkIn, bulkOut)
        val pipes = bulkOnlyPipes(listOf(drive))!!
        assertSame(drive, pipes.usbInterface)
        assertEquals(0x81, pipes.inward.address)
        assertEquals(0x02, pipes.outward.address)
    }

    @Test
    fun otherInterfacesAndProtocolsArePassedOver() {
        val hid = usbInterface(0, UsbConstants.USB_CLASS_HID, 0x50, bulkIn, bulkOut)
        val uas = usbInterface(1, storage, 0x62, bulkIn, bulkOut)
        val bulkOnly = usbInterface(2, storage, 0x50, bulkIn, bulkOut)
        assertSame(bulkOnly, bulkOnlyPipes(listOf(hid, uas, bulkOnly))!!.usbInterface)
    }

    @Test
    fun withoutABulkPipeEachWayThereIsNoDrive() {
        assertNull(bulkOnlyPipes(listOf(usbInterface(0, storage, 0x50, bulkIn, interruptIn))))
        assertNull(bulkOnlyPipes(listOf(usbInterface(0, storage, 0x50, bulkOut))))
        assertNull(bulkOnlyPipes(emptyList()))
    }

    @Test
    fun theUasSettingOfTheSameInterfaceIsFoundAndNoOther() {
        val bulkOnly = usbInterface(0, storage, 0x50, bulkIn, bulkOut)
        val uas = usbInterface(0, storage, 0x62, bulkIn, bulkOut)
        assertSame(uas, uasAlternate(listOf(bulkOnly, uas), bulkOnly))
        assertNull(uasAlternate(listOf(bulkOnly), bulkOnly))
        assertNull("another interface's", uasAlternate(listOf(bulkOnly, usbInterface(1, storage, 0x62, bulkIn, bulkOut)), bulkOnly))
    }
}
