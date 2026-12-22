package com.merrimentlabs.bookmend.usb

/**
 * How much of an image a write has put on its drive, for the words that say what the drive holds
 * when the write doesn't finish. A stop, an unplug or a broken download can come at any of these.
 */
enum class ImageOnDrive {
    /** No byte of an image was sent: the drive is as it was. */
    NONE,

    /** At least one write was sent, or the drive never confirmed that it saved the last of them. */
    PART,

    /** Every byte was sent and the drive finished saving. Whether they are the right bytes isn't known until the checks. */
    WHOLE,
}
