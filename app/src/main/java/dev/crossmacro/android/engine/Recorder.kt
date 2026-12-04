package dev.crossmacro.android.engine

import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.StepType
import java.util.concurrent.CopyOnWriteArrayList

object Recorder {
    @Volatile var recording: Boolean = false
        private set
    private val mutableSteps = CopyOnWriteArrayList<MacroStep>()
    val steps: List<MacroStep> get() = mutableSteps.toList()

    fun start() { mutableSteps.clear(); recording = true }
    fun stop() { recording = false }
    fun addTap(x: Int, y: Int) {
        if (recording) mutableSteps.add(MacroStep(StepType.TAP, x = x, y = y, delayMs = 60))
    }
    fun addText(text: String) {
        if (recording && text.isNotBlank()) mutableSteps.add(MacroStep(StepType.TEXT, value = text))
    }
    fun addKey(keyCode: Int) {
        if (recording) mutableSteps.add(MacroStep(StepType.KEY, keyCode = keyCode))
    }
}
