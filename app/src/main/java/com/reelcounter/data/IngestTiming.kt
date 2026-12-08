package com.reelcounter.data

import com.reelcounter.analytics.HOUR
import kotlin.math.abs

internal const val SETTLE_MS = 5_000L
internal const val COMMIT_INTERVAL = 15_000L
internal const val DAY = 24 * HOUR

internal data class UsageTime(val wall: Long, val elapsed: Long, val boot: Int) {
    val offset get() = wall - elapsed
}

internal fun interface UsageClock {
    fun read(): UsageTime
}

internal data class IngestTiming(val start: Long, val newGeneration: Boolean, val resetState: Boolean)

internal fun collectionStart(requested: Long, importBoundary: Long, reliableClock: Boolean, now: Long): Long =
    if (importBoundary > 0 && !reliableClock) now else maxOf(requested, importBoundary).coerceAtMost(now)

internal fun ingestTiming(cursor: Long, boot: Int, offset: Long, time: UsageTime): IngestTiming {
    val rebooted = boot != time.boot
    if (rebooted || abs(time.offset - offset) > SETTLE_MS) {
        // Leave the undecidable span blank. When the clock moved backwards, the old
        // cursor belongs to the closed generation, including when a reboot overlaps it.
        val start = if (rebooted && cursor <= time.wall) maxOf(cursor, time.offset) else time.wall
        return IngestTiming(start, newGeneration = true, resetState = true)
    }
    val stale = time.wall - cursor > DAY
    return IngestTiming(if (stale) maxOf(cursor, time.wall - 7 * DAY) else cursor, false, stale)
}
