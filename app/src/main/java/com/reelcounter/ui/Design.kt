package com.reelcounter.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.reelcounter.analytics.MINUTE
import com.reelcounter.analytics.Tier
import com.reelcounter.data.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val Background = Color(0xFF101417)
internal val Panel = Color(0xFF191F24)
internal val Elevated = Color(0xFF20282E)
internal val Edge = Color(0xFF303B42)
internal val Ink = Color(0xFFF2F5F4)
internal val Quiet = Color(0xFFACBAC0)
internal val Overage = Color(0xFFFFCB83)
internal val Social = Color(0xFFB9ACFA)
internal val LocalAccent = compositionLocalOf { Color(Tier.Casual.color) }
internal val PanelShape = RoundedCornerShape(22.dp)
internal val DayLabel = DateTimeFormatter.ofPattern("EEE, MMM d")
internal val ShortDate = DateTimeFormatter.ofPattern("MMM d")

@Composable
internal fun ReelTheme(tier: Tier?, content: @Composable () -> Unit) {
    val accent = Color((tier ?: Tier.Casual).color)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent, onPrimary = Background, primaryContainer = accent.copy(alpha = .17f),
            onPrimaryContainer = accent, background = Background, onBackground = Ink, surface = Panel, onSurface = Ink,
            surfaceVariant = Elevated, onSurfaceVariant = Quiet, outline = Edge, outlineVariant = Edge,
            secondary = Social, error = Color(0xFFFFB4AE),
        ),
        typography = Typography(
            headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 37.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp),
            titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.35).sp),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = .35.sp),
        ),
    ) { CompositionLocalProvider(LocalAccent provides accent, content = content) }
}

@Composable
internal fun Section(title: String, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium, color = Quiet)
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier, color: Color = Quiet) =
    Text(text, modifier, style = MaterialTheme.typography.labelMedium, color = color)

@Composable
internal fun NumberText(text: String, size: Int, color: Color = Ink, modifier: Modifier = Modifier) =
    Text(text, modifier, color = color, style = TextStyle(
        fontSize = size.sp, lineHeight = (size + 4).sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = (-size * .045f).sp, fontFeatureSettings = "tnum",
    ))

@Composable
internal fun CardPanel(
    modifier: Modifier = Modifier,
    color: Color = Panel,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val base = modifier.fillMaxWidth().clip(PanelShape).background(color).border(1.dp, Edge, PanelShape)
    Column(
        if (onClick == null) base.padding(17.dp) else base.clickable(onClick = onClick).padding(17.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
        content = content,
    )
}

@Composable
internal fun AppIcon(app: InstalledApp?, label: String, size: Int = 40) {
    val packageManager = LocalContext.current.packageManager
    var image by remember(app) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(packageManager, app) {
        if (app != null) {
            image = withContext(Dispatchers.IO) {
                try {
                    packageManager.getApplicationIcon(app.packageId).toBitmap(96, 96).asImageBitmap()
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                }
            }
        }
    }
    val icon = image
    val shape = RoundedCornerShape((size * .28).dp)
    if (icon != null) {
        Image(icon, null, Modifier.size(size.dp).clip(shape))
    } else {
        Box(Modifier.size(size.dp).background(Elevated, shape), contentAlignment = Alignment.Center) {
            Text(label.take(1).uppercase(), color = Quiet, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun GoalBar(duration: Long, minutes: Int) {
    val goal = minutes * MINUTE
    val fill = (duration.toFloat() / goal).coerceIn(0f, 1f)
    val over = duration > goal
    Caption(
        if (over) "${durationText(duration - goal)} over goal" else "${durationText(duration)} of ${durationText(goal)} goal",
        color = if (over) Overage else Quiet,
    )
    LinearProgressIndicator(
        progress = { fill }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
        color = if (over) Overage else LocalAccent.current, trackColor = Edge, gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

@Composable
internal fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Caption(label)
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
    }
}

internal fun durationText(ms: Long): String {
    if (ms in 1 until MINUTE) return "<1m"
    val minutes = ms / MINUTE
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

internal fun deltaText(current: Long, previous: Long): String {
    val delta = current - previous
    if (delta == 0L) return "No change"
    val direction = if (delta > 0) "↑" else "↓"
    val percent = if (previous > 0) " · ${kotlin.math.round(kotlin.math.abs(delta) * 100.0 / previous).toLong()}%" else ""
    return "$direction ${durationText(kotlin.math.abs(delta))}$percent"
}

@Composable
internal fun UsageStrip(values: List<Long>, description: String) {
    val accent = LocalAccent.current
    val colors = listOf(accent, lerp(accent, Social, .68f), Color(0xFF83A9BC), Color(0xFF576C7A))
    val total = values.sum()
    Canvas(Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = description }) {
        if (total == 0L) {
            drawRoundRect(Edge, cornerRadius = CornerRadius(6.dp.toPx()))
            return@Canvas
        }
        var x = 0f
        val segments = values.take(3) + listOf(values.drop(3).sum()).filter { it > 0 }
        val gap = 3.dp.toPx()
        val width = (size.width - gap * (segments.size - 1)).coerceAtLeast(0f)
        segments.forEachIndexed { index, value ->
            val segment = width * value.toFloat() / total
            drawRoundRect(colors[index], Offset(x, 0f), Size(segment, size.height), CornerRadius(5.dp.toPx()))
            x += segment + gap
        }
    }
}

internal data class Point(val date: LocalDate, val value: Long?, val partial: Boolean = false)

@Composable
internal fun Timeline(
    points: List<Point>,
    selected: LocalDate,
    label: String,
    line: Boolean = false,
    format: (Long) -> String = ::durationText,
    scaleMax: Long? = null,
    onSelect: (LocalDate) -> Unit,
) {
    val accent = LocalAccent.current
    val latest = points.lastOrNull() ?: return
    val max = scaleMax ?: (points.mapNotNull { it.value }.maxOrNull()?.coerceAtLeast(1) ?: 1)
    fun position(index: Int, width: Float) = (index + .5f) * width / points.size
    val current = points.firstOrNull { it.date == selected } ?: latest

    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.fillMaxWidth().height(126.dp)) {
            Canvas(Modifier.matchParentSize().semantics { contentDescription = "$label chart" }) {
                val bottom = size.height - 5.dp.toPx()
                for (step in 0..3) {
                    val y = bottom - step * (bottom - 6.dp.toPx()) / 3
                    drawLine(Edge, Offset(0f, y), Offset(size.width, y))
                }
                var prior: Offset? = null
                val stepWidth = size.width / points.size
                points.forEachIndexed { index, point ->
                    val x = position(index, size.width)
                    val value = point.value
                    if (value == null) {
                        prior = null
                        drawLine(Quiet.copy(alpha = .5f), Offset(x - 2.dp.toPx(), bottom), Offset(x + 2.dp.toPx(), bottom))
                    } else {
                        val height = (value.toFloat() / max * (bottom - 9.dp.toPx())).coerceAtLeast(3.dp.toPx())
                        val currentPoint = Offset(x, bottom - height)
                        val color = if (point.date == selected) accent else accent.copy(alpha = if (point.partial) .62f else .82f)
                        if (line) {
                            prior?.let { drawLine(accent.copy(alpha = .65f), it, currentPoint, 2.dp.toPx()) }
                            if (prior == null || point.date == selected || points.size <= 30) {
                                drawCircle(color, if (point.date == selected) 5.dp.toPx() else 2.dp.toPx(), currentPoint)
                            }
                        } else {
                            val width = minOf(stepWidth * .65f, 28.dp.toPx())
                            drawRoundRect(color, Offset(x - width / 2, bottom - height), Size(width, height), CornerRadius(3.dp.toPx()))
                        }
                        prior = currentPoint
                    }
                }
            }
            if (points.size <= 30) {
                Row(Modifier.matchParentSize()) {
                    points.forEach { point ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight().semantics {
                                contentDescription = "${point.date.format(DayLabel)}, ${point.value?.let(format) ?: "missing"}" +
                                    if (point.partial) ", partial" else ""
                            }.clickable { onSelect(point.date) },
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Caption(points.first().date.format(ShortDate))
            if (points.size > 1) Caption(latest.date.format(ShortDate))
        }
        var open by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { open = true }) {
                Text("${current.date.format(ShortDate)} · ${current.value?.let(format) ?: "Missing"}${if (current.partial) " · Partial" else ""}  ▾")
            }
            if (open) {
                DayPicker(points, current.date, format, onDismiss = { open = false }) {
                    onSelect(it)
                    open = false
                }
            }
        }
    }
}

@Composable
private fun DayPicker(
    points: List<Point>,
    selected: LocalDate,
    format: (Long) -> String,
    onDismiss: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select day") },
        text = {
            val index = points.asReversed().indexOfFirst { it.date == selected }.coerceAtLeast(0)
            androidx.compose.foundation.lazy.LazyColumn(
                state = androidx.compose.foundation.lazy.rememberLazyListState(index),
                modifier = Modifier.heightIn(max = 380.dp),
            ) {
                items(points.size) { position ->
                    val point = points[points.lastIndex - position]
                    ListItem(
                        headlineContent = { Text(point.date.format(DayLabel)) },
                        supportingContent = {
                            Text((point.value?.let(format) ?: "Missing") + if (point.partial) " · Partial" else "")
                        },
                        modifier = Modifier.clickable { onSelect(point.date) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
