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
    val firstCollectionStart: Long? = null,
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
    fun score(day: LocalDate): BrainScore? {
        val used = rows(day).filter { preference(it.packageId).counted }
        val coverage = coverage(day)
        val first = firstCollectionStart
        val continuousSinceSetup = day == today && enabled && first != null && first.date(zone) == day &&
            observed.any { it.start <= first && it.end >= now }
        return brainScore(
            if (continuousSinceSetup) DayCoverage.Complete else coverage,
            used.isNotEmpty() || apps.any { preference(it.packageId).counted },
            used.map { Contribution(it.packageId, it.duration, preference(it.packageId).category) },
            allowEstimate = day == today && enabled,
        )
    }
}
