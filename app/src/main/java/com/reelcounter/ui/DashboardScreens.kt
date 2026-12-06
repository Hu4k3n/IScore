package com.reelcounter.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.reelcounter.analytics.*
import com.reelcounter.data.Dashboard
import java.text.NumberFormat
import java.time.LocalDate

internal val ScreenPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 26.dp)

@Composable
internal fun Today(
    data: Dashboard,
    day: LocalDate,
    onDate: (LocalDate) -> Unit,
    onScore: () -> Unit,
    onApp: (String) -> Unit,
    onSetup: () -> Unit,
) {
    val accent = LocalAccent.current
    val rows = data.rows(day)
    val recent = rows.filter { data.visit?.packageId == it.packageId || data.now - it.lastUsed <= HOUR }
    val earlier = rows - recent.toSet()
    val total = rows.sumOf { it.duration }
    val coverage = data.coverage(day)
    val yesterday = day.minusDays(1)
    val score = data.brainScore(day)

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (day == data.today) "Today" else day.format(DayLabel), style = MaterialTheme.typography.headlineLarge)
                    if (day == data.today) Caption(day.format(DayLabel))
                }
                IconButton(
                    onClick = { onDate(day.minusDays(1)) }, enabled = day > data.firstDay,
                ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
                IconButton(
                    onClick = { onDate(day.plusDays(1)) }, enabled = day < data.today,
                ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
            }
        }
        if (!data.enabled) item {
            CardPanel {
                Section(if (data.history.isEmpty()) "Turn on activity tracking" else "Analytics paused")
                Text("Grant Usage Access to see time spent in your apps, daily trends, and your Brain Score. Activity stays on this device.", color = Quiet)
                Button(onClick = onSetup) { Text("Set up analytics") }
            }
        }
        item {
            CardPanel {
                Caption("Total app use")
                NumberText(if (coverage == DayCoverage.Missing && total == 0L) "—" else durationText(total), 52)
                UsageStrip(rows.map { it.duration }, rows.take(3).joinToString { "${data.label(it.packageId)} ${durationText(it.duration)}" }.ifBlank { "No usage recorded" })
                Caption(coverageText(coverage, day == data.today))
                if (coverage != DayCoverage.Missing && data.coverage(yesterday) == DayCoverage.Complete) {
                    val partial = if (day == data.today || coverage == DayCoverage.Partial) " · Partial" else ""
                    Caption("${deltaText(total, data.total(yesterday))} vs previous day$partial", color = accent)
                }
            }
        }
        item {
            CardPanel(color = lerp(Panel, Color((score?.tier ?: Tier.Casual).color), .075f), onClick = onScore) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Caption(
                            when {
                                score == null -> "Brain Score"
                                else -> "Brain Score · ${balanceStatus(day == data.today, score.estimated)}"
                            },
                        )
                        if (score == null) {
                            Text("Insufficient data", style = MaterialTheme.typography.titleLarge)
                        } else {
                            NumberText("${score.value}/100", 40, Color(score.tier.color))
                            Text(score.tier.label, style = MaterialTheme.typography.titleMedium)
                            val budget = data.scoreTargets.getValue(day).budgetMinutes
                            Caption("${scoreMinutesText(score.weightedMinutes)} weighted · $budget min target")
                        }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open score breakdown", tint = Quiet)
                }
                if (score != null) ScoreArt(score.tier, compact = true)
            }
        }
        item {
            val social = data.social(day)
            CardPanel {
                Caption(if (day == data.today) "Social media today" else "Social Media")
                NumberText(if (coverage == DayCoverage.Missing && social.isEmpty()) "—" else durationText(social.sumOf { it.duration }), 32, Social)
                social.forEach { AppUsageLink(data, it, onApp) }
            }
        }
        if (day == data.today) {
            if (recent.isNotEmpty()) {
                item { Section("Last hour") }
                items(recent, key = { it.packageId }) { AppRow(data, it, total, onApp) }
            }
            if (earlier.isNotEmpty()) {
                item { Section("Earlier today") }
                items(earlier, key = { it.packageId }) { AppRow(data, it, total, onApp) }
            }
        } else if (rows.isNotEmpty()) {
            item { Section("App use") }
            items(rows, key = { it.packageId }) { AppRow(data, it, total, onApp) }
        }
        if (rows.isEmpty() && coverage != DayCoverage.Missing) {
            item { Text("No app use recorded for this day.", color = Quiet) }
        }
    }
}

internal fun balanceStatus(today: Boolean, estimated: Boolean): String = when {
    today && estimated -> "In progress · Estimate"
    today -> "In progress"
    estimated -> "Estimate"
    else -> "Final"
}

internal fun scoreMinutesText(minutes: Double): String {
    val formatter = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    val amount = if (minutes > 0 && minutes < 0.1) "<${formatter.format(0.1)}" else formatter.format(minutes)
    return "$amount min"
}

@Composable
private fun AppUsageLink(data: Dashboard, usage: DailyUsage, onApp: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onApp(usage.packageId) }.padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(data.label(usage.packageId), Modifier.weight(1f))
        Caption(durationText(usage.duration))
    }
}

@Composable
internal fun AppRow(data: Dashboard, row: DailyUsage, total: Long, onApp: (String) -> Unit) {
    val id = row.packageId
    val label = data.label(id)
    CardPanel(onClick = { onApp(id) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            AppIcon(data.app(id), label)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Caption(data.preference(id).category.label)
            }
            Column(horizontalAlignment = Alignment.End) {
                NumberText(durationText(row.duration), 16)
                if (total > 0) Caption("${(row.duration * 100.0 / total).toInt()}%")
            }
        }
        if (row.date == data.today) data.preference(id).goalMinutes?.let { GoalBar(row.duration, it) }
    }
}

internal fun coverageText(coverage: DayCoverage, today: Boolean) = when (coverage) {
    DayCoverage.Missing -> "No history available"
    DayCoverage.Partial -> "Partial coverage · Measured time"
    DayCoverage.Complete -> if (today) "Measured so far" else "Full day recorded"
}

internal enum class Range(val label: String) {
    Week("7 days"), Month("30 days"), All("All history");

    fun first(today: LocalDate, first: LocalDate) = when (this) {
        Week -> today.minusDays(6)
        Month -> today.minusDays(29)
        All -> first
    }
}

internal fun daysBetween(first: LocalDate, last: LocalDate): List<LocalDate> =
    generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()

internal fun Dashboard.point(day: LocalDate, value: Long): Point {
    val coverage = coverage(day)
    return Point(day, value.takeIf { coverage != DayCoverage.Missing || it > 0 }, coverage == DayCoverage.Partial || day == today)
}

@Composable
internal fun RangePicker(ranges: List<Range>, selected: Range, onSelect: (Range) -> Unit) {
    val accent = LocalAccent.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ranges.forEach { item ->
            FilterChip(
                selected = selected == item, onClick = { onSelect(item) }, label = { Text(item.label) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = accent.copy(alpha = .17f), selectedLabelColor = accent,
                ),
            )
        }
    }
}

@Composable
internal fun Trends(data: Dashboard, onApp: (String, LocalDate) -> Unit) {
    var range by rememberSaveable { mutableStateOf(Range.Week) }
    var dayEpoch by rememberSaveable { mutableStateOf<Long?>(null) }
    var scoreEpoch by rememberSaveable { mutableStateOf<Long?>(null) }
    val first = range.first(data.today, data.firstDay)
    val day = dayEpoch?.let(LocalDate::ofEpochDay)?.coerceIn(first, data.today) ?: data.today
    val scoreFirst = data.today.minusDays(6)
    val scoreDay = scoreEpoch?.let(LocalDate::ofEpochDay)?.coerceIn(scoreFirst, data.today) ?: data.today
    val days = daysBetween(first, data.today)
    val scoreDays = daysBetween(scoreFirst, data.today)
    val total = data.total(day)
    val scores = scoreDays.associateWith(data::brainScore)
    val score = scores[scoreDay]

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item { RangePicker(Range.entries, range) { range = it } }
        item {
            CardPanel {
                Section("Total app use")
                Timeline(days.map { data.point(it, data.total(it)) }, day, "Total app use", line = range != Range.Week) {
                    dayEpoch = it.toEpochDay()
                }
                Caption(coverageText(data.coverage(day), day == data.today))
            }
        }
        item {
            CardPanel {
                Section("Social Media")
                Timeline(days.map { date -> data.point(date, data.social(date).sumOf { it.duration }) }, day,
                    "Social Media use", line = range != Range.Week) { dayEpoch = it.toEpochDay() }
                data.social(day).take(5).forEach { AppUsageLink(data, it) { id -> onApp(id, day) } }
            }
        }
        item {
            CardPanel {
                Section("Brain Score", "7 days")
                Timeline(
                    scoreDays.map { date ->
                        val reading = scores[date]
                        Point(date, reading?.value?.toLong(), date == data.today || reading?.estimated == true)
                    },
                    scoreDay, "Brain Score", format = { "$it / 100" }, scaleMax = 100,
                    onSelect = { scoreEpoch = it.toEpochDay() },
                )
                val tierLabel = score?.let { "${it.value}/100 · ${it.tier.label} · ${balanceStatus(scoreDay == data.today, it.estimated)}" }
                Text(tierLabel ?: "Insufficient data", color = score?.let { Color(it.tier.color) } ?: Quiet)
            }
        }
        item { Section("Leading apps", day.format(ShortDate)) }
        val rows = data.rows(day)
        if (rows.isEmpty()) item { Text("No app activity available for this day.", color = Quiet) }
        items(rows.take(8), key = { it.packageId }) { AppRow(data, it, total) { id -> onApp(id, day) } }
    }
}

@Composable
internal fun ScoreDetail(data: Dashboard, day: LocalDate, onApp: (String) -> Unit) {
    val score = data.brainScore(day)
    val targets = data.scoreTargets[day]
    val contributions = score?.contributions.orEmpty().entries.sortedByDescending { it.value }.take(10)
    var replay by remember { mutableIntStateOf(0) }
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item {
            CardPanel {
                val status = score?.let { " · ${balanceStatus(day == data.today, it.estimated)}" }.orEmpty()
                Caption("${day.format(DayLabel)}$status")
                if (score == null) {
                    Section("Insufficient data")
                    Text(
                        if (day == data.today) "Brain Score appears when there’s enough tracked activity from included apps."
                        else "This day has too little activity data for a score.",
                        color = Quiet,
                    )
                } else {
                    NumberText("${score.value}/100", 48, Color(score.tier.color))
                    Section(score.tier.label)
                    if (score.estimated) {
                        Caption("Based on the activity iScore could measure.")
                    }
                    ScoreArt(score.tier, replay = replay)
                    OutlinedButton(onClick = { replay++ }) { Text("Replay") }
                }
            }
        }
        item {
            CardPanel {
                Section("How the score works")
                Text(
                    "Apps share one daily target. Each minute counts 2× for Social, 1× for General, and 0.5× for Hobbies. Time from 11 p.m. to 6 a.m. is also multiplied by 1.5.",
                    color = Quiet,
                )
                if (score != null && targets != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Metric("Weighted use", scoreMinutesText(score.weightedMinutes), Modifier.weight(1f))
                        Metric("Shared daily target", "${targets.budgetMinutes} min", Modifier.weight(1f))
                    }
                    if (targets.globalPenalty && score.weightedMinutes > targets.budgetMinutes) {
                        Caption("Daily target penalty applied.")
                    }
                }
            }
        }
        if (contributions.isNotEmpty()) {
            item { Section("Top apps by weighted use") }
            items(contributions, key = { it.key }) { (id, minutes) ->
                CardPanel(onClick = { onApp(id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val label = data.label(id)
                        AppIcon(data.app(id), label)
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.titleMedium)
                            Caption("${scoreMinutesText(minutes)} weighted")
                        }
                    }
                }
            }
        }
        item {
            CardPanel {
                Section("Brain Score tiers")
                Tier.entries.forEach { tier ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(tier.label, Modifier.weight(1f), color = if (tier == score?.tier) Color(tier.color) else Ink)
                        Caption("${tier.minimum}–${tier.maximum}")
                    }
                }
            }
        }
    }
}
