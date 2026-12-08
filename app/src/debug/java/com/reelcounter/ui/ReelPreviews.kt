package com.reelcounter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.reelcounter.R
import com.reelcounter.analytics.*
import com.reelcounter.data.Dashboard
import com.reelcounter.data.UsageHistory
import java.time.LocalDate
import java.time.ZoneId

@Preview(name = "Touching Grass", widthDp = 390)
@Composable
private fun GrassPreview() = TierPreview(Tier.Grass, 92)

@Preview(name = "Casual Scroller", widthDp = 390)
@Composable
private fun CasualPreview() = TierPreview(Tier.Casual, 77)

@Preview(name = "Feed Regular", widthDp = 390)
@Composable
private fun RegularPreview() = TierPreview(Tier.Regular, 63)

@Preview(name = "One More Scroll", widthDp = 390)
@Composable
private fun MorePreview() = TierPreview(Tier.More, 38)

@Preview(name = "Chronically Online", widthDp = 390)
@Composable
private fun OnlinePreview() = TierPreview(Tier.Online, 12)

@Composable
private fun TierPreview(tier: Tier, value: Int) {
    ReelTheme(tier) {
        Box(Modifier.background(Background).padding(18.dp)) {
            CardPanel {
                Caption("${stringResource(R.string.score_name)} · In progress")
                NumberText("$value/100", 40, LocalAccent.current)
                Section(tier.label)
                ScoreArt(tier, still = true)
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 850)
@Preview(widthDp = 360, heightDp = 800, fontScale = 1.6f)
@Composable
private fun DashboardPreview() {
    val zone = ZoneId.of("UTC")
    val day = LocalDate.of(2025, 6, 12)
    val now = day.start(zone) + 16 * HOUR
    val data = Dashboard(
        zone = zone, now = now, enabled = true, access = true,
        usage = UsageHistory.from(listOf(
            DailyUsage("com.instagram.android", day, HOUR, 8, now - 10 * MINUTE, overnight = 0),
            DailyUsage("Reader", day, HOUR, 2, now - 2 * HOUR, overnight = 0),
            DailyUsage("Reader", day.minusDays(1), 100 * MINUTE, 4, day.start(zone) - HOUR),
        )),
        observed = listOf(Coverage(day.minusDays(1).start(zone), now)),
        scoreTargets = mapOf(day to ScoreTargets(150, false, mapOf(
            "com.instagram.android" to BalanceCategory.Social, "Reader" to BalanceCategory.Hobbies,
        ))),
    )
    ReelTheme(data.brainScore(day)?.tier) {
        Surface(color = Background) {
            Today(data, day, onDate = {}, onScore = {}, onApp = {}, onSetup = {})
        }
    }
}
