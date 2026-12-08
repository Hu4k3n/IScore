package com.reelcounter.data

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reelcounter.analytics.AppUse
import com.reelcounter.analytics.BalanceCategory
import com.reelcounter.analytics.HOUR
import com.reelcounter.analytics.ScoreAppRule
import com.reelcounter.analytics.ScoreSettings
import com.reelcounter.analytics.ScoreTargets
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class UsageMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val name = "usage-migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, UsageDatabase::class.java)

    @After fun deleteDatabase() {
        context.deleteDatabase(name)
    }

    @Test fun upgradePreservesPreferencesAndBackfillsOnlyReconcilableUsage() = runBlocking {
        val day = LocalDate.of(2025, 1, 10).toEpochDay()
        val start = day * 24 * HOUR + 23 * HOUR
        val end = start + HOUR
        helper.createDatabase(name, 1).use { db ->
            db.execSQL(
                "INSERT INTO ingest_checkpoint VALUES (0, 5, 1, ?, ?, 'UTC', 1, '', 8, 0, 2)",
                arrayOf(end, start),
            )
            db.execSQL("INSERT INTO app_preferences VALUES ('reader', 1, 100, 45, 'Other', 1)")
            db.execSQL("INSERT INTO collection_windows VALUES (5, ?, NULL, 'UTC')", arrayOf(start))
            db.execSQL("INSERT INTO coverage VALUES (5, ?, ?)", arrayOf(start, end))
            db.execSQL("INSERT INTO foreground_sessions VALUES (5, 'reader', ?, ?, 1)", arrayOf(start, end))
            db.execSQL("INSERT INTO daily_usage VALUES (?, 'reader', ?, 1, ?, ?)", arrayOf(day, HOUR, end, HOUR))
            db.execSQL("INSERT INTO daily_usage VALUES (?, 'browser', ?, 1, ?, ?)", arrayOf(day, HOUR, end, HOUR))
        }
        helper.runMigrationsAndValidate(name, 2, true, WELL_BEING_MIGRATION).close()

        openDatabase().useRoom { db ->
            val dao = db.usage()
            assertEquals(AppPreference("reader", true, 100, 45, "Other"), dao.preference("reader"))
            val checkpoint = requireNotNull(dao.checkpoint())
            assertTrue(checkpoint.enabled)
            assertEquals("UTC", checkpoint.zone)
            assertEquals(start, checkpoint.importBoundary)
            assertEquals(CollectionWindow(5, start, null, "UTC"), dao.window(5))
            assertEquals(listOf(CoverageRow(5, start, end)), dao.coverage())
            val usage = dao.days().associateBy { it.packageId }
            assertEquals(HOUR, usage.getValue("reader").overnight)
            assertEquals(HOUR, usage.getValue("browser").duration)
            assertNull(usage.getValue("browser").overnight)
        }
    }

    @Test fun currentDatabaseReopensWithPausedConsentAndSavedScoreRules() = runBlocking {
        val day = LocalDate.of(2025, 1, 10).toEpochDay()
        val checkpoint = Checkpoint(zone = "UTC", enabled = false, importBoundary = 50, cursor = 50)
        val settings = ScoreSettings(
            budgetMinutes = 120,
            includeWork = true,
            overrides = mapOf("reader" to ScoreAppRule(BalanceCategory.Hobbies, AppUse.Work)),
        )
        val targets = ScoreTargets(120, true, mapOf("reader" to BalanceCategory.Hobbies))
        openDatabase().useRoom { db ->
            val dao = db.usage()
            assertTrue(dao.days().isEmpty())
            dao.save(checkpoint)
            dao.saveScoreSettings(ScoreSettingsRow(day, settings))
            dao.saveScoreTargets(listOf(ScoreTargetsRow(day, targets)))
        }
        openDatabase().useRoom { db ->
            val dao = db.usage()
            assertEquals(checkpoint, dao.checkpoint())
            assertEquals(settings, dao.scoreSettings().single().settings())
            assertEquals(targets, dao.scoreTargets().single().targets())
        }
    }

    private fun openDatabase() =
        Room.databaseBuilder(context, UsageDatabase::class.java, name).addMigrations(WELL_BEING_MIGRATION).build()
}

internal inline fun <T> UsageDatabase.useRoom(block: (UsageDatabase) -> T): T = try {
    block(this)
} finally {
    close()
}
