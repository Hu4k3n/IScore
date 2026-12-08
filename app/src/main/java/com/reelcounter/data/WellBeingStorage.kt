package com.reelcounter.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.reelcounter.analytics.*
import org.json.JSONException
import org.json.JSONObject
import java.time.ZoneId

@Entity(tableName = "score_settings")
data class ScoreSettingsRow(
    @PrimaryKey val effectiveDay: Long,
    val budgetMinutes: Int,
    val includeWork: Boolean,
    val globalPenalty: Boolean,
    val overrides: String,
) {
    constructor(day: Long, settings: ScoreSettings) : this(
        day, settings.budgetMinutes, settings.includeWork, settings.globalPenalty,
        JSONObject().apply {
            settings.overrides.forEach { (id, rule) ->
                put(id, JSONObject().put("category", rule.category.name).put("use", rule.use.name))
            }
        }.toString(),
    )

    fun settings(): ScoreSettings? = decodeScoreRow {
        require(budgetMinutes in 1..1440)
        ScoreSettings(
            budgetMinutes, includeWork, globalPenalty,
            JSONObject(overrides).entries { rule ->
                ScoreAppRule(BalanceCategory.valueOf(rule.getString("category")), AppUse.valueOf(rule.getString("use")))
            },
        )
    }
}

@Entity(tableName = "score_targets")
data class ScoreTargetsRow(
    @PrimaryKey val epochDay: Long,
    val budgetMinutes: Int,
    val globalPenalty: Boolean,
    val rulesVersion: Int,
    val appTargets: String,
) {
    constructor(day: Long, targets: ScoreTargets) : this(
        day, targets.budgetMinutes, targets.globalPenalty, targets.version,
        JSONObject().apply {
            targets.apps.toSortedMap().forEach { (id, category) -> put(id, category.name) }
        }.toString(),
    )

    fun targets(): ScoreTargets? = decodeScoreRow {
        require(budgetMinutes in 1..1440)
        require(rulesVersion == 1 || rulesVersion == 2 || rulesVersion == SCORE_RULES_VERSION)
        val stored = JSONObject(appTargets)
        val apps = when (rulesVersion) {
            1 -> stored.entries { BalanceCategory.valueOf(it.getString("category")) }
            2 -> stored.keys().asSequence().associateWith { BalanceCategory.Social }
            SCORE_RULES_VERSION -> stored.keys().asSequence().associateWith {
                BalanceCategory.valueOf(stored.getString(it))
            }
            else -> emptyMap()
        }
        // Version 1 stored every eligible app's category, so its quotas can be discarded here.
        val version = if (rulesVersion == 1) SCORE_RULES_VERSION else rulesVersion
        ScoreTargets(budgetMinutes, globalPenalty, apps, version)
    }
}

private inline fun <T> decodeScoreRow(decode: () -> T): T? = try {
    decode()
} catch (_: JSONException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

private fun <T> JSONObject.entries(read: (JSONObject) -> T): Map<String, T> =
    keys().asSequence().associateWith { read(getJSONObject(it)) }

val WELL_BEING_MIGRATION = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE daily_usage ADD COLUMN overnight INTEGER")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS score_settings (
                effectiveDay INTEGER NOT NULL PRIMARY KEY, budgetMinutes INTEGER NOT NULL,
                includeWork INTEGER NOT NULL, globalPenalty INTEGER NOT NULL, overrides TEXT NOT NULL
            )""".trimIndent(),
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS score_targets (
                epochDay INTEGER NOT NULL PRIMARY KEY, budgetMinutes INTEGER NOT NULL,
                globalPenalty INTEGER NOT NULL, rulesVersion INTEGER NOT NULL, appTargets TEXT NOT NULL
            )""".trimIndent(),
        )
        val zone = db.query("SELECT zone FROM ingest_checkpoint WHERE id = 0").use {
            if (it.moveToFirst()) ZoneId.of(it.getString(0)) else return
        }
        val intervals = mutableMapOf<String, MutableList<Coverage>>()
        db.query("SELECT packageId, start, end FROM foreground_sessions WHERE end > start").use {
            while (it.moveToNext()) {
                intervals.getOrPut(it.getString(0)) { mutableListOf() }.add(Coverage(it.getLong(1), it.getLong(2)))
            }
        }
        val reconstructed = intervals.mapValues { (id, visits) -> reconstructUsage(id, visits, zone) }
        val updates = db.query("SELECT epochDay, packageId, duration, lateNight FROM daily_usage").use {
            buildList {
                while (it.moveToNext()) {
                    val day = it.getLong(0)
                    val id = it.getString(1)
                    val match = reconstructed[id]?.get(day) ?: continue
                    val overnight = match.overnight ?: continue
                    if (match.duration == it.getLong(2) && match.lateNight == it.getLong(3)) {
                        add(arrayOf(overnight, day, id))
                    }
                }
            }
        }
        updates.forEach { db.execSQL("UPDATE daily_usage SET overnight = ? WHERE epochDay = ? AND packageId = ?", it) }
    }
}

private fun reconstructUsage(id: String, visits: List<Coverage>, zone: ZoneId): Map<Long, DailyUsage> =
    mergeUsage(mergeCoverage(visits).flatMap { split(Slice(id, it.start, it.end, false), zone) })
        .associateBy { it.date.toEpochDay() }
