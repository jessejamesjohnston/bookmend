package com.merrimentlabs.bookmend.usb.bot

/**
 * One thing done to the drive before READ CAPACITY is asked: its name for the log, the step (true
 * when it went through), and how long the read after it may wait for each transfer, when longer
 * than usual ([readTimeoutMs]; a drive just reset may take longer to answer its first command).
 */
class Preparation(val name: String, val readTimeoutMs: Int? = null, val run: () -> Boolean)

/**
 * The first command on a fresh connection, READ CAPACITY, given what a drive just taken from the
 * system's own storage driver may need. That driver can let go with a command half done, or (a
 * bridge it ran over USB Attached SCSI) leave the drive not taking Bulk-Only command blocks
 * although every control request works.
 *
 * Each of [preparations] in turn, then READ CAPACITY, until a size is read. A drive that answered
 * but gave no size (many refuse one command after a reset) is asked once more with no further
 * preparation, after a pause, and no more steps are tried: those are for a drive that never
 * answers. A preparation that didn't go through is skipped without a read. READ CAPACITY only
 * reads, so asking again can't change the drive, and every connection still starts with it as
 * [BotDevice] requires. Every step is logged.
 *
 * Null when no size was read; [BotDevice.answeredAny] says whether the drive answered at all.
 */
fun firstContact(bot: BotDevice, preparations: List<Preparation>, pause: (Long) -> Unit, log: (String) -> Unit): BotDevice.Capacity? {
    for ((index, preparation) in preparations.withIndex()) {
        val done = preparation.run()
        log("First contact: ${preparation.name}: ${if (done) "done" else "failed"}")
        if (!done) continue
        val size = preparation.readTimeoutMs?.let { bot.waitingUpTo(it) { bot.readCapacity() } } ?: bot.readCapacity()
        size?.let { log("First contact: size read after step ${index + 1}"); return it }
        if (bot.lastFailure == BotDevice.Failure.MalformedCapacity) break
        if (bot.answeredAny) {
            pause(PAUSE_MS)
            bot.readCapacity()?.let { log("First contact: size read when asked again"); return it }
            break
        }
    }
    log("First contact: no size; the drive ${if (bot.answeredAny) "answered but gave none" else "never answered"}")
    return null
}

private const val PAUSE_MS = 1_000L
