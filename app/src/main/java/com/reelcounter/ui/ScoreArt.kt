package com.reelcounter.ui

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.reelcounter.analytics.Tier
import kotlin.math.PI
import kotlin.math.sin

private val EaseOut = CubicBezierEasing(.23f, 1f, .32f, 1f)

@Composable
internal fun ScoreArt(
    tier: Tier,
    modifier: Modifier = Modifier,
    replay: Int = 0,
    compact: Boolean = false,
    still: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    var visible by remember { mutableStateOf(false) }
    var motion by remember { mutableStateOf(!still && ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context, still) {
        if (still) return@DisposableEffect onDispose {}
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                motion = ValueAnimator.areAnimatorsEnabled()
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    val elapsed = remember(tier, replay) { mutableFloatStateOf(0f) }
    val animated = motion && !still
    val running = visible && animated && state.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(running, tier, replay) {
        if (running) {
            val base = elapsed.floatValue
            val first = withFrameNanos { it }
            while (true) {
                withFrameNanos { elapsed.floatValue = base + (it - first) / 1_000_000f }
            }
        }
    }

    Canvas(
        modifier.fillMaxWidth().height(if (compact) 124.dp else 204.dp).onGloballyPositioned {
            val bounds = it.boundsInWindow()
            visible = bounds.width > 0f && bounds.height > 0f
        },
    ) {
        val ms = if (animated) elapsed.floatValue else 1000f
        val accent = Color(tier.color)
        val factor = minOf(size.width / 220f, size.height / 184f)
        val glow = lerp(Color(0xFF172328), accent, .21f)
        drawRoundRect(
            Brush.radialGradient(listOf(glow, Color(0xFF172328)), Offset(size.width / 2, size.height * .78f), size.width * .62f),
            cornerRadius = CornerRadius(16.dp.toPx()),
        )
        withTransform({
            translate((size.width - 220 * factor) / 2, (size.height - 184 * factor) / 2)
            scale(factor, factor, Offset.Zero)
        }) {
            drawOval(Brush.radialGradient(listOf(Color(0xAA0B1216), Color.Transparent), Offset(113f, 158f), 74f),
                Offset(29f, 145f), Size(164f, 29f))
            if (tier == Tier.Grass) grass(ms, animated) else phone(tier, accent, ms, animated)
        }
    }
}

private data class Blade(val x: Float, val height: Float, val width: Float, val lean: Float)
private val blades = listOf(
    Blade(49f, 51f, 9f, -25f), Blade(61f, 77f, 10f, -19f), Blade(77f, 100f, 10f, -11f),
    Blade(90f, 67f, 12f, -24f), Blade(108f, 118f, 12f, 5f), Blade(120f, 82f, 11f, 13f),
    Blade(138f, 96f, 12f, 25f), Blade(153f, 69f, 11f, 31f), Blade(166f, 48f, 8f, 37f),
    Blade(81f, 54f, 9f, 12f), Blade(128f, 48f, 8f, 27f),
)

private fun DrawScope.grass(ms: Float, motion: Boolean) {
    drawOval(Color(0xFF215241), Offset(24f, 139f), Size(172f, 32f))
    drawOval(
        Brush.radialGradient(listOf(Color(0xFF79C99A), Color(0xFF2D6E52), Color(0xFF245040)), Offset(123f, 132f), 88f),
        Offset(24f, 131f), Size(172f, 34f),
    )
    blades.forEachIndexed { index, blade ->
        val x = blade.x
        val y = 150f + (index % 3) * 2
        val top = y - blade.height
        val phase = 2 * PI * (ms + index * 210) / (6200 + index % 3 * 440)
        val sway = if (motion) 2f + sin(phase).toFloat() * 8f else 0f
        rotate(blade.lean * .6f + sway, Offset(x, y)) {
            val tip = x + blade.lean * .42f
            val path = Path().apply {
                moveTo(x, y)
                cubicTo(x - blade.width, y - blade.height * .38f, tip - blade.width, top + 18f, tip, top)
                cubicTo(tip + blade.width * .45f, top + 19f, x + blade.width, y - blade.height * .25f, x, y)
                close()
            }
            val light = if (index < 9) Color(0xFFB6F7BD) else Color(0xFF8FE4A4)
            drawPath(path, Brush.linearGradient(listOf(light, Color(0xFF408D68), Color(0xFF225D45)), Offset(tip, top), Offset(x, y)))
        }
    }
}

private fun DrawScope.phone(tier: Tier, accent: Color, ms: Float, motion: Boolean) {
    val casual = tier == Tier.Casual
    val phase = ms % 9000f
    val brightness = when {
        !casual || !motion -> 1f
        phase < 540f -> EaseOut.transform(phase / 540f)
        phase < 6750f -> 1f
        phase < 7560f -> 1f - EaseOut.transform((phase - 6750f) / 810f)
        else -> 0f
    }
    val scrollTime = if (casual) (phase - 540f).coerceIn(0f, 6000f) else ms
    val scroll = if (motion) scrollTime / 1500f * tier.speed * 126f % 126f else 0f
    val shake = if (motion && tier.shakeMs > 0 && ms >= tier.shakeMs) {
        val tick = ms % tier.shakeMs
        if (tick < 110f) -sin(tick / 27f * PI).toFloat() * 2.6f * (1f - tick / 140f) else 0f
    } else 0f
    val left = 64f + shake
    rotate(-11f, Offset(110f + shake, 92f)) {
        drawRoundRect(Color(0xFF10191E), Offset(left + 6, 14f), Size(92f, 158f), CornerRadius(18f))
        drawRoundRect(
            Brush.linearGradient(listOf(Color(0xFF819395), Color(0xFF35464C), Color(0xFF141D21)),
                Offset(left, 8f), Offset(left + 92f, 160f)),
            Offset(left, 8f), Size(92f, 158f), CornerRadius(18f),
        )
        val screen = Offset(left + 5f, 13f)
        val screenSize = Size(82f, 148f)
        drawRoundRect(Color(0xFF111B20), screen, screenSize, CornerRadius(13f))
        if (brightness > 0f) {
            drawRoundRect(
                Brush.verticalGradient(listOf(lerp(Color(0xFF18242C), accent, .64f), Color(0xFF233038)), 14f, 154f),
                screen, screenSize, CornerRadius(13f), alpha = brightness,
            )
            val glass = Path().apply {
                addRoundRect(RoundRect(left + 9f, 23f, left + 83f, 160f, CornerRadius(9f)))
            }
            clipPath(glass) {
                for (index in 0..6) {
                    val y = 24f + index * 42f - scroll
                    drawRoundRect(Color(0xBC131F25), Offset(left + 11, y), Size(70f, 36f), CornerRadius(6f), alpha = brightness)
                    drawRoundRect(accent, Offset(left + 17, y + 6), Size(34f, 24f), CornerRadius(3f),
                        alpha = brightness * if (index % 3 == 1) .44f else .8f)
                    repeat(2) { line ->
                        drawLine(Color(0x7AC1D6DC), Offset(left + 57, y + 13 + line * 7), Offset(left + 75, y + 13 + line * 7),
                            strokeWidth = 2f, alpha = brightness)
                    }
                }
            }
        }
        drawRoundRect(Color(0xFF132024), Offset(left + 36.5f, 17f), Size(19f, 4f), CornerRadius(3f))
    }
    if (tier.heatMs > 0 && (!motion || ms >= tier.heatMs)) {
        val heatTime = if (motion) ms % tier.heatMs else 210f
        val alpha = when {
            heatTime < 145f -> EaseOut.transform(heatTime / 145f)
            heatTime < 650f -> 1f - (heatTime - 145f) / 505f
            else -> 0f
        }
        if (alpha > 0f) repeat(3) { index ->
            val x = 156f + 12f * index
            val y = 51f - (if (index == 1) 9f else 0f) - 17f * (heatTime / 650f)
            val curl = Path().apply {
                moveTo(x, y + 34)
                cubicTo(x - 12, y + 22, x + 13, y + 11, x + 5, y)
            }
            drawPath(curl, accent, alpha = alpha * .66f, style = Stroke(width = 2.8f))
        }
    }
}
