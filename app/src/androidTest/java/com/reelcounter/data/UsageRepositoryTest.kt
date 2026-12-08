package com.reelcounter.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reelcounter.analytics.Signal
import com.reelcounter.analytics.UsageEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UsageRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun rollbackReanchorsAndConcurrentRefreshCannotRestoreDeletedRows() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, UsageDatabase::class.java).build().useRoom { db ->
            val dao = db.usage()
            dao.save(Checkpoint(
                generation = 1, enabled = true, cursor = 95_000, importBoundary = 40_000,
                zone = "UTC", zoneCaptured = true, boot = 4, clockOffset = 40_000,
            ))
            dao.save(CollectionWindow(1, 40_000, null, "UTC"))
            dao.save(AppPreference("app", goalMinutes = 45))
            var clock = UsageTime(wall = 70_000, elapsed = 60_000, boot = 4)
            val source = FakeSource()
            val repository = UsageRepository(context, db, source, UsageClock { clock })

            assertEquals(RefreshResult.NoProgress, repository.refresh())
            assertEquals(70_000L, dao.checkpoint()?.cursor)
            assertEquals(95_000L, dao.window(1)?.end)

            clock = clock.copy(wall = 91_000, elapsed = 81_000)
            source.events = listOf(UsageEvent(72_000, Signal.Resume, "app", "Main"))
            assertEquals(RefreshResult.Updated, repository.refresh())
            assertEquals(14_000L, dao.dailyDuration(0, "app"))

            val refresh = async { repository.refresh() }
            val deletion = async { repository.deleteHistory() }
            refresh.await()
            deletion.await()
            clock = clock.copy(wall = 110_000, elapsed = 100_000)
            repository.refresh()
            assertTrue(dao.days().isEmpty())
            assertEquals(45, dao.preference("app")?.goalMinutes)
            assertEquals(91_000L, dao.checkpoint()?.importBoundary)
        }
    }

    @Test fun distinguishesLockedFromRetryableSourceFailures() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, UsageDatabase::class.java).build().useRoom { db ->
            db.usage().save(Checkpoint(enabled = true, zone = "UTC", cursor = 60_000, boot = 4, clockOffset = 10_000))
            val source = FakeSource()
            val repository = UsageRepository(context, db, source, UsageClock { UsageTime(70_000, 60_000, 4) })

            source.read = UsageRead.DeviceLocked
            assertEquals(RefreshResult.NoProgress, repository.refresh())
            source.read = UsageRead.TemporarilyUnavailable
            assertEquals(RefreshResult.Retry, repository.refresh())
            source.read = UsageRead.AccessLost
            assertEquals(RefreshResult.AccessLost, repository.refresh())
            assertEquals(false, db.usage().checkpoint()?.enabled)
        }
    }

    private class FakeSource : UsageSource {
        var events = emptyList<UsageEvent>()
        var read: UsageRead? = null
        override fun installedApps() = listOf(InstalledApp("app", "Test app", 0))
        override fun hasAccess() = true
        override fun events(start: Long, end: Long): UsageRead =
            read ?: UsageRead.Available(events.filter { it.at in start until end })
    }
}
