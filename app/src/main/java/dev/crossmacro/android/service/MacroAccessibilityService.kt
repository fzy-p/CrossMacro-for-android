package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.crossmacro.android.data.TouchPoint
import dev.crossmacro.android.engine.Recorder
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MacroAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!Recorder.recording || event == null) return
        if (event.packageName?.toString() == packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val bounds = android.graphics.Rect()
                event.source?.getBoundsInScreen(bounds)
                if (!bounds.isEmpty) Recorder.addTap(bounds.centerX(), bounds.centerY())
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val text = event.text?.joinToString("") ?: ""
                Recorder.addText(text)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (Recorder.recording && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            Recorder.addKey(event.keyCode)
        }
        return false
    }

    suspend fun tap(x: Int, y: Int, duration: Long = 45) {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceAtLeast(1)))
            .build()
        dispatchAndAwait(gesture)
    }

    /**
     * Dispatches all points in one GestureDescription. Strokes share the same start time,
     * so Android injects them as one simultaneous multi-pointer gesture rather than
     * separate taps.
     */
    suspend fun multiTap(points: List<TouchPoint>, duration: Long = 70) {
        require(points.size in 2..GestureDescription.getMaxStrokeCount()) {
            "Multi-touch membutuhkan 2 sampai ${GestureDescription.getMaxStrokeCount()} titik"
        }
        val safeDuration = duration.coerceIn(1, GestureDescription.getMaxGestureDuration())
        val builder = GestureDescription.Builder()
        points.forEach { point ->
            val path = Path().apply { moveTo(point.x.toFloat(), point.y.toFloat()) }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, safeDuration))
        }
        dispatchAndAwait(builder.build())
    }

    private suspend fun dispatchAndAwait(gesture: GestureDescription) =
        suspendCancellableCoroutine<Unit> { continuation ->
            val completed = AtomicBoolean(false)
            val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) continuation.resume(Unit)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (completed.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resumeWithException(IllegalStateException("Android membatalkan gesture"))
                    }
                }
            }, null)
            if (!accepted && completed.compareAndSet(false, true) && continuation.isActive) {
                continuation.resumeWithException(IllegalStateException("Android menolak gesture"))
            }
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
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val found = findEditable(child)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile var instance: MacroAccessibilityService? = null
    }
}
