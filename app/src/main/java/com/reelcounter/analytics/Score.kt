package com.reelcounter.analytics

enum class Category(val label: String) { Social("Social Media"), Other("Other") }

enum class Tier(
    val minimum: Int,
    val label: String,
    val color: Long,
    val speed: Float,
    val shakeMs: Int = 0,
    val heatMs: Int = 0,
) {
    Grass(90, "Touching Grass", 0xFFA0EFBB, 0f),
    Casual(70, "Casual Scroller", 0xFF78E5E6, .10f),
    Regular(45, "Feed Regular", 0xFFA0B4FF, .40f, 3000),
    More(30, "One More Scroll", 0xFFFFC77F, .75f, 1000, 4000),
    Online(0, "Chronically Online", 0xFFFF8998, .90f, 1000, 1000);

    val maximum get() = if (ordinal == 0) 100 else entries[ordinal - 1].minimum - 1

    companion object {
        fun forScore(score: Int) = entries.first { score >= it.minimum }
    }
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
