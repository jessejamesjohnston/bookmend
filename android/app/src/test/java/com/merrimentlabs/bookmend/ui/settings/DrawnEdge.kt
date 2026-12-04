package com.merrimentlabs.bookmend.ui.settings

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** Drawn pixels, not layout boxes: where a row's drawing really ends. */
object DrawnEdge {
    /** The activity's window as drawn now. */
    fun window(activity: Activity): Bitmap {
        val view = activity.window.decorView
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    /**
     * The rightmost drawn x within [band] (window coordinates), scanning in from [rowEnd] against the
     * color at the row's end, which is the card's.
     */
    fun end(image: Bitmap, band: Rect, rowEnd: Float): Float {
        val ys = band.top.toInt() + 2 until band.bottom.toInt() - 2
        val bg = image.getPixel(rowEnd.toInt() - 2, band.center.y.toInt())
        fun differs(c: Int) = channels(c).zip(channels(bg)).sumOf { (a, b) -> abs(a - b) } > 40
        for (x in rowEnd.toInt() - 2 downTo band.left.toInt()) if (ys.any { differs(image.getPixel(x, it)) }) return x + 1f
        error("nothing drawn in $band")
    }

    private fun channels(c: Int) = listOf((c shr 16) and 0xff, (c shr 8) and 0xff, c and 0xff)
}
