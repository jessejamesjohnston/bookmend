package com.merrimentlabs.bookmend.usb.bot

/** The order of the steps before a drive's first command. */
enum class FirstContactPlan {
    /** A plain try, then the Bulk-Only reset and a try: every open but a selected drive with a UAS setting. */
    PLAIN_THEN_BULK_ONLY_RESET,

    /** A port reset and a try, then, if that didn't answer, the plain path: a selected drive with a UAS setting. */
    PORT_RESET_FIRST,
}

/**
 * The plan for a drive's first contact.
 *
 * A port reset is made only on a drive the person selected ([selected]: a tap on its card, or the
 * write or erase open of the drive they confirmed), never on a read the app starts on its own (on
 * plug-in, or on a return to the app with "Always allow"): a reset takes the drive from the system,
 * which may be using it. Only for a drive with a UAS setting ([uas]), whose bridge may stay in that
 * state after the system lets go: such a drive is reset first, so it is in a known state before its
 * first command instead of after a first try it may never answer. A drive without one answers its
 * first command at once and gains nothing from a reset. Only when the app can make one
 * ([canPortReset]).
 */
fun firstContactPlan(uas: Boolean, selected: Boolean, canPortReset: Boolean): FirstContactPlan =
    if (uas && selected && canPortReset) FirstContactPlan.PORT_RESET_FIRST else FirstContactPlan.PLAIN_THEN_BULK_ONLY_RESET

/** One step before a read in a first contact, as the log names it. */
enum class FirstContactStep(val label: String) {
    PORT_RESET("port reset, then try"),
    PLAIN("first try"),
    BULK_ONLY_RESET("reset, then try again"),
}

/**
 * The steps of [plan], in order. A port reset that is refused or fails is followed by exactly the
 * path every other drive takes, so a device that doesn't allow the reset is no worse off.
 */
fun firstContactSteps(plan: FirstContactPlan): List<FirstContactStep> = when (plan) {
    FirstContactPlan.PORT_RESET_FIRST -> listOf(FirstContactStep.PORT_RESET, FirstContactStep.PLAIN, FirstContactStep.BULK_ONLY_RESET)
    FirstContactPlan.PLAIN_THEN_BULK_ONLY_RESET -> listOf(FirstContactStep.PLAIN, FirstContactStep.BULK_ONLY_RESET)
}

/** What a drive that never answered is told. */
enum class NoAnswer {
    /** A UAS drive that didn't answer even with a port reset. */
    UAS_SILENT_AFTER_RESET,

    /** Any other drive that didn't answer. */
    SILENT,
}

/** The words for a drive that never answered under [plan]: only what is true for it. */
fun noAnswer(uas: Boolean, plan: FirstContactPlan): NoAnswer =
    if (uas && plan == FirstContactPlan.PORT_RESET_FIRST) NoAnswer.UAS_SILENT_AFTER_RESET else NoAnswer.SILENT
