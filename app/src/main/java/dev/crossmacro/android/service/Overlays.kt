package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.Point
import dev.crossmacro.android.data.StepType
import dev.crossmacro.android.data.Touch
import dev.crossmacro.android.engine.Controller
import dev.crossmacro.android.engine.MacroStore
import dev.crossmacro.android.engine.Recorder
import kotlin.math.abs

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

    /** Fallback without Shizuku: holds touches until all fingers lift, then performs them underneath. */
    fun showCapture() {
        hide()
        val fingers = LinkedHashMap<Int, MutableList<Point>>()
        var done = mutableListOf<List<Point>>()
        var downAt = 0L
        val view = View(service).apply {
            // Border only: no full-screen tint to blend over the game.
            background = GradientDrawable().apply { setStroke(4, Color.RED) }
            setOnTouchListener { _, event ->
                val offsetX = event.rawX - event.x
                val offsetY = event.rawY - event.y
                val now = event.eventTime
                fun add(index: Int) {
                    fingers[event.getPointerId(index)]?.add(Point(now - downAt,
                        (event.getX(index) + offsetX).toInt().coerceAtLeast(0), (event.getY(index) + offsetY).toInt().coerceAtLeast(0)))
                }
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) { fingers.clear(); done = mutableListOf(); downAt = now }
                        fingers[event.getPointerId(event.actionIndex)] = mutableListOf()
                        add(event.actionIndex)
                    }
                    MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) add(i)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        add(event.actionIndex)
                        fingers.remove(event.getPointerId(event.actionIndex))?.let { done.add(it) }
                        if (event.actionMasked == MotionEvent.ACTION_UP) record(done, downAt)
                    }
                    MotionEvent.ACTION_CANCEL -> fingers.clear()
                }
                true
            }
        }
        windows.addView(view, params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT))
        capture = view
    }

    private fun record(fingers: List<List<Point>>, startedAt: Long) {
        val density = service.resources.displayMetrics.density
        val single = fingers.singleOrNull()
        val pullDown = single != null && single.first().y < 40 * density && single.last().y - single.first().y > 80 * density
        val step = if (pullDown) MacroStep(StepType.NOTIFICATIONS, durationMs = single!!.last().t.coerceAtLeast(50))
        else Touch.toSteps(fingers).first()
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
                val sent = service.gesture(step) { handler.removeCallbacks(restore); handler.postDelayed(restore, 30) }
                handler.postDelayed(restore, if (sent) step.durationMs + 1000 else 0)
            }
        }, 32)
    }

    fun stopBounds(): Rect? = stopButton?.let { view ->
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        Rect(at[0], at[1], at[0] + view.width, at[1] + view.height)
    }

    private fun setTouchable(touchable: Boolean) {
        val view = capture ?: return
        val params = view.layoutParams as WindowManager.LayoutParams
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        windows.updateViewLayout(view, params)
    }

    private var bubble: View? = null
    private var panel: View? = null

    fun showStop(label: String, onStop: () -> Unit) {
        hide()
        addStop(label, onStop)
    }

    /** Adds the Stop button on top of whatever is shown. Keeps the screen on so long pauses keep running. */
    fun addStop(label: String, onStop: () -> Unit) {
        removeStop()
        val button = Button(service).apply { text = label; isAllCaps = false; setOnClickListener { onStop() } }
        windows.addView(button, params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        })
        stopButton = button
    }

    fun setStopLabel(label: String) { (stopButton as? Button)?.text = label }

    /** Small button that opens the popup, shown while nothing is recording or playing. */
    fun showBubble() {
        hide()
        if (!MacroStore.popupEnabled(service)) return
        val density = service.resources.displayMetrics.density
        val size = (44 * density).toInt()
        val view = TextView(service).apply {
            text = "CM"; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(200, 40, 90, 180)) }
        }
        val layout = params(size, size).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        var startRaw = 0f
        var startY = 0
        var dragged = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startRaw = event.rawY; startY = layout.y; dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - startRaw
                    if (abs(dy) > 8 * density) { dragged = true; layout.y = startY + dy.toInt(); windows.updateViewLayout(view, layout) }
                }
                MotionEvent.ACTION_UP -> if (!dragged) showPanel()
            }
            true
        }
        windows.addView(view, layout)
        bubble = view
    }

    private fun showPanel() {
        hide()
        val metrics = service.resources.displayMetrics
        val view = buildPopup(service, close = { showBubble() }, rebuild = { showPanel() })
        val width = minOf((320 * metrics.density).toInt(), (metrics.widthPixels * 0.92f).toInt())
        val layout = params(width, (metrics.heightPixels * 0.7f).toInt()).apply {
            gravity = Gravity.CENTER
            // Focusable, so the number fields can open the keyboard.
            flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
        windows.addView(view, layout)
        panel = view
    }

    private fun removeCapture() { capture?.let { windows.removeView(it) }; capture = null }
    private fun removeStop() { stopButton?.let { windows.removeView(it) }; stopButton = null }
    fun hide() {
        handler.removeCallbacksAndMessages(null)
        removeCapture(); removeStop()
        bubble?.let { windows.removeView(it) }; bubble = null
        panel?.let { windows.removeView(it) }; panel = null
    }
}
