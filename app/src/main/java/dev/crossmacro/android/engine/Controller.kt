package dev.crossmacro.android.engine

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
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

    private var rawCapture = false
    private var appContext: Context? = null
    private var busy = false
    private var screenLog = ""
    private var fallbackReason = ""
    private val playLog = StringBuilder()

    /** Returns false when Accessibility is not available. */
    fun startRecording(): Boolean {
        val service = MacroAccessibilityService.instance ?: run { status = "Perekaman memerlukan Accessibility"; return false }
        if (playing || recording || busy) return true
        val app = service.applicationContext
        appContext = app
        selectedId = 0; name = "Macro ${saved.size + 1}"; steps = emptyList()
        recording = true
        rawCapture = false
        status = "Menyiapkan perekaman…"
        busy = true
        fallbackReason = ""
        screenLog = "Layar saat tekan Rekam: ${describeScreen(service)}\n"
        scope.launch {
            var problem = ""
            if (backend == "Accessibility") fallbackReason = "metode diatur ke Accessibility"
            else if (!ShizukuBridge.hasPermission()) fallbackReason = "Shizuku belum berjalan atau belum diizinkan"
            else ShizukuBridge.startCapture(app).onSuccess { rawCapture = true }
                .onFailure { problem = it.message.orEmpty(); fallbackReason = problem }
            busy = false
            val current = MacroAccessibilityService.instance
            if (!recording || current == null) { if (rawCapture) ShizukuBridge.stopCapture(app); recording = false; return@launch }
            current.startRecording(capture = !rawCapture)
            screenLog += "Layar saat siap merekam: ${describeScreen(current)}\n"
            status = if (rawCapture) "Merekam langsung (Shizuku). Tekan Stop mengambang untuk selesai"
                else "Merekam mode biasa, ada jeda. Aktifkan Shizuku untuk rekam tanpa jeda"
            if (!rawCapture) Toast.makeText(app, if (problem.isEmpty()) status else "$status ($problem)", Toast.LENGTH_LONG).show()
        }
        return true
    }

    fun stopRecording() {
        if (!recording) return
        val service = MacroAccessibilityService.instance
        val app = appContext
        // Read these while the game is still on screen.
        val stopArea = service?.stopButtonBounds()
        val screen = app?.let(::screenInfo)
        val screens = screenLog + (app?.let { "Layar saat Stop: ${describeScreen(service ?: it)}\n" } ?: "") +
            "Tombol Stop: ${stopArea?.toShortString()}\n"
        Recorder.stop()
        recording = false
        service?.showIdle()
        if (!rawCapture || app == null || screen == null) {
            steps = Recorder.steps
            status = "Perekaman selesai (mode biasa): ${steps.size} langkah"
            app?.let { Diagnostics.saveRecording(it, "Mode: BIASA (bingkai merah). Alasan: $fallbackReason\n$screens\n${describeSteps(steps)}") }
            return
        }
        rawCapture = false
        busy = true
        status = "Memproses rekaman…"
        scope.launch {
            val header = "Mode: LANGSUNG (Shizuku)\n$screens"
            var capture: ShizukuBridge.CaptureResult? = null
            runCatching {
                val result = ShizukuBridge.stopCapture(app).getOrThrow().also { capture = it }
                val (rotation, width, height) = screen
                val fingers = Touch.decode(result.data).map { finger ->
                    finger.map { p -> Touch.toScreen(p.x, p.y, rotation, width, height).let { Point(p.t, it.first, it.second) } }
                }
                // Only the newest touch on the Stop button is the press that ended the recording.
                val stopTap = fingers.maxByOrNull { it.first().t }?.takeIf { stopArea?.contains(it.first().x, it.first().y) == true }
                Touch.toSteps(fingers.filterNot { it === stopTap }) to (stopTap != null)
            }.onSuccess { (result, removed) ->
                steps = result
                status = "Perekaman selesai (langsung): ${result.size} langkah"
                Diagnostics.saveRecording(app, "${header}Ketukan tombol Stop dibuang: $removed\n\n" +
                    "HASIL DI LAYAR (ms,x,y):\n${describeSteps(result)}\n${describeCapture(capture)}")
            }.onFailure {
                status = "Rekaman gagal: ${it.message}"
                Diagnostics.saveRecording(app, "${header}GAGAL: ${it.stackTraceToString().take(3_000)}\n${describeCapture(capture)}")
            }
            busy = false
        }
    }

    private fun describeCapture(capture: ShizukuBridge.CaptureResult?) = if (capture == null) "" else
        "DATA JARI (ms,x,y dalam skala 0..100000):\n${capture.data.take(30_000)}\n\nLAYAR SENTUH:\n${capture.report}"

    private fun describeSteps(list: List<MacroStep>) = buildString {
        for ((index, step) in list.withIndex()) {
            if (length > 30_000) { appendLine("(dipotong)"); break }
            appendLine("langkah ${index + 1} ${step.type} awal=${step.leadMs} durasi=${step.durationMs} jeda=${step.delayMs}")
            appendLine(if (step.type == StepType.TOUCH) step.touch.take(10_000) else "${step.x},${step.y} -> ${step.x2},${step.y2}")
        }
    }

    private fun describeScreen(context: Context): String = runCatching {
        val (rotation, width, height) = screenInfo(context)
        val window = if (Build.VERSION.SDK_INT < 30) "-" else
            context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { "${it.width()}x${it.height()}" }
        "rotasi=$rotation ukuran_asli=${width}x$height jendela=$window"
    }.getOrElse { "tidak terbaca (${it.message})" }

    private fun note(line: String) { if (playLog.length < 40_000) playLog.appendLine(line) }

    /** Rotation plus the display size in its natural orientation. */
    @Suppress("DEPRECATION")
    private fun screenInfo(context: Context): Triple<Int, Int, Int> {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = android.graphics.Point().also(display::getRealSize)
        val turned = display.rotation % 2 == 1
        return Triple(display.rotation, if (turned) size.y else size.x, if (turned) size.x else size.y)
    }

    fun stopPlayback() { job?.cancel() }

    /** [startDelay] covers only the time our own screen or popup needs to get out of the way. */
    fun play(context: Context, startDelay: Long) {
        if (playing || recording || busy || steps.isEmpty()) return
        val app = context.applicationContext
        val macroSteps = steps
        val times = repeatCount
        val gap = pause.millis()
        playing = true
        status = "Menjalankan macro…"
        playLog.setLength(0)
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            delay(startDelay)
            note("Layar saat putar: ${describeScreen(MacroAccessibilityService.instance ?: app)}")
            for (round in 1..times) {
                val exact = backend != "Accessibility" && ShizukuBridge.hasPermission()
                val plan = if (exact) Touch.merge(macroSteps) else macroSteps
                if (round == 1) note("Metode=$backend injeksi=${if (exact) "Shizuku" else "Accessibility"} " +
                    "pengulangan=$times jeda=${gap}ms\n${describeSteps(plan)}")
                for (step in plan) {
                    delay(step.leadMs)
                    perform(app, step)
                    // Multi-touch recordings keep their exact timing.
                    delay(if (step.type == StepType.TOUCH) step.delayMs.coerceAtLeast(1) else step.delayMs.coerceAtLeast(60))
                }
                if (round < times && gap > 0) waitWithCountdown(gap, round, times)
            }
            status = "Playback selesai"
        }
        newJob.invokeOnCompletion { cause ->
            playing = false
            // A failure keeps its own message; only a manual stop is reported as stopped.
            if (cause != null && status.startsWith("Menjalankan") || status.startsWith("Jeda ")) status = "Playback dihentikan"
            Diagnostics.savePlayback(app, "${playLog}Hasil: $status\n")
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
            StepType.TOUCH -> if (shizuku) {
                ShizukuBridge.playGesture(context, step.touch).fold(
                    onSuccess = { note("Injeksi: $it") },
                    onFailure = { fail(context, "Shizuku gagal: ${it.message}") }
                )
            } else {
                val accepted = active?.gesture(step) == true
                note("Gestur Accessibility diterima=$accepted")
                if (!accepted) fail(context, "Gestur ditolak. Gunakan Shizuku untuk rekaman ini")
                delay(step.durationMs)
            }
            StepType.TAP, StepType.SWIPE -> if (active != null) {
                active.gesture(step); delay(step.durationMs)
            } else {
                val swipe = step.type == StepType.SWIPE
                ShizukuBridge.swipe(context, step.x, step.y, if (swipe) step.x2 else step.x, if (swipe) step.y2 else step.y, step.durationMs.toInt()).orFail()
            }
            StepType.NOTIFICATIONS -> if (active != null) active.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                else ShizukuBridge.expandNotifications(context).orFail()
            StepType.TEXT -> {
                if (!shizuku) fail(context, "Input teks memerlukan Shizuku")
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
