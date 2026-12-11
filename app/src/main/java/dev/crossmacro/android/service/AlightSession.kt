package dev.crossmacro.android.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import dev.crossmacro.android.shizuku.ShizukuBridge
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

internal const val ALIGHT = "com.alightcreative.motion"

/** Volume Up operates the recorder without adding a control tap to the trace. */
internal class AlightSession(private val service: MacroAccessibilityService) {
    private enum class State { IDLE, ARMED, STARTING, RECORDING, FINISHING, PLAYING }
    private var state = State.IDLE
    private var record = false
    private var repeats = 1
    private var startMs = 0L
    private var repeatMs = 0L
    private var aborted = false
    private var token = 0L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val trace = File(service.filesDir, "alight.touch")
    private val temp = File(service.filesDir, "alight.touch.tmp")
    private var banner: TextView? = null
    private var seenTarget = false
    private var watch: Job? = null
    private var action: Job? = null
    private var initialScreen = emptyList<Int>()

    private fun screen(): List<Int> {
        val display = wm.defaultDisplay
        val size = Point().also { display.getRealSize(it) }
        return listOf(size.x, size.y, display.rotation)
    }
    private fun onTarget() = service.rootInActiveWindow?.packageName?.toString() == ALIGHT

    fun arm(capture: Boolean, count: Int, start: Long, interval: Long) {
        check(state == State.IDLE || state == State.ARMED) { "Sesi sebelumnya masih aktif" }
        check(capture || trace.isFile) { "Rekam gerakan di Alight Motion dahulu" }
        clear()
        state = State.ARMED
        record = capture; repeats = count; startMs = start; repeatMs = interval
        seenTarget = false; aborted = false
        watch = scope.launch {
            while (isActive) {
                if (onTarget()) {
                    if (!seenTarget && state == State.ARMED) {
                        seenTarget = true
                        label(if (record) "Volume + untuk mulai rekam" else "Volume + untuk mulai putar")
                    }
                    if (state in listOf(State.STARTING, State.RECORDING, State.PLAYING) && screen() != initialScreen) abort()
                } else if (seenTarget) abort()
                delay(80)
            }
        }
    }

    fun key(): Boolean {
        if (state == State.IDLE || !onTarget()) return false
        when (state) {
            State.ARMED -> {
                seenTarget = true
                initialScreen = screen()
                if (record) beginRecording() else beginPlayback()
            }
            State.RECORDING -> finishRecording()
            State.PLAYING -> abort()
            else -> Unit
        }
        return true
    }

    private fun beginRecording() {
        state = State.STARTING
        label("Menyiapkan perekam…")
        action = scope.launch {
            var started = false
            try {
                val (w,h,r) = initialScreen
                ShizukuBridge.touch(service) { remote ->
                    ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY).use {
                        remote.startTouch(it, w, h, r)
                    }
                }
                started = true
                if (aborted || !onTarget()) error("Rekaman dibatalkan")
                state = State.RECORDING
                label("Merekam • lepas jari, lalu Volume + untuk simpan")
            } catch (e: Exception) {
                if (started) runCatching { ShizukuBridge.touch(service) { it.finishTouch() } }
                temp.delete()
                end(e.message ?: "Gagal merekam")
            }
        }
    }

    private fun finishRecording() {
        state = State.FINISHING
        action = scope.launch {
            try {
                ShizukuBridge.touch(service) { it.finishTouch() }
                check(!aborted) { "Rekaman dibatalkan" }
                check(temp.renameTo(trace)) { "Gagal menyimpan rekaman" }
                end("Gerakan tersimpan")
            } catch (e: Exception) {
                temp.delete()
                end(e.message ?: "Gagal menyimpan")
            }
        }
    }

    private fun beginPlayback() {
        state = State.PLAYING
        token = UUID.randomUUID().leastSignificantBits
        action = scope.launch {
            try {
                val (w,h,r) = initialScreen
                label("Bersiap memutar • Volume + untuk batal")
                delay(startMs)
                repeat(repeats) { n ->
                    check(!aborted && onTarget() && screen() == initialScreen) { "Pemutaran dibatalkan" }
                    label("Memutar ${n + 1}/$repeats • Volume + untuk berhenti")
                    ShizukuBridge.touch(service) { remote ->
                        ParcelFileDescriptor.open(trace, ParcelFileDescriptor.MODE_READ_ONLY).use {
                            remote.playTouch(it, w, h, r, token)
                        }
                    }
                    if (n + 1 < repeats) delay(repeatMs)
                }
                end("Pemutaran selesai")
            } catch (e: Exception) { end(if (aborted) "Pemutaran dihentikan" else e.message ?: "Gagal memutar") }
        }
    }

    private fun abort() {
        if (aborted) return
        aborted = true
        when (state) {
            State.ARMED -> end("Sesi dibatalkan")
            State.RECORDING -> finishRecording()
            State.PLAYING -> {
                ShizukuBridge.cancelTouch(token)
                action?.cancel()
            }
            else -> Unit
        }
    }

    private fun label(message: String) {
        val view = banner ?: TextView(service).also {
            it.setTextColor(Color.WHITE); it.setBackgroundColor(0xd9272730.toInt())
            it.setPadding(18, 8, 18, 8)
            val params = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT)
            params.gravity = Gravity.TOP or Gravity.END
            wm.addView(it, params)
            banner = it
        }
        view.text = message
    }
    private fun clear() {
        watch?.cancel(); watch = null
        banner?.let { runCatching { wm.removeView(it) } }; banner = null
        state = State.IDLE
    }
    private fun end(message: String) {
        clear()
        Toast.makeText(service, message, Toast.LENGTH_LONG).show()
    }
    fun close() { abort(); clear() }
}
