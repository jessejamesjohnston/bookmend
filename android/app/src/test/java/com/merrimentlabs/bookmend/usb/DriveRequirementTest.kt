package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.ui.screens.formatCapacity
import com.merrimentlabs.bookmend.ui.screens.formatNeeded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * The drive size a screen asks for is the size the app accepts. Generated in
 * both directions around each image's boundary: every drive that must be
 * refused is shown with a smaller figure than the one asked for, every drive
 * that must be accepted with at least that figure, and a drive of the
 * suggested size is accepted even at the low end of what drives hold.
 */
class DriveRequirementTest {

    /** Image sizes from Google's live catalogs, including the ones closest to a drive size. */
    private val catalogImages = listOf(
        1_526_743_552L, 2_538_799_104L, 4_963_260_928L, 7_389_315_072L,
        7_820_313_088L, 7_820_362_240L, // Lenovo models just under 8 billion bytes
        9_523_261_952L, // ChromeOS Flex
        18_109_306_368L, // the largest Chromebook image
        19_069_493_760L, 19_230_966_272L, // Googlebooks
    )

    private val generatedImages = Random(11).let { r -> List(200) { 1L + r.nextLong(30_000_000_000L) } } +
        listOf(999_000_001L, 999_999_999L, 1_000_000_000L, 1_000_000_001L)

    /** A shown size back in bytes. */
    private fun number(shown: String): Double =
        if (shown.endsWith(" MB")) shown.removeSuffix(" MB").toDouble() * 1e6 else shown.removeSuffix(" GB").toDouble() * 1e9

    private fun drivesAround(minimum: Long) = listOf(-150_000_000L, -100_000_001L, -100_000_000L, -1L, 0L, 1L, 99_999_999L, 100_000_000L)
        .map { minimum + it }.filter { it > 0 }

    @Test
    fun aRefusedDriveIsAlwaysShownSmallerThanTheSizeAskedFor() {
        for (image in catalogImages + generatedImages) {
            val need = DriveRequirement(image)
            for (drive in drivesAround(need.minimumBytes).filterNot(need::fits)) {
                assertTrue("$drive for $image", number(formatCapacity(drive)) < number(formatNeeded(need)))
            }
        }
    }

    @Test
    fun anAcceptedDriveIsAlwaysShownAtLeastTheSizeAskedFor() {
        for (image in catalogImages + generatedImages) {
            val need = DriveRequirement(image)
            assertTrue("the image itself never needs less than its size", need.minimumBytes >= image)
            for (drive in drivesAround(need.minimumBytes).filter(need::fits)) {
                assertTrue("$drive for $image", number(formatCapacity(drive)) >= number(formatNeeded(need)))
            }
        }
    }

    @Test
    fun aDriveOfTheSuggestedSizeFitsEvenWhenItHoldsLessThanItsLabel() {
        for (image in catalogImages + generatedImages) {
            val need = DriveRequirement(image)
            val worstDrive = need.suggestedDriveGb * 1_000_000_000L * 93 / 100
            assertTrue("${need.suggestedDriveGb} GB for $image", need.fits(worstDrive))
        }
    }

    @Test
    fun theCatalogsSizesAskForTheDrivesPeopleBuy() {
        assertEquals(8L, DriveRequirement(4_963_260_928L).suggestedDriveGb)
        assertEquals("7.9 GB", formatNeeded(DriveRequirement(7_820_313_088L)))
        assertEquals(16L, DriveRequirement(7_820_313_088L).suggestedDriveGb)
        assertEquals(16L, DriveRequirement(9_523_261_952L).suggestedDriveGb)
        assertEquals(32L, DriveRequirement(18_109_306_368L).suggestedDriveGb)
        assertEquals(32L, DriveRequirement(19_230_966_272L).suggestedDriveGb)
        assertFalse("a drive sold as 8 GB holding 7.8 billion bytes", DriveRequirement(7_820_313_088L).fits(7_800_000_000L))
        assertEquals("7.8 GB", formatCapacity(7_899_999_999L))
        assertEquals("16 GB", formatCapacity(16_000_000_000L))
        assertEquals("2 GB", formatNeeded(DriveRequirement(2_000_000_000L)))
        assertEquals("1 GB", formatNeeded(DriveRequirement(999_500_000L)))
        assertEquals("999 MB", formatCapacity(999_999_999L))
    }
}
