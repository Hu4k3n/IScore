package com.reelcounter.data

import com.reelcounter.analytics.DailyUsage
import java.time.LocalDate

internal class UsageHistory private constructor(private val days: Map<LocalDate, UsageDay>) {
    val firstDay: LocalDate? = days.keys.minOrNull()
    val isEmpty get() = days.isEmpty()

    fun rows(day: LocalDate): List<DailyUsage> = days[day]?.rows.orEmpty()

    fun total(day: LocalDate): Long = days[day]?.total ?: 0L

    fun appRows(packageId: String): Map<LocalDate, DailyUsage> = buildMap {
        days.forEach { (date, day) -> day.byPackage[packageId]?.let { put(date, it) } }
    }

    fun addProvisional(rows: List<DailyUsage>): UsageHistory = update(rows) { current, addition ->
        current?.plus(addition) ?: addition
    }

    fun replaceCommitted(rows: List<DailyUsage>): UsageHistory = update(rows) { _, updated -> updated }

    private fun update(
        updates: List<DailyUsage>,
        combine: (DailyUsage?, DailyUsage) -> DailyUsage,
    ): UsageHistory {
        if (updates.isEmpty()) return this
        val result = days.toMutableMap()
        updates.groupBy { it.date }.forEach { (date, changes) ->
            val rows = days[date]?.byPackage.orEmpty().toMutableMap()
            changes.forEach { row ->
                rows[row.packageId] = combine(rows[row.packageId], row)
            }
            result[date] = UsageDay(rows.values)
        }
        return UsageHistory(result)
    }

    private class UsageDay(usage: Collection<DailyUsage>) {
        val rows = usage.sortedWith(compareByDescending<DailyUsage> { it.duration }.thenBy { it.packageId })
        val byPackage = rows.associateBy { it.packageId }
        val total = rows.sumOf { it.duration }
    }

    companion object {
        fun from(rows: List<DailyUsage> = emptyList()) = UsageHistory(rows.groupBy { it.date }.mapValues {
            UsageDay(it.value)
        })
    }
}
