package dev.crossmacro.android.engine

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.crossmacro.android.data.*
import dev.crossmacro.android.service.MacroAccessibilityService
import dev.crossmacro.android.shizuku.ShizukuBridge
import kotlinx.coroutines.*

/** State and actions shared by the app screen and the floating popup. Main thread only. */
object Controller {
    var recording by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var status by mutableStateOf("Siap")
    var backend by mutableStateOf("Otomatis")
    var steps by mutableStateOf(emptyList<MacroStep>())
    var name by mutableStateOf("Macro baru")
    var repeatCount by mutableStateOf(1)
    var pause by mutableStateOf(Pause())
    var saved by mutableStateOf(emptyList<Macro>())
        private set
    var selectedId by mutableStateOf(0L)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        saved = MacroStore.load(context)
        saved.firstOrNull()?.let(::select)
    }

    fun select(macro: Macro) {
        if (recording || playing) return
        selectedId = macro.id; name = macro.name; steps = macro.steps; repeatCount = macro.repeatCount; pause = macro.pause
        status = "Dipilih: ${macro.name}"
    }

    private fun persist(context: Context, list: List<Macro>) { saved = list; MacroStore.save(context, list) }

    /** Updates the selected saved macro, or adds a new one. */
    fun save(context: Context) {
        if (steps.isEmpty()) { status = "Belum ada langkah untuk disimpan"; return }
        val id = if (selectedId != 0L) selectedId else System.currentTimeMillis()
        val macro = Macro(name.ifBlank { "Macro ${saved.size + 1}" }, steps, repeatCount, pause.normalized(), id)
        persist(context, if (saved.any { it.id == id }) saved.map { if (it.id == id) macro else it } else saved + macro)
        selectedId = id; name = macro.name; pause = macro.pause
        status = "Tersimpan: ${macro.name}"
    }

    /** Repeat and pause belong to each saved macro, so changes are stored right away. */
    fun updateSettings(context: Context, newRepeat: Int = repeatCount, newPause: Pause = pause) {
        repeatCount = newRepeat.coerceIn(1, 1000); pause = newPause.normalized()
        persist(context, saved.map { if (it.id == selectedId) it.copy(repeatCount = repeatCount, pause = pause) else it })
    }

    fun rename(context: Context, id: Long, newName: String) {
        if (newName.isBlank()) return
        persist(context, saved.map { if (it.id == id) it.copy(name = newName.trim()) else it })
        if (id == selectedId) name = newName.trim()
    }

    fun delete(context: Context, id: Long) {
        persist(context, saved.filterNot { it.id == id })
        if (id == selectedId) selectedId = 0
    }

    fun imported(macro: Macro) {
        selectedId = 0; name = macro.name; steps = macro.steps; repeatCount = macro.repeatCount; pause = macro.pause
        status = "Diimpor. Tekan Simpan untuk menyimpannya"
    }

    /** Returns false when Accessibility is not available. */
    fun startRecording(): Boolean {
        val service = MacroAccessibilityService.instance ?: run { status = "Perekaman memerlukan Accessibility"; return false }
        if (playing || recording) return true
        selectedId = 0; name = "Macro ${saved.size + 1}"; steps = emptyList()
        recording = true
        status = "Merekam. Tekan tombol Stop mengambang untuk selesai"
        service.startRecording()
        return true
    }

    fun stopRecording() {
        if (!recording) return
        Recorder.stop()
        recording = false
        steps = Recorder.steps
        status = "Perekaman selesai: ${steps.size} langkah"
        MacroAccessibilityService.instance?.showIdle()
    }

    fun stopPlayback() { job?.cancel() }

    /** [startDelay] covers only the time our own screen or popup needs to get out of the way. */
    fun play(context: Context, startDelay: Long) {
        if (playing || recording || steps.isEmpty()) return
        val app = context.applicationContext
        val macroSteps = steps
        val times = repeatCount
        val gap = pause.millis()
        playing = true
        status = "Menjalankan macro…"
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            delay(startDelay)
            for (round in 1..times) {
                for (step in macroSteps) {
                    perform(app, step)
                    delay(step.delayMs.coerceAtLeast(60))
                }
                if (round < times && gap > 0) waitWithCountdown(gap, round, times)
            }
            status = "Playback selesai"
        }
        newJob.invokeOnCompletion { cause ->
            playing = false
            // A failure keeps its own message; only a manual stop is reported as stopped.
            if (cause != null && status.startsWith("Menjalankan") || status.startsWith("Jeda ")) status = "Playback dihentikan"
            MacroAccessibilityService.instance?.showIdle()
        }
        job = newJob
        MacroAccessibilityService.instance?.showStop("■ Stop") { stopPlayback() }
        newJob.start()
    }

    private suspend fun waitWithCountdown(total: Long, round: Int, times: Int) {
        var left = total
        while (left > 0) {
            val seconds = (left + 999) / 1000
            val text = "%d:%02d".format(seconds / 60, seconds % 60)
            status = "Jeda $text sebelum putaran ${round + 1}/$times"
            MacroAccessibilityService.instance?.setStopLabel("■ Stop $text")
            val slice = minOf(left, 1000)
            delay(slice)
            left -= slice
        }
        status = "Menjalankan macro…"
        MacroAccessibilityService.instance?.setStopLabel("■ Stop")
    }

    private fun fail(context: Context, message: String): Nothing {
        status = message
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        throw CancellationException(message)
    }

    private suspend fun perform(context: Context, step: MacroStep) {
        val active = if (backend == "Shizuku") null else MacroAccessibilityService.instance
        val shizuku = backend != "Accessibility" && ShizukuBridge.hasPermission()
        if (active == null && !shizuku) fail(context, "Aktifkan Accessibility atau Shizuku")
        fun Result<String>.orFail() { exceptionOrNull()?.let { fail(context, "Shizuku gagal: ${it.message}") } }
        when (step.type) {
            StepType.TAP, StepType.SWIPE -> if (active != null) {
                active.gesture(step); delay(step.durationMs)
            } else {
                val swipe = step.type == StepType.SWIPE
                ShizukuBridge.swipe(context, step.x, step.y, if (swipe) step.x2 else step.x, if (swipe) step.y2 else step.y, step.durationMs.toInt()).orFail()
            }
            StepType.NOTIFICATIONS -> if (active != null) active.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                else ShizukuBridge.expandNotifications(context).orFail()
            StepType.TEXT -> if (active?.setFocusedText(step.value) != true) {
                if (!shizuku) fail(context, "Input teks gagal")
                ShizukuBridge.text(context, step.value).orFail()
            }
            StepType.KEY -> {
                if (!shizuku) fail(context, "Tombol keyboard memerlukan Shizuku")
                ShizukuBridge.keyEvent(context, step.keyCode).orFail()
            }
            StepType.WAIT -> delay(step.delayMs)
        }
    }
}
