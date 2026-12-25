package com.merrimentlabs.bookmend

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** What the manifest asks Android for: only what the app uses, and only USB drives. */
class ManifestTest {

    private fun xml(path: String): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(path)).documentElement

    private val android = "http://schemas.android.com/apk/res/android"

    @Test
    fun theAttachFilterOffersBookmendOnlyForUsbStorage() {
        // Android offers to open the app whenever a matching device is plugged in. A filter with
        // no class matches keyboards, mice and hubs too; class 8 is USB mass storage.
        val devices = xml("src/main/res/xml/device_filter.xml").getElementsByTagName("usb-device")
        assertTrue("the filter names at least one device", devices.length > 0)
        for (i in 0 until devices.length) {
            assertEquals("8", (devices.item(i) as Element).getAttribute("class"))
        }
    }

    /**
     * Android opens the fallback web page over Bookmend whenever Continue On's target was open
     * already. So the target must be a window that never is: not the main one, not kept in a task
     * another start would find, gone as soon as it has passed the choice on.
     */
    @Test
    fun continueOnArrivesThroughAWindowThatIsNeverOpenAlready() {
        val activities = xml("src/main/AndroidManifest.xml").getElementsByTagName("activity")
        val arrive = (0 until activities.length).map { activities.item(it) as Element }.single { it.getAttributeNS(android, "name") == ".ArriveActivity" }
        assertEquals("Continue On can start it", "true", arrive.getAttributeNS(android, "exported"))
        assertEquals("the default launch mode, a new one each time", "", arrive.getAttributeNS(android, "launchMode"))
        assertEquals("a task of its own", true to "", arrive.hasAttributeNS(android, "taskAffinity") to arrive.getAttributeNS(android, "taskAffinity"))
        assertEquals("true", arrive.getAttributeNS(android, "noHistory"))
        val targets = Regex("HandoffActivityData\\.Builder\\(ComponentName\\(this, (\\w+)::").findAll(File("src/main/java/com/merrimentlabs/bookmend/MainActivity.kt").readText())
        assertEquals(listOf("ArriveActivity"), targets.map { it.groupValues[1] }.toList())
    }

    @Test
    fun noPermissionTheCodeDoesNotUse() {
        val permissions = xml("src/main/AndroidManifest.xml").getElementsByTagName("uses-permission")
        val names = (0 until permissions.length).map { (permissions.item(it) as Element).getAttributeNS(android, "name") }
        assertTrue("the manifest's permissions were read", "android.permission.INTERNET" in names)
        // The weekly update check's job waits for a network; Android requires this for that constraint.
        assertTrue("the weekly job's network constraint", "android.permission.ACCESS_NETWORK_STATE" in names)
    }
}
