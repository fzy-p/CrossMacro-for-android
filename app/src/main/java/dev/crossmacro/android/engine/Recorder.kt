package dev.crossmacro.android.engine

import android.os.SystemClock
import dev.crossmacro.android.data.MacroStep
import dev.crossmacro.android.data.StepType
import java.util.concurrent.CopyOnWriteArrayList

object Recorder {
    @Volatile var recording: Boolean = false
        private set
    private val mutableSteps = CopyOnWriteArrayList<MacroStep>()
    private var lastEnd = 0L
    val steps: List<MacroStep> get() = mutableSteps.toList()
    fun start() { mutableSteps.clear(); lastEnd = 0L; recording = true }
    fun stop() { recording = false }

    /** Adds a step; the pause since the previous one is stored as that previous step's delay. */
    fun add(step: MacroStep, startedAt: Long = SystemClock.uptimeMillis()) {
        if (!recording) return
        if (mutableSteps.isNotEmpty()) {
            val i = mutableSteps.lastIndex
            mutableSteps[i] = mutableSteps[i].copy(delayMs = (startedAt - lastEnd).coerceIn(120, 60_000))
        }
        mutableSteps.add(step)
        lastEnd = startedAt + if (step.type == StepType.KEY) 0 else step.durationMs
    }
}
