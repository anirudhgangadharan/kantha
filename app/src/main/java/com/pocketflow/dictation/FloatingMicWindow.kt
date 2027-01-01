package com.pocketflow.dictation

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FloatingMicWindow(
    context: Context,
    private val preferences: OverlayPreferences,
    private val onWindowFailure: () -> Unit,
) : AutoCloseable {
    private val ui = overlayContext(context)
    private val manager = ui.getSystemService(WindowManager::class.java)
    private val root = LinearLayout(ui).apply { orientation = LinearLayout.VERTICAL }
    private val params = WindowManager.LayoutParams(
        0, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        title = "Kantha floating mic"
    }

    private var attached = false
    private var layout: Layout? = null
    private var idleMic: FlowerView? = null
    private var safe = Rect()
    private var area = DockArea(0, 0, 0, 0)
    private var dragging = false

    private data class Layout(val settings: OverlayConfig, val dark: Boolean, val id: Long?, val stage: RecordingStage?, val preparingOffline: Boolean)

    fun render(source: RecordingState?) {
        val state = source?.takeIf { it.source == RecorderSource.FLOATING }
        val config = preferences.read()
        val next = Layout(config, config.isDark(ui), state?.id, state?.stage, state?.preparingOffline == true)
        if (layout != next) {
            build(next, state)
            layout = next
        }
        idleMic?.let { mic ->
            val delivery = FloatingRecording.feedback.value?.takeIf { it.source == RecorderSource.FLOATING }?.delivery
            mic.delivered(delivery)
            mic.contentDescription = when (delivery) {
                TranscriptDelivery.EDITOR -> "Inserted at cursor"
                TranscriptDelivery.CLIPBOARD -> "Copied to clipboard. Paste manually."
                null -> "Start Kantha dictation"
            }
        }
        if (!dragging) position(config, state)
    }

    private fun build(layout: Layout, state: RecordingState?) {
        root.removeAllViews()
        idleMic = null
        val dark = layout.dark
        val shell = if (dark) 0xf217291b.toInt() else 0xf4fff5cf.toInt()
        val ink = if (dark) 0xfff5ecff.toInt() else 0xff162b19.toInt()
        val action = if (dark) 0xffd9b7ff.toInt() else 0xff386328.toInt()
        val onAction = if (dark) 0xff302500.toInt() else Color.WHITE
        root.background = rounded(shell, 20)
        val size = dp(layout.settings.size)
        if (state == null || state.active) {
            root.background = null
            dragging = false
            val mic = FlowerView(ui, state?.stage)
            mic.isFocusable = true
            if (state == null) {
                idleMic = mic
                mic.setOnClickListener { haptic(it); openRecorder() }
            } else {
                mic.contentDescription = when (state.stage) {
                    RecordingStage.LISTENING -> "Stop dictation. Hold to cancel."
                    RecordingStage.OPENING -> "Preparing dictation"
                    else -> "Finishing dictation"
                }
                if (state.stage == RecordingStage.LISTENING)
                    mic.setOnClickListener { haptic(it); FloatingRecording.stop(state.id) }
                if (state.stage == RecordingStage.LISTENING || state.stage == RecordingStage.OPENING)
                    mic.setOnLongClickListener { FloatingRecording.cancel(state.id); true }
            }
            root.addView(mic, LinearLayout.LayoutParams(size, size))
            dragHandle(mic)
            return
        }
        root.addView(control(if (state.stage == RecordingStage.DONE) "Copy text" else "Retry",
            action, onAction, layout.settings.size) { openRecorder(state.id) })
    }

    private fun openRecorder(id: Long? = null) {
        try {
            if (id == null && PocketFlowKeyboard.startFromFloatingMic(ui)) return
            FloatingRecorderActivity.open(ui, id = id)
        } catch (_: RuntimeException) {
            Toast.makeText(ui, "Open Kantha or use its keyboard mic to record.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun control(label: String, fill: Int, ink: Int, height: Int, click: () -> Unit) = TextView(ui).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(ink)
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(height)
        isFocusable = true
        background = rounded(fill, 14)
        setOnClickListener {
            haptic(this)
            click()
        }
    }

    private fun dragHandle(handle: View) {
        val slop = ViewConfiguration.get(ui).scaledTouchSlop
        var rawX = 0f
        var rawY = 0f
        var originalX = 0
        var originalY = 0
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    rawX = event.rawX
                    rawY = event.rawY
                    originalX = params.x - safe.left
                    originalY = params.y - safe.top
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - rawX
                    val dy = event.rawY - rawY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        params.x = safe.left + (originalX + dx.roundToInt()).coerceIn(0, area.maxX)
                        params.y = safe.top + (originalY + dy.roundToInt()).coerceIn(0, area.maxY)
                        safely { manager.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val moved = dragging
                    dragging = false
                    if (moved) {
                        val config = preferences.read()
                        val next = if (event.actionMasked == MotionEvent.ACTION_UP) {
                            config.copy(dockRight = area.snapRight(params.x - safe.left),
                                vertical = area.fraction(params.y - safe.top))
                        } else config
                        if (event.actionMasked == MotionEvent.ACTION_UP) haptic(view)
                        preferences.save(next)
                        safely { render(FloatingRecording.state.value) }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (view.isLongClickable && event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout())
                            view.performLongClick()
                        else if (view.isClickable) view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun position(config: OverlayConfig, state: RecordingState?) {
        safe = screenBounds()
        val width = if (state == null || state.active) config.size else 106
        val requestedWidth = dp(width).coerceAtMost(safe.width())
        root.measure(
            View.MeasureSpec.makeMeasureSpec(requestedWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(safe.height(), View.MeasureSpec.AT_MOST),
        )
        area = DockArea(safe.width(), safe.height(), requestedWidth, root.measuredHeight)
        val x = safe.left + area.horizontal(config.dockRight)
        val y = safe.top + area.vertical(config.vertical)
        val alpha = config.opacity / 100f
        if (attached && params.width == requestedWidth && params.x == x && params.y == y && params.alpha == alpha) return
        params.width = requestedWidth
        params.x = x
        params.y = y
        params.alpha = alpha
        if (attached) manager.updateViewLayout(root, params)
        else {
            manager.addView(root, params)
            attached = true
        }
    }

    @Suppress("DEPRECATION")
    private fun screenBounds(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val inset = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val bounds = metrics.bounds
            return Rect(inset.left, inset.top, bounds.width() - inset.right, bounds.height() - inset.bottom)
        }
        val point = Point()
        manager.defaultDisplay.getRealSize(point)
        val inset = root.rootWindowInsets
        return Rect(inset?.stableInsetLeft ?: 0, inset?.stableInsetTop ?: dp(24),
            point.x - (inset?.stableInsetRight ?: 0), point.y - (inset?.stableInsetBottom ?: dp(24)))
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (_: WindowManager.BadTokenException) {
            onWindowFailure()
        } catch (_: IllegalArgumentException) {
            onWindowFailure()
        } catch (_: SecurityException) {
            onWindowFailure()
        }
    }

    private fun haptic(view: View) {
        if (preferences.read().haptics) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    private fun dp(value: Int) = (value * ui.resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    override fun close() {
        if (attached) {
            try {
                manager.removeViewImmediate(root)
            } catch (_: IllegalArgumentException) {
                // Android already removed the window after permission loss.
            }
        }
        attached = false
    }

    companion object {
        private fun overlayContext(context: Context): Context {
            if (Build.VERSION.SDK_INT < 30) return context
            val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            return context.createDisplayContext(display).createWindowContext(
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null,
            )
        }
    }
}
