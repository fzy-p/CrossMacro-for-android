package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.StepType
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

    fun startRecording() {
        Recorder.start()
        overlays?.showCapture()
        overlays?.addStop("■ Stop") { Controller.stopRecording() }
    }

    fun showStop(label: String, onStop: () -> Unit) { overlays?.showStop(label, onStop) }
    fun setStopLabel(label: String) { overlays?.setStopLabel(label) }
    fun showIdle() { overlays?.showBubble() }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (Recorder.recording && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) Recorder.add(MacroStep(StepType.KEY, keyCode = event.keyCode))
        return false
    }

    /** Performs a recorded tap, long press or swipe. */
    fun gesture(step: MacroStep, onDone: () -> Unit = {}): Boolean {
        val path = Path().apply {
            moveTo(step.x.toFloat(), step.y.toFloat())
            if (step.type == StepType.SWIPE) lineTo(step.x2.toFloat(), step.y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, step.durationMs.coerceIn(1, 10_000))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = onDone()
            override fun onCancelled(gestureDescription: GestureDescription?) = onDone()
        }, null)
    }

    fun setFocusedText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findEditable(root) ?: return false
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable || node.isFocused && node.className?.contains("EditText") == true) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditable(child)
            if (found != null) return found
        }
        return null
    }

    companion object { @Volatile var instance: MacroAccessibilityService? = null }
}
