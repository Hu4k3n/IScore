package com.reelcounter.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.room.withTransaction
import com.reelcounter.MainActivity
import com.reelcounter.analytics.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

private const val SETTLE_MS = 5_000L
private const val COMMIT_INTERVAL = 15_000L
private const val DAY = 24 * HOUR

data class TimerFrame(val permitted: Boolean, val elapsedToday: Long?, val corner: Int, val revision: Long)

class UsageRepository(
    private val context: Context,
    private val database: UsageDatabase,
) {
    private val dao = database.usage()
    private val source = AndroidUsage(context)
    private val writer = Mutex()
    private val mutableDashboard = MutableStateFlow(Dashboard())
    val dashboard = mutableDashboard.asStateFlow()
    private var catalog: List<InstalledApp>? = null
    private var packaged = emptyMap<String, InstalledApp>()
    private var eligible = emptySet<String>()
    private var preferences = emptyMap<String, AppPreference>()
    private var projectedHistory: List<DailyUsage>? = null
    private var projectedCoverage: List<Coverage>? = null
    private var scoreTargets: Map<LocalDate, ScoreTargets>? = null
    private var scoreSettings: List<ScoreSettingsRow>? = null
    private var revision = 0L
    private val mutableRevision = MutableStateFlow(0L)
    val timerRevision = mutableRevision.asStateFlow()

    private suspend fun <T> write(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { writer.withLock { block() } }

    private fun invalidateTimer() {
        mutableRevision.value = ++revision
    }

    private suspend fun updateCatalog() {
        val installed = source.installedApps()
        catalog = installed
        packaged = installed.associateBy { it.packageId }
        eligible = packaged.keys
        preferences = dao.preferences().associateBy { it.packageId }
        val stale = preferences.values.filter {
            it.timer && packaged[it.packageId]?.firstInstall != it.timerInstall
        }
        if (stale.isNotEmpty()) {
            database.withTransaction {
                stale.forEach { dao.save(it.copy(timer = false, timerInstall = 0)) }
            }
            preferences = dao.preferences().associateBy { it.packageId }
            invalidateTimer()
        }
    }

    private suspend fun checkpoint(): Checkpoint =
        dao.checkpoint() ?: Checkpoint(zone = ZoneId.systemDefault().id)

    suspend fun setAnalytics(enabled: Boolean, importRecent: Boolean = false) = write {
        val cp = checkpoint()
        val now = System.currentTimeMillis()
        if (enabled && !cp.enabled && context.hasUsageAccess()) {
            val zone = if (cp.zoneCaptured) ZoneId.of(cp.zone) else ZoneId.systemDefault()
            val today = now.date(zone)
            val requested = if (importRecent) today.minusDays(6).start(zone) else now
            val start = maxOf(requested, cp.importBoundary)
            database.withTransaction {
                val generation = cp.generation + 1
                dao.save(CollectionWindow(generation, start, null, zone.id))
                dao.save(cp.copy(
                    generation = generation, enabled = true, cursor = start, zone = zone.id, zoneCaptured = true,
                    state = if (start == now) encodeState(visibleActivityState(start)) else "",
                    boot = boot(), clockOffset = now - SystemClock.elapsedRealtime(),
                ))
            }
            CatchUpWorker.schedule(context)
        } else if (!enabled && cp.enabled) {
            val fresh = if (context.hasUsageAccess()) ingest(cp, now, flush = true).first else cp
            close(fresh, now)
        }
        invalidateTimer()
        refreshLocked()
    }

    private fun visibleActivityState(start: Long) = ForegroundState(
        candidates = mapOf(context.packageName to MainActivity::class.java.name),
        interactive = true, locked = false, known = true,
        visit = Visit(context.packageName, start, false),
    )

    private suspend fun close(cp: Checkpoint, now: Long) {
        database.withTransaction {
            dao.window(cp.generation)?.let { dao.save(it.copy(end = maxOf(it.start, cp.cursor))) }
            dao.save(cp.copy(
                enabled = false, generation = cp.generation + 1,
                importBoundary = maxOf(cp.importBoundary, cp.cursor, now), state = "",
            ))
        }
        invalidateTimer()
    }

    suspend fun deleteHistory() = write {
        val cp = checkpoint()
        val now = System.currentTimeMillis()
        val generation = cp.generation + 1
        database.withTransaction {
            dao.clearSessions()
            dao.clearDaily()
            dao.clearCoverage()
            dao.clearWindows()
            dao.clearScoreTargets()
            dao.save(cp.copy(
                generation = generation, cursor = now, importBoundary = now,
                state = if (cp.enabled) encodeState(visibleActivityState(now)) else "",
                boot = boot(), clockOffset = now - SystemClock.elapsedRealtime(),
            ))
            if (cp.enabled) dao.save(CollectionWindow(generation, now, null, cp.zone))
        }
        projectedHistory = null
        projectedCoverage = null
        scoreTargets = null
        invalidateTimer()
        refreshLocked()
    }

    suspend fun setCorner(corner: Int) = write {
        dao.save(checkpoint().copy(corner = corner.coerceIn(0, 3)))
        invalidateTimer()
        refreshLocked()
    }

    suspend fun editScoreSettings(edit: (ScoreSettings) -> ScoreSettings) = write {
        val zone = ZoneId.of(checkpoint().zone)
        val effectiveDay = System.currentTimeMillis().date(zone).plusDays(1)
        val revisions = scoreSettings ?: dao.scoreSettings().also { scoreSettings = it }
        val updated = edit(revisions.settingsOn(effectiveDay))
        require(updated.budgetMinutes in 1..1440)
        dao.saveScoreSettings(ScoreSettingsRow(effectiveDay.toEpochDay(), updated))
        scoreSettings = null
        refreshLocked()
    }

    suspend fun edit(id: String, edit: (AppPreference) -> AppPreference) = write {
        val previous = dao.preference(id) ?: AppPreference(id)
        val updated = edit(previous)
        val valid = if (updated.timer && packaged[id] != null) {
            updated.copy(timerInstall = packaged.getValue(id).firstInstall)
        } else {
            updated.copy(timer = false, timerInstall = 0)
        }
        dao.save(valid)
        preferences = preferences + (id to valid)
        if (valid.timer != previous.timer || valid.timerInstall != previous.timerInstall) invalidateTimer()
        refreshLocked()
    }

    suspend fun packageRemoved(id: String) = write {
        dao.preference(id)?.let { dao.save(it.copy(timer = false, timerInstall = 0)) }
        updateCatalog()
        invalidateTimer()
        refreshLocked()
    }

    suspend fun refresh(reloadApps: Boolean = false): Boolean = write {
        if (reloadApps || catalog == null) updateCatalog()
        refreshLocked()
    }

    suspend fun timerStatus(): Boolean = write {
        if (catalog == null) updateCatalog()
        val cp = checkpoint()
        if (cp.enabled && !context.hasUsageAccess()) close(cp, System.currentTimeMillis())
        cp.enabled && context.hasUsageAccess() && selectedApps().isNotEmpty()
    }

    private fun selectedApps() = preferences.values.filter {
        it.timer && packaged[it.packageId]?.firstInstall == it.timerInstall
    }.mapTo(mutableSetOf()) { it.packageId }

    suspend fun timerFrame(): TimerFrame = write {
        if (catalog == null) updateCatalog()
        val cp = checkpoint()
        val now = System.currentTimeMillis()
        if (cp.enabled && !context.hasUsageAccess()) {
            close(cp, now)
            return@write TimerFrame(false, null, cp.corner, revision)
        }
        val selected = selectedApps()
        if (!cp.enabled || selected.isEmpty()) return@write TimerFrame(false, null, cp.corner, revision)
        val (_, provisional) = ingest(cp, now)
        val visit = provisional?.state?.visit?.takeIf { it.packageId in selected }
        val elapsedToday = if (provisional != null && visit != null) {
            val zone = ZoneId.of(cp.zone)
            val day = now.date(zone)
            val committed = dao.dailyDuration(day.toEpochDay(), visit.packageId) ?: 0L
            committed + provisional.foregroundDurationSince(visit.packageId, day.start(zone))
        } else null
        TimerFrame(true, elapsedToday, cp.corner, revision)
    }

    private suspend fun refreshLocked(): Boolean {
        if (catalog == null) updateCatalog()
        val now = System.currentTimeMillis()
        val access = context.hasUsageAccess()
        var cp = checkpoint()
        if (cp.enabled && !access) {
            close(cp, now)
            cp = checkpoint()
        }
        val provisional = if (cp.enabled) ingest(cp, now).second else null
        val zone = ZoneId.of(cp.zone)
        val history = projectedHistory ?: dao.days().map { it.metric() }.also { projectedHistory = it }
        val coverage = projectedCoverage ?: dao.coverage().map { Coverage(it.start, it.end) }.also { projectedCoverage = it }
        val measured = mergeUsage(history + provisional?.slices.orEmpty().flatMap { split(it, zone) })
        val observed = mergeCoverage(coverage + provisional?.coverage.orEmpty())
        val revisions = scoreSettings ?: dao.scoreSettings().also { scoreSettings = it }
        val targets = refreshScoreTargets(now, zone, measured, observed, revisions, cp.enabled)
        mutableDashboard.value = Dashboard(
            zone, now, cp.enabled, access, catalog.orEmpty(), preferences,
            measured, observed, provisional?.state?.visit, cp.corner,
            targets, revisions.settingsOn(now.date(zone).plusDays(1)),
        )
        return provisional != null || !cp.enabled
    }

    private suspend fun refreshScoreTargets(
        now: Long,
        zone: ZoneId,
        usage: List<DailyUsage>,
        observed: List<Coverage>,
        revisions: List<ScoreSettingsRow>,
        enabled: Boolean,
    ): Map<LocalDate, ScoreTargets> {
        val saved = scoreTargets ?: dao.scoreTargets()
            .associate { LocalDate.ofEpochDay(it.epochDay) to it.targets() }.also { scoreTargets = it }
        val today = now.date(zone)
        val missingDays = buildSet {
            for (interval in observed) {
                val last = minOf(today, (interval.end - 1).date(zone))
                generateSequence(interval.start.date(zone)) { it.plusDays(1) }
                    .takeWhile { it <= last }
                    .filter { it !in saved || saved[it]?.version == 2 }
                    .forEach(::add)
            }
            if (enabled && (today !in saved || saved[today]?.version == 2)) add(today)
        }
        if (missingDays.isEmpty()) return saved

        val byDate = usage.groupBy { it.date }
        val additions = missingDays.sorted().associateWith { day ->
            val settings = revisions.settingsOn(day)
            val population = if (day == today) {
                eligible
            } else {
                // Retained usage can identify apps removed since this reporting date.
                val previouslyInstalled = packaged.values.filter { it.firstInstall.date(zone) <= day }.map { it.packageId }
                val recorded = (0L..14).flatMap { byDate[day.minusDays(it)].orEmpty() }.map { it.packageId }
                (previouslyInstalled + recorded).toSet()
            }
            // Version 2 snapshots only stored the Social apps.
            val previous = saved[day]
            val apps = settings.eligibleApps(population) + previous?.apps.orEmpty()
            ScoreTargets(previous?.budgetMinutes ?: settings.budgetMinutes, previous?.globalPenalty ?: settings.globalPenalty, apps)
        }
        database.withTransaction {
            dao.saveScoreTargets(additions.map { (day, targets) -> ScoreTargetsRow(day.toEpochDay(), targets) })
        }
        return (saved + additions).also { scoreTargets = it }
    }

    private suspend fun ingest(cp: Checkpoint, now: Long, flush: Boolean = false): Pair<Checkpoint, Replay?> {
        val currentBoot = boot()
        val offset = now - SystemClock.elapsedRealtime()
        val bootChanged = cp.boot != currentBoot
        val clockChanged = abs(offset - cp.clockOffset) > SETTLE_MS
        val interrupted = bootChanged || clockChanged
        val queryFrom = when {
            interrupted -> maxOf(cp.cursor, if (bootChanged) offset else now)
            cp.cursor < now - DAY -> maxOf(cp.cursor, now - 7 * DAY)
            else -> cp.cursor
        }
        val resetState = interrupted || now - cp.cursor > DAY
        val initial = if (resetState) ForegroundState() else decodeState(cp.state)
        if (queryFrom >= now) {
            if (interrupted) commit(cp, queryFrom, initial, null, currentBoot, offset)
            return checkpoint() to null
        }
        val events = source.events(queryFrom, now) ?: return cp to null
        // An empty OS history cannot establish coverage after a long gap. Begin at
        // the first usable event, and leave any ambiguous or unobserved interval blank.
        if (resetState && events.isEmpty() && !flush) {
            if (interrupted) commit(cp, queryFrom, initial, null, currentBoot, offset)
            return checkpoint() to null
        }
        val stableUntil = if (flush) now else (now - SETTLE_MS).coerceAtLeast(queryFrom)
        val shouldCommit = flush || interrupted || stableUntil - cp.cursor >= COMMIT_INTERVAL
        if (!shouldCommit) return cp to replay(initial, events, queryFrom, now, eligible)
        val stable = replay(initial, events, queryFrom, stableUntil, eligible)
        val updated = commit(cp, stableUntil, stable.state, stable, currentBoot, offset)
        return updated to replay(stable.state, events, stableUntil, now, eligible)
    }

    private suspend fun commit(
        cp: Checkpoint, until: Long, state: ForegroundState, stable: Replay?, boot: Int, offset: Long,
    ): Checkpoint {
        val updated = cp.copy(cursor = until, state = encodeState(state), boot = boot, clockOffset = offset)
        val zone = ZoneId.of(cp.zone)
        database.withTransaction {
            if (stable != null) {
                val additions = mergeUsage(stable.slices.flatMap { split(it, zone) })
                if (additions.isNotEmpty()) {
                    val existing = dao.daysSince(additions.minOf { it.date.toEpochDay() })
                        .associateBy { it.epochDay to it.packageId }
                    dao.saveDaily(additions.map { addition ->
                        val date = addition.date.toEpochDay()
                        val total = existing[date to addition.packageId]?.metric()?.plus(addition) ?: addition
                        DailyRow(date, total.packageId, total.duration, total.opens, total.lastUsed, total.lateNight, total.overnight)
                    })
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
            }
            if (cp.boot != boot || abs(cp.clockOffset - offset) > SETTLE_MS) {
                dao.window(cp.generation)?.let { dao.save(it.copy(end = maxOf(it.start, cp.cursor))) }
                val generation = cp.generation + 1
                dao.save(CollectionWindow(generation, until, null, cp.zone))
                dao.save(updated.copy(generation = generation))
            } else {
                dao.save(updated)
            }
        }
        projectedHistory = null
        projectedCoverage = null
        return checkpoint()
    }

    private fun boot() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
}

private fun List<ScoreSettingsRow>.settingsOn(day: LocalDate): ScoreSettings =
    lastOrNull { it.effectiveDay <= day.toEpochDay() }?.settings() ?: ScoreSettings()

private fun encodeState(state: ForegroundState): String = JSONObject().apply {
    put("candidates", JSONObject(state.candidates))
    put("entries", JSONObject(state.entries))
    state.interactive?.let { put("interactive", it) }
    state.locked?.let { put("locked", it) }
    put("known", state.known)
    state.visit?.let { put("visit", encodeVisit(it)) }
    state.handoff?.let {
        put("handoff", JSONObject().put("visit", encodeVisit(it.visit))
            .put("activity", it.activity).put("pausedAt", it.pausedAt))
    }
}.toString()

private fun encodeVisit(visit: Visit) =
    JSONObject().put("package", visit.packageId).put("start", visit.start).put("open", visit.open)

private fun decodeVisit(json: JSONObject) = Visit(json.getString("package"), json.getLong("start"), json.getBoolean("open"))

private fun decodeState(encoded: String): ForegroundState {
    if (encoded.isBlank()) return ForegroundState()
    val json = JSONObject(encoded)
    val candidates = json.getJSONObject("candidates")
    val entries = json.getJSONObject("entries")
    return ForegroundState(
        candidates.keys().asSequence().associateWith(candidates::getString),
        json.optBoolean("interactive").takeIf { json.has("interactive") },
        json.optBoolean("locked").takeIf { json.has("locked") },
        json.optBoolean("known"),
        json.optJSONObject("visit")?.let(::decodeVisit),
        entries.keys().asSequence().associateWith(entries::getLong),
        json.optJSONObject("handoff")?.let {
            ActivityHandoff(decodeVisit(it.getJSONObject("visit")), it.getString("activity"), it.getLong("pausedAt"))
        },
    )
}
