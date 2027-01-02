package dev.j3pf.rp.ui.util

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.timeIntervalSince1970
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

actual fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

/**
 * Sleep-inclusive monotonic timestamp in milliseconds (`CLOCK_MONOTONIC_RAW` / `mach_continuous_time`).
 * Unlike `TimeSource.Monotonic` on Darwin (`CLOCK_UPTIME_RAW`), this clock keeps advancing while
 * the device is asleep so `AppLock` and biometric freshness windows cannot be bypassed by sleep.
 */
internal fun continuousMonotonicMillis(): Long = (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000uL).toLong()

/** Sleep-inclusive [TimeSource] backed by Darwin `CLOCK_MONOTONIC_RAW`. */
internal object ContinuousMonotonicTimeSource : TimeSource {
    override fun markNow(): TimeMark = ContinuousTimeMark(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()))

    private class ContinuousTimeMark(
        private val originNanos: ULong,
    ) : TimeMark {
        override fun elapsedNow(): Duration {
            val now = clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt())
            val delta = if (now >= originNanos) now - originNanos else 0uL
            return delta.coerceAtMost(Long.MAX_VALUE.toULong()).toLong().nanoseconds
        }
    }
}

actual fun formatPlatformDateTime(epochMilli: Long): String {
    val date = NSDate(timeIntervalSinceReferenceDate = (epochMilli / 1000.0) - 978307200.0)
    val formatter =
        NSDateFormatter().apply {
            dateStyle = NSDateFormatterShortStyle
            timeStyle = NSDateFormatterShortStyle
        }
    return formatter.stringFromDate(date)
}

actual fun formatPlatformTime(epochMilli: Long): String {
    val date = NSDate(timeIntervalSinceReferenceDate = (epochMilli / 1000.0) - 978307200.0)
    val formatter =
        NSDateFormatter().apply {
            dateStyle = 0u
            timeStyle = NSDateFormatterShortStyle
        }
    return formatter.stringFromDate(date)
}

actual fun parseIsoEpochSeconds(isoString: String): Long? {
    val formatter = NSISO8601DateFormatter()
    return formatter.dateFromString(isoString)?.timeIntervalSince1970?.toLong()
}
