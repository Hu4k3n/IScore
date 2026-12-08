package com.reelcounter.analytics

import com.reelcounter.data.Dashboard
import com.reelcounter.data.UsageHistory
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WellBeingTest {
    @Test fun brainScoreTiersCoverTheRoundedScaleAndPreserveTheNeutralMiddle() {
        val ranges = listOf(0..29, 30..44, 45..69, 70..89, 90..100)
        Tier.entries.reversed().zip(ranges).forEach { (tier, range) ->
            assertEquals(range, tier.minimum..tier.maximum)
            range.forEach { assertEquals(tier, Tier.forScore(it)) }
        }
        assertEquals(Tier.Regular, Tier.forScore(50))
    }

    @Test fun scoringCategoriesFollowTheUsePolicy() {
        val overrides = mapOf(
            "job" to ScoreAppRule(BalanceCategory.Social, AppUse.Work),
            "utility" to ScoreAppRule(BalanceCategory.Social, AppUse.Utility),
            "hobby" to ScoreAppRule(BalanceCategory.Hobbies),
        )
        val settings = ScoreSettings(overrides = overrides)
        val packages = overrides.keys + setOf("com.instagram.android", "browser")
        val personal = mapOf(
            "com.instagram.android" to BalanceCategory.Social, "browser" to BalanceCategory.General,
            "hobby" to BalanceCategory.Hobbies,
        )
        assertEquals(personal, settings.eligibleApps(packages))
        assertEquals(personal + ("job" to BalanceCategory.Social), settings.copy(includeWork = true).eligibleApps(packages))
    }

    @Test fun overnightWeightingSplitsAtMidnightAndBothWindowBoundaries() {
        val day = LocalDate.of(2026, 12, 5)
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(hour: Int, minute: Int) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val evening = split(Slice("App", at(22, 15), at(23, 10), false), zone).single()
        assertEquals(60.0, evening.effectiveMinutes()!!, 1e-9)
        assertEquals(55 * MINUTE, evening.lateNight)
        val midnight = split(Slice("App", at(23, 50), at(23, 50) + 20 * MINUTE, false), zone)
        assertEquals(listOf(15.0, 15.0), midnight.map { it.effectiveMinutes() })
        val morning = split(Slice("App", at(5, 50), at(6, 10), false), zone).single()
        assertEquals(25.0, morning.effectiveMinutes()!!, 1e-9)
        assertEquals(1440.0, evening.copy(duration = 1440 * MINUTE).effectiveMinutes()!!, 1e-9)
        assertNull((evening.copy(overnight = null) + evening).effectiveMinutes())
    }

    @Test fun overnightSplitUsesElapsedTimeAcrossDaylightSaving() {
        val day = LocalDate.of(2026, 3, 8)
        val zone = ZoneId.of("America/New_York")
        val start = day.start(zone)
        val end = day.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val usage = split(Slice("App", start, end, false), zone).single()
        assertEquals(6 * HOUR, usage.duration)
        assertEquals(5 * HOUR, usage.overnight)
    }

    @Test fun carryoverUsesYesterdaysCombinedUsageAndBudget() {
        assertEquals(50.0, scoreBaseline(0.0, 60), 1e-9)
        assertEquals(50.0, scoreBaseline(null, 60), 1e-9)
        assertEquals(50.0, scoreBaseline(30.0, null), 1e-9)
        assertEquals(62.36540953, scoreBaseline(30.0, 60), 1e-8)
        assertEquals(65.0, scoreBaseline(60.0, 60), 1e-9)
    }

    @Test fun categoriesWeightOneSharedBudgetAndSocialAppsCanShareTheirTime() {
        val targets = ScoreTargets(60, false, mapOf(
            "Instagram" to BalanceCategory.Social, "Reddit" to BalanceCategory.Social,
            "Browser" to BalanceCategory.General, "Reader" to BalanceCategory.Hobbies,
        ))
        val split = mapOf("Instagram" to 10.0, "Reddit" to 5.0, "Browser" to 20.0, "Reader" to 20.0)
        val expected = mapOf("Instagram" to 20.0, "Reddit" to 10.0, "Browser" to 20.0, "Reader" to 10.0)
        assertEquals(BrainScore(100, 60.0, false, expected),
            brainScore(targets, split + ("Untracked" to 300.0), DayCoverage.Complete))
        assertEquals(100, brainScore(targets, split - "Instagram" + ("Reddit" to 15.0), DayCoverage.Complete)?.value)

        val over = mapOf("Instagram" to 50.0, "Reddit" to 10.0)
        val weightedOver = mapOf("Instagram" to 100.0, "Reddit" to 20.0)
        assertEquals(BrainScore(43, 120.0, false, weightedOver), brainScore(targets, over, DayCoverage.Complete))
        assertEquals(BrainScore(31, 120.0, false, weightedOver),
            brainScore(targets.copy(globalPenalty = true), over, DayCoverage.Complete))
    }

    @Test fun confirmedZeroUseAndIncompleteCoverageStayDistinct() {
        val targets = ScoreTargets(60, false, mapOf("Reddit" to BalanceCategory.Social))
        assertEquals(BrainScore(50, 0.0, false), brainScore(targets, emptyMap(), DayCoverage.Complete))
        assertNull(brainScore(targets, emptyMap(), DayCoverage.Partial))
        assertNull(brainScore(targets, mapOf("Reddit" to 10.0), DayCoverage.Missing))
        assertNull(brainScore(targets.copy(apps = emptyMap()), emptyMap(), DayCoverage.Complete))
    }

    @Test fun dashboardKeepsSavedTargetsAndDistinguishesIncompleteSplitsFromZero() {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.of(2026, 12, 5)
        val yesterday = today.minusDays(1)
        val now = today.start(zone) + HOUR
        val dashboard = Dashboard(
            zone = zone, now = now,
            usage = UsageHistory.from(listOf(
                DailyUsage("A", yesterday, 40 * MINUTE, overnight = 0),
                DailyUsage("B", yesterday, 20 * MINUTE, overnight = 0),
                DailyUsage("A", today, 20 * MINUTE, overnight = 20 * MINUTE),
                DailyUsage("B", today, MINUTE),
            )),
            observed = listOf(Coverage(yesterday.start(zone), now)),
            scoreTargets = mapOf(
                yesterday to ScoreTargets(60, false, mapOf("A" to BalanceCategory.Hobbies, "B" to BalanceCategory.Social)),
                today to ScoreTargets(60, false, mapOf("A" to BalanceCategory.General, "B" to BalanceCategory.Social)),
            ),
            nextScoreSettings = ScoreSettings(budgetMinutes = 120),
        )
        assertEquals(BrainScore(94, 30.0, true, mapOf("A" to 30.0)), dashboard.brainScore(today))
        val withoutA = UsageHistory.from(dashboard.rows(yesterday) + dashboard.rows(today).filterNot { it.packageId == "A" })
        assertNull(dashboard.copy(usage = withoutA).brainScore(today))
        assertEquals(BrainScore(50, 0.0, false), dashboard.copy(usage = UsageHistory.from()).brainScore(today))
    }
}
