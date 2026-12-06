package com.reelcounter.analytics

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE
const val OPEN_DEBOUNCE = 30_000L
private const val ACTIVITY_HANDOFF_MS = 350L

enum class Signal { Resume, Pause, ScreenOn, ScreenOff, Lock, Unlock, Boundary }

data class UsageEvent(
    val at: Long,
    val signal: Signal,
    val packageId: String = "",
    val activity: String = "",
)

data class ForegroundState(
    val candidates: Map<String, String> = emptyMap(),
    val interactive: Boolean? = null,
    val locked: Boolean? = null,
    val known: Boolean = false,
    val visit: Visit? = null,
    val entries: Map<String, Long> = emptyMap(),
    val handoff: ActivityHandoff? = null,
) {
    val observable get() = known && candidates.size <= 1
}

data class Visit(val packageId: String, val start: Long, val open: Boolean)
data class ActivityHandoff(val visit: Visit, val activity: String, val pausedAt: Long)
data class Slice(
    val packageId: String,
    val start: Long,
    val end: Long,
    val open: Boolean,
    val visitStart: Long = start,
    val visitOpen: Boolean = open,
)
data class Coverage(val start: Long, val end: Long)
data class Replay(val state: ForegroundState, val slices: List<Slice>, val coverage: List<Coverage>)

fun Replay.foregroundDurationSince(packageId: String, start: Long): Long =
    slices.asSequence().filter { it.packageId == packageId }
        .sumOf { (it.end - maxOf(start, it.start)).coerceAtLeast(0) }

fun replay(
    initial: ForegroundState,
    events: List<UsageEvent>,
    from: Long,
    until: Long,
    eligible: Set<String>,
): Replay {
    var state = initial
    var cursor = from
    val slices = mutableListOf<Slice>()
    val coverage = mutableListOf<Coverage>()

    fun advance(end: Long) {
        if (end <= cursor) return
        val visit = state.visit
        if (visit != null && visit.packageId in eligible) {
            slices += Slice(
                visit.packageId, cursor, end, visit.open && cursor == visit.start, visit.start, visit.open,
            )
        }
        if (state.observable) {
            val previous = coverage.lastOrNull()
            if (previous?.end == cursor) {
                coverage[coverage.lastIndex] = previous.copy(end = end)
            } else {
                coverage += Coverage(cursor, end)
            }
        }
        cursor = end
    }

    val batches = events.distinct().filter { it.at in from until until }.groupBy { it.at }.toSortedMap()
    for ((at, batch) in batches) {
        advance(at)
        var candidates = state.candidates.toMutableMap()
        var interactive = state.interactive
        var locked = state.locked
        var known = state.known
        var interrupted = false
        val entries = state.entries.filterValues { at - it <= OPEN_DEBOUNCE }.toMutableMap()
        for (event in batch) {
            when (event.signal) {
                Signal.Boundary -> {
                    candidates = mutableMapOf()
                    interactive = null
                    locked = null
                    known = false
                    interrupted = true
                    entries.clear()
                }
                Signal.ScreenOff -> {
                    interactive = false
                    candidates.clear()
                    known = true
                    interrupted = true
                }
                Signal.Lock -> {
                    locked = true
                    candidates.clear()
                    known = true
                    interrupted = true
                }
                Signal.ScreenOn -> interactive = true
                Signal.Unlock -> locked = false
                Signal.Pause -> {
                    if (candidates[event.packageId] == event.activity) candidates.remove(event.packageId)
                }
                Signal.Resume -> {
                    candidates[event.packageId] = event.activity
                    known = true
                }
            }
        }
        val active = candidates.keys.singleOrNull().takeIf { interactive != false && locked != true }
        val previous = state.visit.takeUnless { interrupted }
        val pending = state.handoff?.takeIf { at - it.pausedAt <= ACTIVITY_HANDOFF_MS && !interrupted }
        val handoff = if (active == null && candidates.isEmpty() && previous != null) {
            state.candidates[previous.packageId]?.let { ActivityHandoff(previous, it, at) }
        } else if (active == null && candidates.isEmpty()) {
            pending
        } else {
            null
        }
        val visit = when {
            active == null -> null
            previous?.packageId == active -> previous
            pending?.visit?.packageId == active && candidates[active] != pending.activity -> pending.visit
            else -> {
                val newEntry = batch.any { it.signal == Signal.Resume && it.packageId == active }
                val last = entries[active]
                if (newEntry) entries[active] = at
                Visit(active, at, newEntry && (last == null || at - last > OPEN_DEBOUNCE))
            }
        }
        state = ForegroundState(candidates, interactive, locked, known, visit, entries, handoff)
    }
    advance(until)
    return Replay(
        state.copy(
            entries = state.entries.filterValues { until - it <= OPEN_DEBOUNCE },
            handoff = state.handoff?.takeIf { until - it.pausedAt <= ACTIVITY_HANDOFF_MS },
        ),
        slices, coverage,
    )
}

data class DailyUsage(
    val packageId: String,
    val date: LocalDate,
    val duration: Long = 0,
    val opens: Int = 0,
    val lastUsed: Long = 0,
    val lateNight: Long = 0,
    val overnight: Long? = null,
) {
    operator fun plus(other: DailyUsage) = copy(
        duration = duration + other.duration,
        opens = opens + other.opens,
        lastUsed = maxOf(lastUsed, other.lastUsed),
        lateNight = lateNight + other.lateNight,
        overnight = overnight?.let { first -> other.overnight?.let { first + it } },
    )
}

fun LocalDate.start(zone: ZoneId): Long = atStartOfDay(zone).toInstant().toEpochMilli()
fun Long.date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

fun split(slice: Slice, zone: ZoneId): List<DailyUsage> = buildList {
    var cursor = slice.start
    while (cursor < slice.end) {
        val date = cursor.date(zone)
        val end = minOf(slice.end, date.plusDays(1).start(zone))
        val night = date.atTime(LocalTime.of(22, 0)).atZone(zone).toInstant().toEpochMilli()
        val morningEnd = date.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()
        val eveningStart = date.atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        add(DailyUsage(
            slice.packageId, date, end - cursor,
            if (slice.open && cursor == slice.start) 1 else 0,
            end, (end - maxOf(night, cursor)).coerceAtLeast(0),
            (minOf(end, morningEnd) - cursor).coerceAtLeast(0) +
                (end - maxOf(eveningStart, cursor)).coerceAtLeast(0),
        ))
        cursor = end
    }
}

fun mergeUsage(rows: List<DailyUsage>): List<DailyUsage> =
    rows.groupingBy { it.date to it.packageId }.reduce { _, first, next -> first + next }.values.toList()

enum class DayCoverage { Missing, Partial, Complete }

fun dayCoverage(day: LocalDate, zone: ZoneId, now: Long, coverage: List<Coverage>): DayCoverage {
    val start = day.start(zone)
    val end = minOf(now, day.plusDays(1).start(zone))
    if (end <= start) return DayCoverage.Missing
    var cursor = start
    var any = false
    for (range in coverage) {
        if (range.end <= start || range.start >= end) continue
        any = true
        if (range.start <= cursor) cursor = maxOf(cursor, range.end)
    }
    return when {
        cursor >= end -> DayCoverage.Complete
        any -> DayCoverage.Partial
        else -> DayCoverage.Missing
    }
}

fun mergeCoverage(ranges: List<Coverage>): List<Coverage> {
    val merged = mutableListOf<Coverage>()
    for (range in ranges.sortedBy { it.start }) {
        val last = merged.lastOrNull()
        if (last != null && last.end >= range.start) {
            merged[merged.lastIndex] = Coverage(last.start, maxOf(last.end, range.end))
        } else if (range.end > range.start) {
            merged += range
        }
    }
    return merged
}
