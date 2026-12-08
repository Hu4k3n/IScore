package com.reelcounter.timer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

internal class TimerOverlay(private val context: Context, private val onFailure: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private var chip: TextView? = null
    private var corner: Int? = null
    private var draggedPosition: Point? = null

    fun show(elapsedToday: Long, corner: Int) {
        if (this.corner != corner) {
            this.corner = corner
            draggedPosition = null
        }
        val seconds = elapsedToday / 1000
        val display = String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
        chip?.let { view ->
            if (view.text != display) view.text = display
            val params = view.layoutParams as WindowManager.LayoutParams
            val position = positionFor(view, corner)
            move(view, params, position.x, position.y)
            return
        }
        val view = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(14f)
            typeface = Typeface.MONOSPACE
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            setPadding(dp(11), dp(6), dp(11), dp(6))
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable().apply {
                setColor(0xFF141D23.toInt())
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0xFF78E5E6.toInt())
            }
            text = display
        }
        val params = layout()
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val position = positionFor(view, corner)
        params.x = position.x
        params.y = position.y
        installDrag(view, params)
        windows.addView(view, params)
        chip = view
    }

    @Suppress("RtlHardcoded")
    private fun layout() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 30) {
            setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            setFitInsetsIgnoringVisibility(true)
        }
    }

    private fun positionFor(view: TextView, corner: Int): Point {
        val limits = dragLimits(view.measuredWidth, view.measuredHeight)
        val margin = dp(12)
        val preferred = draggedPosition ?: Point(
            if (corner % 2 == 0) margin else limits.x - margin,
            if (corner < 2) margin else limits.y - margin,
        )
        return Point(preferred.x.coerceIn(0, limits.x), preferred.y.coerceIn(0, limits.y))
    }

    @Suppress("DEPRECATION")
    private fun dragLimits(width: Int, height: Int): Point {
        val available = if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            Point(
                metrics.bounds.width() - insets.left - insets.right,
                metrics.bounds.height() - insets.top - insets.bottom,
            )
        } else {
            Point().also { windows.defaultDisplay.getSize(it) }
        }
        return Point((available.x - width).coerceAtLeast(0), (available.y - height).coerceAtLeast(0))
    }

    @SuppressLint("ClickableViewAccessibility") // The chip supports repositioning and has no tap action.
    private fun installDrag(view: TextView, params: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var pointer = MotionEvent.INVALID_POINTER_ID
        var startTouchX = 0f
        var startTouchY = 0f
        var startX = 0
        var startY = 0
        var limits = Point()
        var dragging = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pointer = event.getPointerId(0)
                    startTouchX = event.rawX
                    startTouchY = event.rawY
                    startX = params.x
                    startY = params.y
                    limits = dragLimits(view.width, view.height)
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(pointer)
                    if (index >= 0) {
                        val dx = event.getRawX(index) - startTouchX
                        val dy = event.getRawY(index) - startTouchY
                        if (dragging || hypot(dx, dy) > slop) {
                            dragging = true
                            val x = (startX + dx.roundToInt()).coerceIn(0, limits.x)
                            val y = (startY + dy.roundToInt()).coerceIn(0, limits.y)
                            try {
                                move(view, params, x, y)
                                draggedPosition = Point(x, y)
                            } catch (_: RuntimeException) {
                                onFailure()
                            }
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == pointer) pointer = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pointer = MotionEvent.INVALID_POINTER_ID
            }
            true
        }
    }

    private fun move(view: TextView, params: WindowManager.LayoutParams, x: Int, y: Int) {
        if (params.x == x && params.y == y) return
        params.x = x
        params.y = y
        windows.updateViewLayout(view, params)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    fun hide() {
        val view = chip ?: return
        chip = null
        try {
            windows.removeViewImmediate(view)
        } catch (error: IllegalArgumentException) {
            if (view.isAttachedToWindow) throw error
        }
    }
}
