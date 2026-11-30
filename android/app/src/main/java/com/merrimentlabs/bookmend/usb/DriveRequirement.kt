package com.merrimentlabs.bookmend.usb

/**
 * How big a drive must be for an image, as one number that is both shown and
 * enforced: the image's real size rounded up to the precision sizes are shown
 * in ([sizeStep]: a tenth of a decimal gigabyte, as drives are sold, or a
 * megabyte below one gigabyte). The drive step, the model list and the write
 * itself all compare a drive's real capacity with [minimumBytes], so a drive
 * the screen says is big enough is never refused, and the reverse.
 *
 * Rounding up costs at most 100 MB of slack and means the figure on screen is
 * exact: a capacity shown rounded down reads as at least this figure exactly
 * when [fits] is true.
 */
class DriveRequirement(imageBytes: Long) {

    /** The smallest capacity accepted, a whole number of [sizeStep]s. */
    val minimumBytes: Long = sizeStep(imageBytes).let { step -> ((imageBytes + step - 1) / step) * step }

    /** True when a drive of [driveBytes] can hold the image. */
    fun fits(driveBytes: Long): Boolean = driveBytes >= minimumBytes

    /**
     * The smallest size printed on drives that is sure to fit, in GB. Drives
     * hold a little less than their label; the worst seen is about 93% of it,
     * so an image within that margin of a size needs the next one up.
     */
    val suggestedDriveGb: Long = SOLD_SIZES_GB.firstOrNull { it * GB * LABEL_MARGIN_PERCENT / 100 >= minimumBytes }
        ?: (minimumBytes * 100 / LABEL_MARGIN_PERCENT / GB + 1)

    companion object {
        private const val GB = 1_000_000_000L
        private const val LABEL_MARGIN_PERCENT = 93

        /** The precision a size of [bytes] is shown in: 0.1 GB from one gigabyte up, 1 MB below. */
        fun sizeStep(bytes: Long): Long = if (bytes >= GB) GB / 10 else 1_000_000L

        private val SOLD_SIZES_GB = listOf(4L, 8L, 16L, 32L, 64L, 128L, 256L, 512L, 1024L)
    }
}
