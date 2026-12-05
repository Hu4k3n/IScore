package com.reelcounter.analytics

import org.junit.Assert.*
import org.junit.Test

class ScoreTest {
    @Test fun tierBoundaries() {
        val ranges = listOf(0..24, 25..49, 50..69, 70..84, 85..100)
        Tier.entries.reversed().zip(ranges).forEach { (tier, range) ->
            range.forEach { assertEquals(tier, Tier.forScore(it)) }
        }
    }

    @Test fun usesExactDurationAndCurrentClassification() {
        val other = Contribution("other", 60 * MINUTE, Category.Other)
        val social = Contribution("social", 60 * MINUTE, Category.Social)
        fun score(vararg values: Contribution) = brainScore(DayCoverage.Complete, true, values.toList())?.value
        assertEquals(63, score(other, social))
        assertEquals(70, score(other, social.copy(category = Category.Other)))
        assertEquals(85, score(other))
        assertEquals(10, score(social.copy(duration = 4 * HOUR)))
        assertEquals(0, score(social.copy(duration = 24 * HOUR)))
        assertEquals(100, score(other.copy(duration = 4 * MINUTE - 1)))
        assertEquals(99, score(other.copy(duration = 4 * MINUTE)))
    }

    @Test fun completeNewDayResetsAndMissingDataDoesNotScore() {
        assertEquals(100, brainScore(DayCoverage.Complete, true, emptyList())?.value)
        assertNull(brainScore(DayCoverage.Complete, false, emptyList()))
        assertNull(brainScore(DayCoverage.Missing, true, emptyList()))
        assertNull(brainScore(DayCoverage.Partial, true, emptyList()))
    }

    @Test fun measuredYouTubeUseCanProduceAnEstimateWithPartialCoverage() {
        val youtube = "com.google.android.youtube"
        val oneMinute = Contribution(youtube, MINUTE, defaultCategory(youtube))
        val score = checkNotNull(brainScore(DayCoverage.Partial, true, listOf(oneMinute), allowEstimate = true))

        assertEquals(100, score.value)
        assertEquals(90_000L, score.weighted)
        assertTrue(score.estimated)
        assertNull(brainScore(DayCoverage.Partial, true, listOf(oneMinute)))
        assertNull(brainScore(DayCoverage.Partial, true, emptyList(), allowEstimate = true))
        assertNull(brainScore(DayCoverage.Missing, true, listOf(oneMinute), allowEstimate = true))
    }

    @Test fun socialUseDropsOnePointAtTwoMinutesFortySeconds() {
        val youtube = Contribution("com.google.android.youtube", 160_000L, Category.Social)
        val belowThreshold = brainScore(DayCoverage.Partial, true, listOf(youtube.copy(duration = 159_999L)), allowEstimate = true)
        val atThreshold = brainScore(DayCoverage.Partial, true, listOf(youtube), allowEstimate = true)

        assertEquals(100, belowThreshold?.value)
        assertEquals(99, atThreshold?.value)
    }
}
