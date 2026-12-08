package com.reelcounter.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestTimingTest {
    @Test fun backwardClockChangeReanchorsAndTheNextPollCanAdvance() {
        val time = UsageTime(wall = 70_000, elapsed = 60_000, boot = 4)
        val changed = ingestTiming(cursor = 95_000, boot = 4, offset = 40_000, time)
        assertEquals(time.wall, changed.start)
        assertTrue(changed.newGeneration)
        assertTrue(changed.resetState)

        val next = time.copy(wall = 71_000, elapsed = 61_000)
        val normal = ingestTiming(changed.start, time.boot, time.offset, next)
        assertEquals(70_000L, normal.start)
        assertFalse(normal.newGeneration)
        assertFalse(normal.resetState)
    }

    @Test fun rebootResumesNoEarlierThanTheNewBoot() {
        val time = UsageTime(wall = 100_000, elapsed = 10_000, boot = 5)
        assertEquals(90_000L, ingestTiming(70_000, 4, 10_000, time).start)
        assertEquals(100_000L, ingestTiming(120_000, 4, 10_000, time).start)
    }

    @Test fun historicalImportRespectsTheDeletionBoundaryAndDiscardsAnUnreliableOne() {
        assertEquals(70_000L, collectionStart(10_000, 70_000, true, 90_000))
        assertEquals(90_000L, collectionStart(10_000, 70_000, false, 90_000))
        assertEquals(90_000L, collectionStart(10_000, 100_000, true, 90_000))
        assertEquals(10_000L, collectionStart(10_000, 0, false, 90_000))
    }
}
