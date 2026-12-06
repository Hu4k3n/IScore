package com.reelcounter.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reelcounter.analytics.*
import com.reelcounter.data.AppPreference
import com.reelcounter.data.Dashboard
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
internal fun AppDetail(
    data: Dashboard,
    id: String,
    onEdit: ((AppPreference) -> AppPreference) -> Unit,
    onTimer: (Boolean) -> Unit,
    initialDay: LocalDate? = null,
    onScoreRule: ((ScoreAppRule) -> ScoreAppRule) -> Unit,
) {
    val today = data.today
    val preference = data.preference(id)
    val appRows = data.history.filter { it.packageId == id }.associateBy { it.date }
    val todayRow = appRows[today]
    val duration = todayRow?.duration ?: 0L
    val coverage = data.coverage(today)
    val week = daysBetween(today.minusDays(6), today)
    val priorWeek = daysBetween(today.minusDays(13), today.minusDays(7))
    val weekUsed = week.mapNotNull(appRows::get).filter { it.duration > 0 }
    val usedDays = appRows.values.filter { it.duration > 0 }
    val rank = data.rows(today).indexOfFirst { it.packageId == id } + 1
    val busiest = weekUsed.maxWithOrNull(compareBy<DailyUsage> { it.duration }.thenBy { it.date })
    val appFirstDay = minOf(data.firstDay, appRows.keys.minOrNull() ?: today)
    val ranges = buildList {
        add(Range.Week)
        if (appFirstDay <= today.minusDays(29) || initialDay?.let { it < week.first() } == true) add(Range.Month)
        if (usedDays.size > 7 || initialDay?.let { it < today.minusDays(29) } == true) add(Range.All)
    }
    var selectedRange by rememberSaveable(id) {
        mutableStateOf(ranges.firstOrNull { initialDay == null || initialDay >= it.first(today, appFirstDay) } ?: Range.Week)
    }
    val range = selectedRange.takeIf { it in ranges } ?: Range.Week
    var selectedDate by rememberSaveable(id) { mutableStateOf(initialDay?.toEpochDay()) }
    val first = range.first(today, appFirstDay)
    val selected = selectedDate?.let(LocalDate::ofEpochDay)?.coerceIn(first, today) ?: today
    var showCategory by remember { mutableStateOf(false) }
    var showGoal by remember { mutableStateOf(false) }

    val label = data.label(id)
    val context = androidx.compose.ui.platform.LocalContext.current
    val clockPattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
    val last = appRows.values.maxOfOrNull { it.lastUsed }?.let {
        DateTimeFormatter.ofPattern(clockPattern).format(Instant.ofEpochMilli(it).atZone(data.zone))
    }
    val lastDay = appRows.keys.maxOrNull()

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(15.dp)) {
        item {
            CardPanel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    AppIcon(data.app(id), label, 48)
                    Column(Modifier.weight(1f)) {
                        Section(label)
                        Caption(preference.category.label)
                    }
                }
                NumberText(if (coverage == DayCoverage.Missing && todayRow == null) "—" else durationText(duration), 46)
                Caption("Today · ${coverageText(coverage, true)}")
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Metric("Opens", todayRow?.opens?.toString() ?: if (coverage == DayCoverage.Missing) "—" else "0", Modifier.weight(1f))
                    Metric("Last used", last?.let { if (lastDay == today) it else "${lastDay?.format(ShortDate)} · $it" } ?: "—", Modifier.weight(1.25f))
                    Metric("Rank", if (rank > 0) "#$rank" else "—", Modifier.weight(.62f))
                }
                if (todayRow != null && todayRow.opens > 0) {
                    Metric("Estimated time per open", durationText(duration / todayRow.opens))
                }
            }
        }
        item {
            CardPanel {
                Section("Usage history")
                if (ranges.size > 1) RangePicker(ranges, range) { selectedRange = it }
                Timeline(daysBetween(first, today).map { data.point(it, appRows[it]?.duration ?: 0) }, selected, "$label usage", line = range != Range.Week) {
                    selectedDate = it.toEpochDay()
                }
                Metric("Average on days used · 7 days", averageText(weekUsed))
                if (busiest != null) Metric("Busiest day · 7 days", "${busiest.date.format(DayLabel)} · ${durationText(busiest.duration)}")
                if (usedDays.isNotEmpty()) Metric("Average across recorded days used", averageText(usedDays))
            }
        }
        item {
            CardPanel {
                Section("Usage habits")
                val yesterday = today.minusDays(1)
                if ((coverage != DayCoverage.Missing || todayRow != null) && data.coverage(yesterday) == DayCoverage.Complete) {
                    Metric("Today so far vs yesterday · Partial", deltaText(duration, appRows[yesterday]?.duration ?: 0L))
                }
                if (priorWeek.all { data.coverage(it) == DayCoverage.Complete } &&
                    week.dropLast(1).all { data.coverage(it) == DayCoverage.Complete } && coverage != DayCoverage.Missing
                ) {
                    Metric("Latest 7 days vs previous 7 · Partial", deltaText(
                        week.sumOf { appRows[it]?.duration ?: 0L },
                        priorWeek.sumOf { appRows[it]?.duration ?: 0L },
                    ))
                }
                val streak = streak(today, data, appRows)
                Metric("Usage streak", streak)
                val pattern = usagePattern(data, appRows)
                if (pattern != null) Metric("Usage pattern", pattern)
                if (coverage != DayCoverage.Missing || todayRow != null) {
                    Metric("Late-night use · 10 p.m. to midnight", durationText(todayRow?.lateNight ?: 0L))
                }
                val current = Instant.ofEpochMilli(data.now).atZone(data.zone)
                if (current.hour >= 10 && duration > 0 && coverage == DayCoverage.Complete) {
                    val start = today.start(data.zone)
                    val dayLength = today.plusDays(1).start(data.zone) - start
                    val estimate = (duration * dayLength.toDouble() / (data.now - start)).roundToLong()
                    Metric("Today's total · Estimate", durationText(estimate))
                }
            }
        }
        item {
            CardPanel {
                Section("Daily goal")
                val minutes = preference.goalMinutes
                if (minutes != null) GoalBar(duration, minutes) else Caption("No daily goal set.")
                OutlinedButton(onClick = { showGoal = true }) { Text(if (minutes == null) "Set daily goal" else "Edit daily goal") }
            }
        }
        item {
            CardPanel {
                Section("App preferences")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Category", Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { showCategory = true }) { Text("${preference.category.label}  ▾") }
                        DropdownMenu(expanded = showCategory, onDismissRequest = { showCategory = false }) {
                            Category.entries.forEach { category ->
                                DropdownMenuItem(text = { Text(category.label) }, onClick = {
                                    onEdit { it.copy(categoryOverride = category.name) }
                                    showCategory = false
                                })
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Show timer", Modifier.weight(1f))
                    AccessibleSwitch("Show timer", preference.timer, enabled = data.app(id) != null, onChecked = onTimer)
                }
            }
        }
        item {
            val rule = data.nextScoreSettings.rule(id)
            CardPanel {
                Section("Brain Score preferences")
                ScoreChoice("Scoring category", rule.category, BalanceCategory.entries, {
                    "${it.label} (${it.multiplier.toString().removeSuffix(".0")}×)"
                }) {
                    onScoreRule { current -> current.copy(category = it) }
                }
                ScoreChoice("App use", rule.use, AppUse.entries, { it.label }) {
                    onScoreRule { current -> current.copy(use = it) }
                }
                Caption("The scoring category weights this app’s time toward the shared daily target. Changes apply on the next reporting day.")
            }
        }
    }
    if (showGoal) GoalDialog(preference.goalMinutes, onDismiss = { showGoal = false }) { minutes ->
        onEdit { it.copy(goalMinutes = minutes) }
        showGoal = false
    }
}

@Composable
private fun <T> ScoreChoice(title: String, selected: T, choices: List<T>, label: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }) { Text("${label(selected)}  ▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                choices.forEach { choice ->
                    DropdownMenuItem(text = { Text(label(choice)) }, onClick = { onChoose(choice); open = false })
                }
            }
        }
    }
}

private fun averageText(days: List<DailyUsage>): String =
    if (days.isEmpty()) "—" else durationText(days.sumOf { it.duration } / days.size)

private fun streak(today: LocalDate, data: Dashboard, rows: Map<LocalDate, DailyUsage>): String {
    var day = today
    var count = 0
    while ((rows[day]?.duration ?: 0) > OPEN_DEBOUNCE) {
        count++
        day = day.minusDays(1)
    }
    return when {
        data.coverage(day) != DayCoverage.Complete && count == 0 -> "Unknown"
        data.coverage(day) != DayCoverage.Complete -> "At least $count ${if (count == 1) "day" else "days"}"
        else -> "$count ${if (count == 1) "day" else "days"}"
    }
}

private fun usagePattern(data: Dashboard, rows: Map<LocalDate, DailyUsage>): String? {
    val complete = daysBetween(data.firstDay, data.today.minusDays(1)).filter { data.coverage(it) == DayCoverage.Complete }
    val (weekends, weekdays) = complete.partition { it.dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
    if (weekends.isEmpty() || weekdays.isEmpty()) return null
    val weekend = weekends.sumOf { rows[it]?.duration ?: 0L }.toDouble() / weekends.size
    val weekday = weekdays.sumOf { rows[it]?.duration ?: 0L }.toDouble() / weekdays.size
    return when {
        abs(weekday - weekend) < 5 * MINUTE -> "Evenly used"
        weekday > weekend -> "More use on weekdays"
        else -> "More use on weekends"
    }
}

@Composable
private fun GoalDialog(current: Int?, onDismiss: () -> Unit, save: (Int?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.toString().orEmpty()) }
    val minutes = text.toIntOrNull()?.takeIf { it in 1..1440 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Daily time goal") },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) text = it },
                label = { Text("Minutes per day") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = { Text("Enter 1 to 1,440 minutes.") },
            )
        },
        confirmButton = { TextButton(onClick = { save(minutes) }, enabled = minutes != null) { Text("Save") } },
        dismissButton = {
            if (current != null) TextButton(onClick = { save(null) }) { Text("Remove goal") }
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
