package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr

/** The maximum number of tasks that can be operated on the mobile phone at the same time (mobile phone seat); [reason] Explain why there is only one (displayed on the settings page), and it is empty when there is no limit. */
data class ParallelLimit(val max: Int, val reason: String?)

/**
 * The upper limit of the total number of tasks: a wide constant, just to prevent too many tasks being opened at once; the number of tasks that can be operated simultaneously on the mobile phone is also limited by the mobile phone seat ([ParallelCapability]).
 * Low memory devices are placed closer together.
 */
object TaskCapacity {
    const val TOTAL = 4
    const val LOW_RAM = 2

    fun max(lowRam: Boolean): Int = if (lowRam) LOW_RAM else TOTAL
}

/**
 * Determine the number of mobile phone seats according to the device capabilities (number of tasks that can operate the mobile phone at the same time): each virtual screen must have an independent focus (Android 14+); only one for low-memory devices;
 * The rest are limited to 1–3 according to the upper limit set by the user.
 */
object ParallelCapability {
    const val MIN_SDK = 34
    const val DEFAULT_MAX = 2
    private const val MAX = 3

    fun detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit = when {
        sdk < MIN_SDK -> ParallelLimit(1, tr(R.string.parallel_needs_14))
        lowRam -> ParallelLimit(1, tr(R.string.parallel_low_ram))
        else -> ParallelLimit(userMax.coerceIn(1, MAX), null)
    }
}
