package com.reelcounter.analytics

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class UsageTest {
    private val apps = setOf("a", "b")
    private fun resume(at: Long, id: String = "a", activity: String = "main") =
        UsageEvent(at, Signal.Resume, id, activity)
    private fun pause(at: Long, id: String = "a", activity: String = "main") =
        UsageEvent(at, Signal.Pause, id, activity)

    @Test fun sameTimestampNavigationAndLatePauseDoNotRestartVisit() {
        val events = listOf(pause(20, activity = "main"), resume(1), resume(10, activity = "detail"), pause(10))
        val result = replay(ForegroundState(), events, 0, 40, apps)
        assertEquals(Visit("a", 1, true), result.state.visit)
        assertEquals(39L, result.slices.sumOf { it.end - it.start })
        assertEquals(1, result.slices.count { it.open })
    }

    @Test fun samePackageHandoffKeepsVisitAcrossCheckpointAfterLongUse() {
        val start = replay(ForegroundState(), listOf(resume(1), pause(50_000)), 0, 50_100, apps)
        val rest = replay(start.state, listOf(resume(50_150, activity = "detail")), 50_100, 51_000, apps)
        assertEquals(Visit("a", 1, true), rest.state.visit)
        assertEquals(850L, rest.slices.sumOf { it.end - it.start })
        assertFalse(rest.slices.any { it.open })
    }

    @Test fun excludedAppEndsVisitAndDebounceUsesPreviousEntry() {
        val events = listOf(
            resume(1), pause(10), resume(10, "home"), pause(30_001, "home"), resume(30_001),
            pause(31_000), resume(60_002),
        )
        val result = replay(ForegroundState(), events, 0, 61_000, apps)
        assertEquals(listOf(1L, 60_002L), result.slices.filter { it.open }.map { it.start })
        assertTrue(result.slices.none { it.packageId == "home" })
    }

    @Test fun ambiguityLockAndRebootEndAtLastTrustedEvent() {
        val events = listOf(
            resume(1), resume(20, "b"), pause(40), UsageEvent(50, Signal.Lock),
            UsageEvent(62, Signal.Unlock), resume(65, "b"), UsageEvent(80, Signal.Boundary),
        )
        val result = replay(ForegroundState(), events, 0, 100, apps)
        assertNull(result.state.visit)
        assertEquals(44L, result.slices.sumOf { it.end - it.start })
        assertEquals(listOf(Coverage(1, 20), Coverage(40, 80)), result.coverage)
    }

    @Test fun checkpointReplayMatchesWholeWindowAcrossAnOpenVisit() {
        val zone = ZoneId.of("UTC")
        val events = listOf(resume(1), pause(50), resume(90, "b"))
        val whole = replay(ForegroundState(), events + events.first(), 0, 100, apps)
        val committed = replay(ForegroundState(), events, 0, 30, apps)
        val provisional = replay(committed.state, events, 30, 100, apps)
        fun totals(slices: List<Slice>) = mergeUsage(slices.flatMap { split(it, zone) }).sortedBy { it.packageId }
        assertEquals(totals(whole.slices), totals(committed.slices + provisional.slices))
        assertEquals(whole.state, provisional.state)
        assertEquals(whole.coverage, mergeCoverage(committed.coverage + provisional.coverage))
    }

    @Test fun midnightAndNightSplitKeepTheOpenOnTheStartDateAcrossDst() {
        val zone = ZoneId.of("America/New_York")
        val springForward = LocalDate.of(2025, 3, 9)
        val midnight = springForward.start(zone)
        val rows = split(Slice("a", midnight - 3 * HOUR, midnight + HOUR, true), zone)
        assertEquals(3 * HOUR, rows[0].duration)
        assertEquals(2 * HOUR, rows[0].lateNight)
        assertEquals(1, rows[0].opens)
        assertEquals(HOUR, rows[1].duration)
        assertEquals(0, rows[1].opens)
        assertEquals(23 * HOUR, springForward.plusDays(1).start(zone) - midnight)
    }

    @Test fun timerResumesDailyForegroundTimeAcrossVisitsAndCheckpoints() {
        val zone = ZoneId.of("Asia/Kolkata")
        val day = LocalDate.of(2026, 12, 5)
        val midnight = day.start(zone)
        val started = midnight - 10 * MINUTE
        val checkpoint = midnight + 3 * MINUTE
        val now = midnight + 8 * MINUTE
        val events = listOf(
            resume(started), pause(midnight + 2 * MINUTE), resume(midnight + 2 * MINUTE, "b"),
            pause(midnight + 6 * MINUTE, "b"), resume(midnight + 6 * MINUTE),
        )
        val committed = replay(ForegroundState(), events, started, checkpoint, apps)
        val live = replay(committed.state, events, checkpoint, now, apps)
        val persistedToday = committed.slices.flatMap { split(it, zone) }
            .filter { it.date == day && it.packageId == "a" }.sumOf { it.duration }

        assertEquals("a", live.state.visit?.packageId)
        assertEquals(4 * MINUTE, persistedToday + live.foregroundDurationSince("a", midnight))
        val uncommitted = replay(ForegroundState(), events, started, now, apps)
        assertEquals(4 * MINUTE, uncommitted.foregroundDurationSince("a", midnight))
    }

    @Test fun knownZeroAndUnknownCoverageAreDistinct() {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2025, 1, 1)
        val start = day.start(zone)
        val end = start + 24 * HOUR
        assertEquals(DayCoverage.Missing, dayCoverage(day, zone, end, emptyList()))
        assertEquals(DayCoverage.Partial, dayCoverage(day, zone, end, listOf(Coverage(start + 1, end))))
        assertEquals(DayCoverage.Complete, dayCoverage(day, zone, end, listOf(Coverage(start, end))))
    }
}
