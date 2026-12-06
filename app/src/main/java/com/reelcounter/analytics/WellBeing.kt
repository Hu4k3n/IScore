package com.reelcounter.analytics

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

const val DEFAULT_SCREEN_BUDGET = 150
const val SCORE_RULES_VERSION = 3
private const val OVERUSE_EXPONENT = 4

enum class BalanceCategory(val label: String, val multiplier: Double) {
    Social("Social", 2.0), General("General", 1.0), Hobbies("Hobbies", 0.5),
}

enum class AppUse(val label: String) { Personal("Personal"), Work("Work"), Utility("Utility") }

data class ScoreAppRule(val category: BalanceCategory, val use: AppUse = AppUse.Personal)

data class ScoreSettings(
    val budgetMinutes: Int = DEFAULT_SCREEN_BUDGET,
    val includeWork: Boolean = false,
    val globalPenalty: Boolean = false,
    val overrides: Map<String, ScoreAppRule> = emptyMap(),
) {
    fun rule(id: String): ScoreAppRule = overrides[id] ?: ScoreAppRule(
        if (defaultCategory(id) == Category.Social) BalanceCategory.Social else BalanceCategory.General,
        if (id in knownUtilities) AppUse.Utility else AppUse.Personal,
    )

    fun eligibleApps(ids: Set<String>): Map<String, BalanceCategory> = ids.mapNotNull { id ->
        val rule = rule(id)
        id.takeIf { rule.use == AppUse.Personal || rule.use == AppUse.Work && includeWork }
            ?.let { it to rule.category }
    }.toMap()
}

private val knownUtilities = setOf(
    "com.android.calculator2", "com.google.android.calculator", "com.sec.android.app.popupcalculator",
    "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
    "com.android.documentsui", "com.google.android.documentsui", "com.sec.android.app.myfiles",
    "com.android.stk", "com.android.stk2",
)

data class ScoreTargets(
    val budgetMinutes: Int,
    val globalPenalty: Boolean,
    val apps: Map<String, BalanceCategory>,
    val version: Int = SCORE_RULES_VERSION,
) {
    fun weightedUsage(usage: Map<String, Double>): Map<String, Double> =
        usage.mapNotNull { (id, minutes) ->
            apps[id]?.takeIf { minutes > 0 }?.let { id to minutes * it.multiplier }
        }.toMap()
}

fun DailyUsage.effectiveMinutes(): Double? = overnight?.let {
    minOf(1440.0, (duration + 0.5 * it) / MINUTE)
}

private fun ricker(ratio: Double): Double = ratio * exp(1 - ratio)

fun scoreBaseline(previousMinutes: Double?, previousBudget: Int?): Double {
    if (previousMinutes == null || previousMinutes == 0.0 || previousBudget == null) return 50.0
    val ratio = previousMinutes / previousBudget
    return if (ratio <= 1) 50 + 15 * ricker(ratio) else 35 + 30 * ricker(ratio)
}

data class BrainScore(
    val value: Int,
    val weightedMinutes: Double,
    val estimated: Boolean,
    val contributions: Map<String, Double> = emptyMap(),
) {
    val tier get() = Tier.forScore(value)
}

fun brainScore(
    targets: ScoreTargets,
    usage: Map<String, Double>,
    coverage: DayCoverage,
    baseline: Double = 50.0,
): BrainScore? {
    if (targets.apps.isEmpty() || coverage == DayCoverage.Missing) return null
    val used = targets.weightedUsage(usage)
    if (used.isEmpty()) return if (coverage == DayCoverage.Complete) BrainScore(50, 0.0, false) else null

    val minutes = used.values.sum()
    val ratio = minutes / targets.budgetMinutes
    val response = ricker(ratio)
    val score = if (ratio <= 1) {
        baseline + (100 - baseline) * response
    } else {
        20 + 80 * response.pow(OVERUSE_EXPONENT)
    }
    val penalty = if (targets.globalPenalty && ratio > 1) {
        sqrt(1 / ratio)
    } else 1.0
    return BrainScore(floor(score * penalty + 0.5).toInt(), minutes, coverage == DayCoverage.Partial, used)
}
