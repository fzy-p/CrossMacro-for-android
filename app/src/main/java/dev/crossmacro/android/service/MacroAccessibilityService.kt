package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.StepType
import dev.crossmacro.android.data.Touch
import dev.crossmacro.android.engine.Controller
import dev.crossmacro.android.engine.Recorder

class MacroAccessibilityService : AccessibilityService() {
    private var overlays: Overlays? = null

    override fun onServiceConnected() {
        instance = this
        Controller.load(this)
        overlays = Overlays(this).also { it.showBubble() }
    }

    // Touches are captured by the overlay, so UI events are not recorded (that would duplicate steps).
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onUnbind(intent: Intent?): Boolean { release(); return super.onUnbind(intent) }
    override fun onDestroy() { release(); super.onDestroy() }
    private fun release() {
        instance = null
        Controller.stopPlayback()
        Controller.stopRecording()
        overlays?.hide(); overlays = null
    }

    /** [capture] adds the touch-blocking layer, only needed without Shizuku. */
    fun startRecording(capture: Boolean) {
        Recorder.start()
        if (capture) overlays?.showCapture() else overlays?.hide()
        overlays?.addStop("■ Stop") { Controller.stopRecording() }
    }

    fun stopButtonBounds(): android.graphics.Rect? = overlays?.stopBounds()

    fun showStop(label: String, onStop: () -> Unit) { overlays?.showStop(label, onStop) }
    fun setStopLabel(label: String) { overlays?.setStopLabel(label) }
    fun showIdle() { overlays?.showBubble() }

    override fun onInterrupt() = Unit

    /** Replays a recorded tap, swipe or multi-finger touch through Accessibility. */
    fun gesture(step: MacroStep, onDone: () -> Unit = {}): Boolean {
        val builder = GestureDescription.Builder()
        if (step.type == StepType.TOUCH) {
            // The system allows at most 10 strokes and 60 seconds per gesture.
            for (finger in Touch.decode(step.touch).take(GestureDescription.getMaxStrokeCount())) {
                val first = finger.first()
                if (first.t >= 59_000) continue
                val path = Path().apply {
                    moveTo(first.x.toFloat(), first.y.toFloat())
                    finger.drop(1).forEach { lineTo(it.x.toFloat(), it.y.toFloat()) }
                }
                builder.addStroke(GestureDescription.StrokeDescription(path, first.t, (finger.last().t - first.t).coerceIn(1, 59_000 - first.t)))
            }
        } else {
            val path = Path().apply {
                moveTo(step.x.toFloat(), step.y.toFloat())
                if (step.type == StepType.SWIPE) lineTo(step.x2.toFloat(), step.y2.toFloat())
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, step.durationMs.coerceIn(1, 10_000)))
        }
        return dispatchGesture(builder.build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone()
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone()
        }, null)
    }

    companion object { @Volatile var instance: MacroAccessibilityService? = null }
}
