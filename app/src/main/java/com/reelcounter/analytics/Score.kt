package com.reelcounter.analytics

const val WEIGHTED_MINUTES_PER_POINT = 4

enum class Category(val label: String) { Social("Social Media"), Other("Other") }

enum class Tier(
    val minimum: Int,
    val label: String,
    val color: Long,
    val speed: Float,
    val shakeMs: Int = 0,
    val heatMs: Int = 0,
) {
    Grass(85, "Touching Grass", 0xFFA0EFBB, 0f),
    Casual(70, "Casual Scroller", 0xFF78E5E6, .10f),
    Regular(50, "Feed Regular", 0xFFA0B4FF, .40f, 3000),
    More(25, "One More Scroll", 0xFFFFC77F, .75f, 1000, 4000),
    Online(0, "Chronically Online", 0xFFFF8998, .90f, 1000, 1000);

    companion object {
        fun forScore(score: Int) = entries.first { score >= it.minimum }
    }
}

data class Contribution(val packageId: String, val duration: Long, val category: Category) {
    val doubledWeight get() = duration * if (category == Category.Social) 3 else 2
}

data class BrainScore(val value: Int, val contributions: List<Contribution>, val estimated: Boolean) {
    val tier get() = Tier.forScore(value)
    val counted get() = contributions.sumOf { it.duration }
    val weighted get() = contributions.sumOf { it.doubledWeight } / 2
}

fun brainScore(
    coverage: DayCoverage,
    hasCountedApps: Boolean,
    contributions: List<Contribution>,
    allowEstimate: Boolean = false,
): BrainScore? {
    if (!hasCountedApps) return null
    val weighted = contributions.sumOf { it.doubledWeight }
    val estimated = allowEstimate && coverage == DayCoverage.Partial && weighted > 0
    if (coverage != DayCoverage.Complete && !estimated) return null
    val penalty = weighted / (2 * WEIGHTED_MINUTES_PER_POINT * MINUTE)
    return BrainScore(
        (100 - penalty).coerceAtLeast(0).toInt(),
        contributions.sortedByDescending { it.doubledWeight },
        estimated,
    )
}

private val socialApps = setOf(
    "com.instagram.android", "com.instagram.lite", "com.zhiliaoapp.musically",
    "com.ss.android.ugc.trill", "com.facebook.katana", "com.facebook.lite",
    "com.facebook.orca", "com.twitter.android", "com.snapchat.android", "com.reddit.frontpage",
    "com.pinterest", "com.google.android.youtube", "com.linkedin.android", "com.instagram.barcelona",
    "com.whatsapp", "org.telegram.messenger", "com.discord", "com.blueskyweb.app",
    "org.joinmastodon.android", "com.tumblr",
)

fun defaultCategory(packageId: String) = if (packageId in socialApps) Category.Social else Category.Other
