package com.reelcounter.data

import com.reelcounter.analytics.DailyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.LocalDate

class UsageHistoryTest {
    @Test fun provisionalRowsOnlyRebuildAffectedDatesAndDoNotMutateCommittedUsage() {
        val today = LocalDate.of(2025, 6, 2)
        val yesterday = today.minusDays(1)
        val history = UsageHistory.from(listOf(
            DailyUsage("reader", today, duration = 15, overnight = null),
            DailyUsage("browser", today, duration = 20, overnight = 0),
            DailyUsage("reader", yesterday, duration = 25, overnight = 0),
        ))
        val live = history.addProvisional(listOf(DailyUsage("reader", today, duration = 10, overnight = 5)))

        assertEquals(listOf("reader", "browser"), live.rows(today).map { it.packageId })
        assertEquals(45L, live.total(today))
        assertEquals(35L, history.total(today))
        assertSame(history.rows(yesterday), live.rows(yesterday))
        assertNull(live.appRows("reader").getValue(today).overnight)

        val committed = history.replaceCommitted(live.rows(today))
        assertEquals(live.rows(today), committed.rows(today))
        assertEquals(45L, committed.total(today))
    }
}
