package com.merrimentlabs.bookmend.ui

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.ui.screens.DrivePicker
import com.merrimentlabs.bookmend.ui.theme.BookmendTheme
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The drive step's "Plug in a USB drive" screen sits in the middle of the window at the house
 * laptop sizes, a wider one, and a wide window short enough to put actions beside the content
 * (the drive step has none, so nothing may be reserved for them).
 */
@RunWith(RobolectricTestRunner::class)
class DriveStepCenteredTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun centered() {
        compose.setContent {
            BookmendTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    DrivePicker(emptyList(), null, null, false, null, false, {}, {}, {}, {})
                }
            }
        }
        val root = compose.onRoot().getBoundsInRoot()
        val rootCenter = (root.left + root.right) / 2
        for (text in listOf(R.string.drive_empty_title, R.string.drive_title)) {
            val bounds = compose.onNodeWithText(context.getString(text)).getBoundsInRoot()
            // The empty state's own line is centered; the title starts at the column's edge, so the
            // column's middle is the title's left edge plus half the column (at most 600 dp, less 24 dp padding each side).
            if (text == R.string.drive_empty_title) {
                val middle = (bounds.left + bounds.right) / 2
                assertTrue("$text: middle $middle, window middle $rootCenter", (middle - rootCenter).value in -2f..2f)
            } else {
                val columnLeft = bounds.left - 24.dp
                val columnWidth = minOf(root.right - root.left, 600.dp)
                val middle = columnLeft + columnWidth / 2
                assertTrue("title column middle $middle, window middle $rootCenter", (middle - rootCenter).value in -2f..2f)
            }
        }
    }

    @Test @Config(qualifiers = "w1040dp-h660dp-mdpi") fun theDefaultLaptopWindow() = centered()
    @Test @Config(qualifiers = "w1280dp-h800dp-mdpi") fun aLaptopWindow() = centered()
    @Test @Config(qualifiers = "w1276dp-h700dp-mdpi") fun theHpWindowAsMeasured() = centered()
    @Test @Config(qualifiers = "w1440dp-h900dp-mdpi") fun aLargerLaptopWindow() = centered()
    @Test @Config(qualifiers = "w1920dp-h1080dp-mdpi") fun aWiderWindow() = centered()
    @Test @Config(qualifiers = "w864dp-h474dp-mdpi") fun aWideShortWindow() = centered()
}
