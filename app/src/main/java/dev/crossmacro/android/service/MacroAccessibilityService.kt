package dev.crossmacro.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.crossmacro.android.engine.Recorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MacroAccessibilityService : AccessibilityService() {
    internal val popup by lazy { MacroPopup(this) }
    private var volumeConsumed = false
    override fun onDestroy() {
        popup.close()
        if (instance === this) instance = null
        super.onDestroy()
    }
    override fun onServiceConnected() { instance = this }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!Recorder.recording || event == null) return
        if (event.packageName?.toString() == packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val r = android.graphics.Rect()
                event.source?.getBoundsInScreen(r)
                if (!r.isEmpty) Recorder.addTap(r.centerX(), r.centerY())
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val text = event.text?.joinToString("") ?: ""
                Recorder.addText(text)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) volumeConsumed = popup.stopFromKey()
            if (volumeConsumed) {
                if (event.action == KeyEvent.ACTION_UP) volumeConsumed = false
                return true
            }
        }
        if (Recorder.recording && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) Recorder.addKey(event.keyCode)
        return false
    }

    fun tap(x: Int, y: Int, duration: Long = 70): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        return dispatchGesture(gesture, null, null)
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
