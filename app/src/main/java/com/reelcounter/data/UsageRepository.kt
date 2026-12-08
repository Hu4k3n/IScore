package com.reelcounter.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.room.withTransaction
import com.reelcounter.MainActivity
import com.reelcounter.analytics.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal enum class RefreshResult { Updated, NoProgress, Disabled, AccessLost, Retry }

private data class IngestResult(
    val checkpoint: Checkpoint,
    val outcome: RefreshResult,
    val provisional: Replay? = null,
)

data class TimerFrame(val permitted: Boolean, val elapsedToday: Long?, val corner: Int, val revision: Long)

internal class UsageRepository(
    private val context: Context,
    private val database: UsageDatabase,
    private val source: UsageSource = AndroidUsage(context),
    private val clock: UsageClock = UsageClock {
        UsageTime(
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime(),
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
        )
    },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val dao = database.usage()
    private val writer = Mutex()
    private val mutableDashboard = MutableStateFlow(Dashboard())
    val dashboard = mutableDashboard.asStateFlow()
    private var catalog: List<InstalledApp>? = null
    private var packaged = emptyMap<String, InstalledApp>()
    private var eligible = emptySet<String>()
    private var preferences: Map<String, AppPreference>? = null
    private var projectedHistory: UsageHistory? = null
    private var projectedCoverage: List<Coverage>? = null
    private var scoreTargets: Map<LocalDate, ScoreTargets?>? = null
    private val unprojectedCoverage = mutableListOf<Coverage>()
    private var scoreSettings: List<ScoreSettingsRow>? = null
    private var revision = 0L
    private val mutableRevision = MutableStateFlow(0L)
    val timerRevision = mutableRevision.asStateFlow()

    private suspend fun <T> write(block: suspend () -> T): T =
        withContext(dispatcher) { writer.withLock { block() } }

    private fun invalidateTimer() {
        mutableRevision.value = ++revision
    }

    private suspend fun updateCatalog() {
        val installed = source.installedApps()
        val nextCatalog = installed.associateBy { it.packageId }
        val loadedPreferences = dao.preferences().associateBy { it.packageId }
        val stale = loadedPreferences.values.filter {
            it.timer && nextCatalog[it.packageId]?.firstInstall != it.timerInstall
        }
        val replacements = stale.map { it.copy(timer = false, timerInstall = 0) }
        if (replacements.isNotEmpty()) {
            preferences = null
            invalidateTimer()
            database.withTransaction {
                replacements.forEach { dao.save(it) }
            }
        }
        catalog = installed
        packaged = nextCatalog
        eligible = nextCatalog.keys
        preferences = loadedPreferences + replacements.associateBy { it.packageId }
    }

    private suspend fun preferenceRows(): Map<String, AppPreference> =
        preferences ?: dao.preferences().associateBy { it.packageId }.also { preferences = it }

    private suspend fun checkpoint(): Checkpoint =
        dao.checkpoint() ?: Checkpoint(zone = ZoneId.systemDefault().id)

    suspend fun setAnalytics(enabled: Boolean, importRecent: Boolean = false) = write {
        val cp = checkpoint()
        val time = clock.read()
        val now = time.wall
        if (enabled && !cp.enabled && source.hasAccess()) {
            val zone = if (cp.zoneCaptured) ZoneId.of(cp.zone) else ZoneId.systemDefault()
            val today = now.date(zone)
            val requested = if (importRecent) today.minusDays(6).start(zone) else now
            val reliableClock = !ingestTiming(cp.cursor, cp.boot, cp.clockOffset, time).newGeneration
            val start = collectionStart(requested, cp.importBoundary, reliableClock, now)
            database.withTransaction {
                val generation = cp.generation + 1
                dao.save(CollectionWindow(generation, start, null, zone.id))
                dao.save(cp.copy(
                    generation = generation, enabled = true, cursor = start, zone = zone.id, zoneCaptured = true,
                    state = if (start == now) ForegroundStateCodec.encode(visibleActivityState(start)) else "",
                    boot = time.boot, clockOffset = time.offset,
                ))
            }
        } else if (!enabled && cp.enabled) {
            val fresh = if (source.hasAccess()) ingest(cp, time, flush = true).checkpoint else cp
            close(fresh, now)
        }
        invalidateTimer()
        refreshLocked().also { reconcileCatchUpLocked() }
    }

    suspend fun reconcileCatchUp() = write { reconcileCatchUpLocked() }

    private suspend fun reconcileCatchUpLocked() {
        if (checkpoint().enabled) CatchUpWorker.schedule(context) else CatchUpWorker.cancel(context)
    }

    private fun visibleActivityState(start: Long) = ForegroundState(
        candidates = mapOf(context.packageName to MainActivity::class.java.name),
        interactive = true, locked = false, known = true,
        visit = Visit(context.packageName, start, false),
    )

    private suspend fun close(cp: Checkpoint, now: Long) {
        invalidateTimer()
        database.withTransaction {
            dao.window(cp.generation)?.let { dao.save(it.copy(end = maxOf(it.start, cp.cursor))) }
            dao.save(cp.copy(
                enabled = false, generation = cp.generation + 1,
                importBoundary = maxOf(cp.importBoundary, cp.cursor, now), state = "",
            ))
        }
    }

    suspend fun deleteHistory() = write {
        val cp = checkpoint()
        val time = clock.read()
        val now = time.wall
        val generation = cp.generation + 1
        projectedHistory = null
        projectedCoverage = null
        scoreTargets = null
        unprojectedCoverage.clear()
        invalidateTimer()
        database.withTransaction {
            dao.clearSessions()
            dao.clearDaily()
            dao.clearCoverage()
            dao.clearWindows()
            dao.clearScoreTargets()
            dao.save(cp.copy(
                generation = generation, cursor = now, importBoundary = maxOf(cp.importBoundary, cp.cursor, now),
                state = if (cp.enabled) ForegroundStateCodec.encode(visibleActivityState(now)) else "",
                boot = time.boot, clockOffset = time.offset,
            ))
            if (cp.enabled) dao.save(CollectionWindow(generation, now, null, cp.zone))
        }
        refreshLocked()
    }

    suspend fun setCorner(corner: Int) = write {
        invalidateTimer()
        dao.save(checkpoint().copy(corner = corner.coerceIn(0, 3)))
        refreshLocked()
    }

    suspend fun editScoreSettings(edit: (ScoreSettings) -> ScoreSettings) = write {
        val zone = ZoneId.of(checkpoint().zone)
        val effectiveDay = clock.read().wall.date(zone).plusDays(1)
        val revisions = scoreSettings ?: dao.scoreSettings().also { scoreSettings = it }
        val updated = edit(revisions.settingsOn(effectiveDay))
        require(updated.budgetMinutes in 1..1440)
        scoreSettings = null
        dao.saveScoreSettings(ScoreSettingsRow(effectiveDay.toEpochDay(), updated))
        refreshLocked()
    }

    suspend fun edit(id: String, edit: (AppPreference) -> AppPreference) = write {
        if (catalog == null) updateCatalog()
        val previous = dao.preference(id) ?: AppPreference(id)
        val updated = edit(previous)
        val valid = if (updated.timer && packaged[id] != null) {
            updated.copy(timerInstall = packaged.getValue(id).firstInstall)
        } else {
            updated.copy(timer = false, timerInstall = 0)
        }
        val cached = preferences
        preferences = null
        if (valid.timer != previous.timer || valid.timerInstall != previous.timerInstall) invalidateTimer()
        dao.save(valid)
        preferences = cached?.plus(id to valid)
        refreshLocked()
    }

    suspend fun packageRemoved(id: String) = write {
        catalog = null
        preferences = null
        invalidateTimer()
        dao.preference(id)?.let { dao.save(it.copy(timer = false, timerInstall = 0)) }
        updateCatalog()
        refreshLocked()
    }

    suspend fun refresh(reloadApps: Boolean = false): RefreshResult = write {
        if (reloadApps || catalog == null) updateCatalog()
        refreshLocked()
    }

    suspend fun timerStatus(): Boolean = write {
        if (catalog == null) updateCatalog()
        val cp = checkpoint()
        if (cp.enabled && !source.hasAccess()) close(cp, clock.read().wall)
        cp.enabled && source.hasAccess() && selectedApps().isNotEmpty()
    }

    private suspend fun selectedApps() = preferenceRows().values.filter {
        it.timer && packaged[it.packageId]?.firstInstall == it.timerInstall
    }.mapTo(mutableSetOf()) { it.packageId }

    suspend fun timerFrame(): TimerFrame = write {
        if (catalog == null) updateCatalog()
        val cp = checkpoint()
        val time = clock.read()
        val now = time.wall
        if (cp.enabled && !source.hasAccess()) {
            close(cp, now)
            return@write TimerFrame(false, null, cp.corner, revision)
        }
        val selected = selectedApps()
        if (!cp.enabled || selected.isEmpty()) return@write TimerFrame(false, null, cp.corner, revision)
        val result = ingest(cp, time)
        if (result.outcome == RefreshResult.AccessLost) {
            close(result.checkpoint, now)
            return@write TimerFrame(false, null, cp.corner, revision)
        }
        val provisional = result.provisional
        val visit = provisional?.state?.visit?.takeIf { it.packageId in selected }
        val elapsedToday = if (provisional != null && visit != null) {
            val zone = ZoneId.of(cp.zone)
            val day = now.date(zone)
            val committed = dao.dailyDuration(day.toEpochDay(), visit.packageId) ?: 0L
            committed + provisional.foregroundDurationSince(visit.packageId, day.start(zone))
        } else null
        TimerFrame(true, elapsedToday, cp.corner, revision)
    }

    private suspend fun refreshLocked(): RefreshResult {
        if (catalog == null) updateCatalog()
        val time = clock.read()
        val now = time.wall
        val access = source.hasAccess()
        var cp = checkpoint()
        val ingest = when {
            !cp.enabled -> IngestResult(cp, RefreshResult.Disabled)
            !access -> IngestResult(cp, RefreshResult.AccessLost)
            else -> ingest(cp, time)
        }
        cp = ingest.checkpoint
        if (ingest.outcome == RefreshResult.AccessLost) {
            close(cp, now)
            cp = checkpoint()
        }
        val provisional = ingest.provisional
        val zone = ZoneId.of(cp.zone)
        val history = projectedHistory ?: UsageHistory.from(dao.days().map(DailyRow::metric))
            .also { projectedHistory = it }
        val coverage = projectedCoverage ?: dao.coverage().map { Coverage(it.start, it.end) }.also { projectedCoverage = it }
        val measured = history.addProvisional(provisional?.slices.orEmpty().flatMap { split(it, zone) })
        val observed = mergeCoverage(coverage + provisional?.coverage.orEmpty())
        val revisions = scoreSettings ?: dao.scoreSettings().also { scoreSettings = it }
        val targets = refreshScoreTargets(now, zone, measured, observed, provisional?.coverage.orEmpty(), revisions, cp.enabled)
        mutableDashboard.value = Dashboard(
            zone = zone,
            now = now,
            enabled = cp.enabled,
            access = access && ingest.outcome != RefreshResult.AccessLost,
            apps = catalog.orEmpty(),
            preferences = preferenceRows().mapValues { (_, row) -> AppUsagePreference(row.category, row.goalMinutes, row.timer) },
            usage = measured,
            observed = observed,
            visit = provisional?.state?.visit,
            corner = cp.corner,
            scoreTargets = targets,
            nextScoreSettings = revisions.settingsOn(now.date(zone).plusDays(1)),
        )
        return ingest.outcome
    }

    private suspend fun refreshScoreTargets(
        now: Long,
        zone: ZoneId,
        usage: UsageHistory,
        observed: List<Coverage>,
        provisionalCoverage: List<Coverage>,
        revisions: List<ScoreSettingsRow>,
        enabled: Boolean,
    ): Map<LocalDate, ScoreTargets?> {
        val cached = scoreTargets
        val saved = cached ?: dao.scoreTargets().associate { LocalDate.ofEpochDay(it.epochDay) to it.targets() }
        // Existing rows with unreadable data are kept in the map to prevent automatic replacement.
        val candidates = if (cached == null) observed else mergeCoverage(unprojectedCoverage + provisionalCoverage)
        val today = now.date(zone)
        val missingDays = buildSet {
            for (interval in candidates) {
                val last = minOf(today, (interval.end - 1).date(zone))
                generateSequence(interval.start.date(zone)) { it.plusDays(1) }
                    .takeWhile { it <= last }
                    .filter { it !in saved || saved[it]?.version == 2 }
                    .forEach(::add)
            }
            if (enabled && (today !in saved || saved[today]?.version == 2)) add(today)
        }
        if (missingDays.isEmpty()) {
            scoreTargets = saved
            unprojectedCoverage.clear()
            return saved
        }

        val additions = missingDays.sorted().associateWith { day ->
            val settings = revisions.settingsOn(day)
            val population = if (day == today) {
                eligible
            } else {
                // Retained usage can identify apps removed since this reporting date.
                val previouslyInstalled = packaged.values.filter { it.firstInstall.date(zone) <= day }.map { it.packageId }
                val recorded = (0L..14).flatMap { usage.rows(day.minusDays(it)) }.map { it.packageId }
                (previouslyInstalled + recorded).toSet()
            }
            // Version 2 snapshots only stored the Social apps.
            val previous = saved[day]
            val apps = settings.eligibleApps(population) + previous?.apps.orEmpty()
            ScoreTargets(previous?.budgetMinutes ?: settings.budgetMinutes, previous?.globalPenalty ?: settings.globalPenalty, apps)
        }
        scoreTargets = null
        database.withTransaction {
            dao.saveScoreTargets(additions.map { (day, targets) -> ScoreTargetsRow(day.toEpochDay(), targets) })
        }
        unprojectedCoverage.clear()
        return (saved + additions).also { scoreTargets = it }
    }

    private suspend fun ingest(cp: Checkpoint, time: UsageTime, flush: Boolean = false): IngestResult {
        val timing = ingestTiming(cp.cursor, cp.boot, cp.clockOffset, time)
        // Persist the new anchor before reading events. A failed query or process death
        // must not leave us retrying an anchor from the previous wall-clock timeline.
        val checkpoint = if (timing.newGeneration) {
            resetCollectionWindow(cp, timing.start, time)
        } else {
            cp
        }
        val from = timing.start
        val now = time.wall
        if (from >= now) return IngestResult(checkpoint, RefreshResult.NoProgress)

        val events = when (val read = source.events(from, now)) {
            is UsageRead.Available -> read.events
            UsageRead.AccessLost -> return IngestResult(checkpoint, RefreshResult.AccessLost)
            UsageRead.DeviceLocked -> return IngestResult(checkpoint, RefreshResult.NoProgress)
            UsageRead.TemporarilyUnavailable -> return IngestResult(checkpoint, RefreshResult.Retry)
        }
        val initial = if (timing.resetState) ForegroundState() else ForegroundStateCodec.decode(checkpoint.state)
        if (timing.resetState && events.isEmpty() && !flush) {
            return IngestResult(checkpoint, RefreshResult.NoProgress)
        }
        val stableUntil = if (flush) now else (now - SETTLE_MS).coerceAtLeast(from)
        if (!flush && stableUntil - checkpoint.cursor < COMMIT_INTERVAL) {
            return IngestResult(checkpoint, RefreshResult.Updated, replay(initial, events, from, now, eligible))
        }
        val stable = replay(initial, events, from, stableUntil, eligible)
        val updated = commit(checkpoint, stableUntil, stable)
        return IngestResult(updated, RefreshResult.Updated, replay(stable.state, events, stableUntil, now, eligible))
    }

    private suspend fun resetCollectionWindow(cp: Checkpoint, start: Long, time: UsageTime): Checkpoint {
        val updated = cp.copy(
            cursor = start, state = "", generation = cp.generation + 1,
            importBoundary = maxOf(cp.importBoundary, start),
            boot = time.boot, clockOffset = time.offset,
        )
        database.withTransaction {
            dao.window(cp.generation)?.let { dao.save(it.copy(end = maxOf(it.start, cp.cursor))) }
            dao.save(CollectionWindow(updated.generation, start, null, cp.zone))
            dao.save(updated)
        }
        return updated
    }

    private suspend fun commit(cp: Checkpoint, until: Long, stable: Replay): Checkpoint {
        val updated = cp.copy(cursor = until, state = ForegroundStateCodec.encode(stable.state))
        val zone = ZoneId.of(cp.zone)
        val maintainedHistory = projectedHistory
        val maintainedCoverage = projectedCoverage
        val maintainedTargets = scoreTargets
        projectedHistory = null
        projectedCoverage = null
        scoreTargets = null
        val committed = database.withTransaction {
            val additions = mergeUsage(stable.slices.flatMap { split(it, zone) })
            val rows = if (additions.isEmpty()) {
                emptyList()
            } else {
                val existing = dao.daysBetween(
                    additions.minOf { it.date.toEpochDay() }, additions.maxOf { it.date.toEpochDay() },
                ).associateBy { it.epochDay to it.packageId }
                additions.map { addition ->
                    val date = addition.date.toEpochDay()
                    val total = existing[date to addition.packageId]?.metric()?.plus(addition) ?: addition
                    DailyRow(date, total.packageId, total.duration, total.opens, total.lastUsed, total.lateNight, total.overnight)
                }.also { dao.saveDaily(it) }
            }
            if (stable.coverage.isNotEmpty()) {
                val previous = dao.lastCoverage(cp.generation)
                val ranges = mergeCoverage(listOfNotNull(previous?.let { Coverage(it.start, it.end) }) + stable.coverage)
                dao.saveCoverage(ranges.map { CoverageRow(cp.generation, it.start, it.end) })
            }
            val visits = stable.slices.associateBy { it.packageId to it.visitStart }.values
            dao.saveSessions(visits.map {
                SessionRow(cp.generation, it.packageId, it.visitStart, it.end, it.visitOpen)
            })
            dao.compact(until - 30 * DAY)
            dao.save(updated)
            rows
        }
        projectedHistory = maintainedHistory?.replaceCommitted(committed.map(DailyRow::metric))
        projectedCoverage = maintainedCoverage?.let { mergeCoverage(it + stable.coverage) }
        scoreTargets = maintainedTargets
        if (maintainedTargets != null && stable.coverage.isNotEmpty()) {
            val pending = mergeCoverage(unprojectedCoverage + stable.coverage)
            unprojectedCoverage.clear()
            unprojectedCoverage.addAll(pending)
        }
        return updated
    }
}

private fun List<ScoreSettingsRow>.settingsOn(day: LocalDate): ScoreSettings {
    val epochDay = day.toEpochDay()
    return asReversed().firstNotNullOfOrNull { if (it.effectiveDay <= epochDay) it.settings() else null }
        ?: ScoreSettings()
}
