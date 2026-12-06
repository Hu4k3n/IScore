package com.reelcounter.data

import com.reelcounter.analytics.*
import java.time.LocalDate
import java.time.ZoneId

data class Dashboard(
    val zone: ZoneId = ZoneId.systemDefault(),
    val now: Long = System.currentTimeMillis(),
    val enabled: Boolean = false,
    val access: Boolean = false,
    val apps: List<InstalledApp> = emptyList(),
    val preferences: Map<String, AppPreference> = emptyMap(),
    val history: List<DailyUsage> = emptyList(),
    val observed: List<Coverage> = emptyList(),
    val visit: Visit? = null,
    val corner: Int = 1,
    val scoreTargets: Map<LocalDate, ScoreTargets> = emptyMap(),
    val nextScoreSettings: ScoreSettings = ScoreSettings(),
) {
    val today get() = now.date(zone)
    private val byDay = history.groupBy { it.date }
    val firstDay get() = minOf(history.minOfOrNull { it.date } ?: today, observed.firstOrNull()?.start?.date(zone) ?: today)
    private val installed = apps.associateBy { it.packageId }

    fun rows(day: LocalDate) = byDay[day].orEmpty().sortedWith(
        compareByDescending<DailyUsage> { it.duration }.thenBy { it.packageId },
    )

    fun app(id: String) = installed[id]
    fun label(id: String) = app(id)?.label ?: id
    fun preference(id: String) = preferences[id] ?: AppPreference(id)
    fun coverage(day: LocalDate) = dayCoverage(day, zone, now, observed)
    fun total(day: LocalDate) = rows(day).sumOf { it.duration }
    fun social(day: LocalDate) = rows(day).filter { preference(it.packageId).category == Category.Social }

    private fun scoringUse(day: LocalDate, targets: ScoreTargets): Map<String, Double?> =
        byDay[day].orEmpty().filter { it.duration > 0 && it.packageId in targets.apps }
            .associate { it.packageId to it.effectiveMinutes() }

    fun brainScore(day: LocalDate): BrainScore? {
        val targets = scoreTargets[day]?.takeIf { it.version == SCORE_RULES_VERSION } ?: return null
        val covered = coverage(day)
        if (covered == DayCoverage.Missing) return null
        val used = scoringUse(day, targets)
        val usable = used.mapNotNull { (id, minutes) -> minutes?.let { id to it } }.toMap()
        val scoringCoverage = if (covered == DayCoverage.Complete && usable.size < used.size) DayCoverage.Partial else covered
        val yesterday = day.minusDays(1)
        val previous = scoreTargets[yesterday]?.takeIf {
            it.version == SCORE_RULES_VERSION && coverage(yesterday) == DayCoverage.Complete
        }
        val previousMinutes = previous?.let {
            val usage = scoringUse(yesterday, it)
            if (usage.containsValue(null)) null else {
                val measured = usage.mapValues { (_, minutes) -> checkNotNull(minutes) }
                it.weightedUsage(measured).values.sum()
            }
        }
        return brainScore(targets, usable, scoringCoverage, scoreBaseline(previousMinutes, previous?.budgetMinutes))
    }
}
