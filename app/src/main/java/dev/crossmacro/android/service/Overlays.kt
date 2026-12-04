package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.StepType
import dev.crossmacro.android.engine.Recorder
import kotlin.math.hypot

/**
 * Full-screen capture layer plus a floating Stop button.
 * Each gesture is recorded, then replayed to the app underneath so recording can continue.
 */
class Overlays(private val service: MacroAccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var capture: View? = null
    private var stopButton: View? = null

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
    }

    fun showCapture() {
        removeCapture()
        var downX = 0f
        var downY = 0f
        var downAt = 0L
        val view = View(service).apply {
            background = GradientDrawable().apply { setColor(Color.argb(12, 255, 0, 0)); setStroke(6, Color.RED) }
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; downAt = SystemClock.uptimeMillis() }
                    MotionEvent.ACTION_UP -> record(downX, downY, event.rawX, event.rawY, downAt)
                }
                true
            }
        }
        windows.addView(view, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        capture = view
    }

    private fun record(x1: Float, y1: Float, x2: Float, y2: Float, startedAt: Long) {
        val density = service.resources.displayMetrics.density
        val duration = (SystemClock.uptimeMillis() - startedAt).coerceIn(50, 10_000)
        val moved = hypot(x2 - x1, y2 - y1) > 16 * density
        val type = when {
            y1 < 40 * density && y2 - y1 > 80 * density -> StepType.NOTIFICATIONS
            moved -> StepType.SWIPE
            else -> StepType.TAP
        }
        val step = MacroStep(type, x1.toInt().coerceAtLeast(0), y1.toInt().coerceAtLeast(0),
            x2 = x2.toInt().coerceAtLeast(0), y2 = y2.toInt().coerceAtLeast(0), durationMs = duration)
        Recorder.add(step, startedAt)
        forward(step)
    }

    /** Lets touches through, performs the gesture on the screen below, then captures again. */
    private fun forward(step: MacroStep) {
        setTouchable(false)
        val restore = Runnable { setTouchable(true) }
        handler.postDelayed({
            if (step.type == StepType.NOTIFICATIONS) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                handler.postDelayed(restore, 400)
            } else {
                val sent = service.gesture(step) { handler.removeCallbacks(restore); handler.postDelayed(restore, 50) }
                handler.postDelayed(restore, if (sent) step.durationMs + 1000 else 0)
            }
        }, 80)
    }

    private fun setTouchable(touchable: Boolean) {
        val view = capture ?: return
        val params = view.layoutParams as WindowManager.LayoutParams
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        windows.updateViewLayout(view, params)
    }

    fun showStop(label: String, onStop: () -> Unit) {
        removeStop()
        val button = Button(service).apply { text = label; setOnClickListener { onStop() } }
        windows.addView(button, params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        })
        stopButton = button
    }

    private fun removeCapture() { capture?.let { windows.removeView(it) }; capture = null }
    private fun removeStop() { stopButton?.let { windows.removeView(it) }; stopButton = null }
    fun hide() { handler.removeCallbacksAndMessages(null); removeCapture(); removeStop() }
}
