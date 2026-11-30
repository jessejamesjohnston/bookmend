package com.merrimentlabs.bookmend.usb

/** Why an erase didn't finish. */
enum class EraseFailure {
    /** A write of zeros, the read-back, the drive's connection, or anything unexpected. */
    ERASE,

    /** The drive reported an error while saving the zeros. */
    FLUSH,

    /** The drive's sector size isn't 512 bytes, so erasing it can never work. */
    SECTOR_SIZE,

    /** The held drive was unplugged. */
    UNPLUGGED,

    /** The device at the held port isn't the held drive. */
    DIFFERENT_DRIVE,

    /** The device at the held port wouldn't report its size, so it can't be told apart. */
    SIZE_UNREAD,
}
