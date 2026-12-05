package dev.crossmacro.android.shizuku

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import dev.crossmacro.android.data.Touch
import java.io.DataInputStream
import java.io.FileInputStream
import kotlin.system.exitProcess

/**
 * Shizuku UserService (runs as shell). Shizuku uses this class as the Binder.
 * Narrow bridge: touch capture, touch injection, tap/swipe/text/key. No arbitrary shell commands.
 */
class ShellUserService : IShellService.Stub() {
    private class Capture(val process: Process, val thread: Thread, val parser: TouchParser)

    private var captures = emptyList<Capture>()
    private var captured = ""
    private var captureStart = 0L
    private var captureInfo = ""
    private var captureLog = ""
    private val gesture = StringBuilder()
    @Volatile private var cancelled = false
    @Volatile private var playLog = ""

    override fun destroy() { stopProcesses(); exitProcess(0) }
    override fun tap(x: Int, y: Int): String = runInput(listOf("input", "tap", "$x", "$y"))
    override fun text(value: String): String =
        runInput(listOf("input", "text", value.replace("%", "%25").replace(" ", "%s")))
    override fun keyEvent(keyCode: Int): String = runInput(listOf("input", "keyevent", "$keyCode"))
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): String =
        runInput(listOf("input", "swipe", "$x1", "$y1", "$x2", "$y2", "$durationMs"))
    override fun expandNotifications(): String = runInput(listOf("cmd", "statusbar", "expand-notifications"))

    /** Reads the touchscreen directly, so apps receive touches normally. Returns "" on success. */
    @Synchronized override fun startCapture(): String = try {
        stopProcesses()
        val probe = ProcessBuilder("getevent", "-p").redirectErrorStream(true).start()
        val output = probe.inputStream.bufferedReader().readText()
        val devices = findTouchDevices(output)
        val blocks = output.split(Regex("(?m)^(?=add device )"))
            .filter { block -> devices.any { block.lineSequence().first().trim().endsWith(it.path) } }
        captureInfo = "proses64=${android.os.Process.is64Bit()} toybox=${toyboxBits()} perangkat_sentuh=${devices.size}\n" +
            if (devices.isEmpty()) output.take(8_000) else blocks.joinToString("").take(8_000)
        captureLog = captureInfo
        // /dev/input timestamps use the wall clock.
        captureStart = System.currentTimeMillis()
        captures = devices.map { device ->
            val parser = TouchParser(device, android.os.Process.is64Bit(), captureStart)
            val process = ProcessBuilder("cat", device.path).start()
            val thread = Thread {
                val record = ByteArray(parser.eventSize)
                val input = DataInputStream(process.inputStream)
                runCatching { while (true) { input.readFully(record); parser.feed(record) } }
            }
            thread.start()
            Capture(process, thread, parser)
        }
        Thread.sleep(60)
        if (captures.none { it.thread.isAlive }) "Layar sentuh tidak bisa dibaca" else ""
    } catch (e: Exception) { e.message ?: "Gagal membaca layar sentuh" }

    private fun toyboxBits(): String = runCatching {
        val head = ByteArray(5)
        DataInputStream(FileInputStream("/system/bin/toybox")).use { it.readFully(head) }
        if (head[4].toInt() == 2) "64" else "32"
    }.getOrDefault("?")

    private fun stopProcesses() {
        captures.forEach { it.process.destroy() }
        captures.forEach { it.thread.join(500) }
        captures = emptyList()
    }

    /** Stops capturing and returns the length of the result, read in chunks with readCapture. */
    @Synchronized override fun stopCapture(): Int {
        val active = captures
        stopProcesses()
        captured = Touch.encode(active.flatMap { it.parser.result() }
            .map { finger -> finger.map { it.copy(t = (it.t - captureStart).coerceAtLeast(0)) } })
        captureLog = (captureInfo + "\n" + active.joinToString("\n") { it.parser.report() }).take(CHUNK)
        return captured.length
    }

    override fun readCapture(offset: Int): String = captured.substring(offset, minOf(captured.length, offset + CHUNK))
    override fun captureReport(): String = captureLog

    override fun clearGesture() { gesture.setLength(0); cancelled = false; playLog = "" }
    override fun appendGesture(chunk: String) { gesture.append(chunk) }
    override fun cancelGesture() { cancelled = true }
    override fun playReport(): String = playLog

    /** Injects the loaded multi-finger gesture with its original timing. Returns "" on success. */
    override fun playGesture(): String {
        var sender: ((MotionEvent) -> Unit)? = null
        var held: Touch.Frame? = null
        var downTime = 0L
        var total = 0
        var sent = 0
        var maxLate = 0L
        return try {
            val frames = Touch.schedule(Touch.decode(gesture.toString()))
            total = frames.size
            val inject = injector().also { sender = it }
            val start = SystemClock.uptimeMillis()
            for (frame in frames) {
                while (!cancelled) {
                    val wait = start + frame.t - SystemClock.uptimeMillis()
                    if (wait <= 0) break
                    Thread.sleep(minOf(wait, 20))
                }
                if (cancelled) break
                val now = SystemClock.uptimeMillis()
                maxLate = maxOf(maxLate, now - start - frame.t)
                // Each new touch has its own down time; apps use it to tell taps from long presses.
                if (frame.action == Touch.Action.DOWN && frame.pointers.size == 1) downTime = now
                val action = when {
                    frame.action == Touch.Action.MOVE -> MotionEvent.ACTION_MOVE
                    frame.pointers.size == 1 -> if (frame.action == Touch.Action.DOWN) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP
                    else -> (if (frame.action == Touch.Action.DOWN) MotionEvent.ACTION_POINTER_DOWN else MotionEvent.ACTION_POINTER_UP) or
                        (frame.index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                }
                inject(motion(downTime, now, action, frame))
                sent++
                held = if (frame.action != Touch.Action.UP) frame
                    else frame.copy(pointers = frame.pointers.filterIndexed { i, _ -> i != frame.index })
            }
            ""
        } catch (e: Exception) {
            (e.cause ?: e).message ?: "Gagal mengirim sentuhan"
        } finally {
            // Never leave fingers stuck down after a manual stop or an error.
            held?.takeIf { it.pointers.isNotEmpty() }?.let { frame ->
                runCatching { sender?.invoke(motion(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, frame)) }
            }
            playLog = "frame=$total terkirim=$sent telat_maks=${maxLate}ms dibatalkan=$cancelled"
        }
    }

    private fun motion(downTime: Long, eventTime: Long, action: Int, frame: Touch.Frame): MotionEvent {
        val properties = Array(frame.pointers.size) { i ->
            MotionEvent.PointerProperties().apply { id = frame.pointers[i].first; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(frame.pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = frame.pointers[i].second.x.toFloat(); y = frame.pointers[i].second.y.toFloat(); pressure = 1f; size = 1f
            }
        }
        return MotionEvent.obtain(downTime, eventTime, action, properties.size, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }

    /** InputManager injection is hidden API; the shell user is allowed to call it. */
    private fun injector(): (MotionEvent) -> Unit {
        val type = runCatching { Class.forName("android.hardware.input.InputManagerGlobal") }
            .getOrElse { Class.forName("android.hardware.input.InputManager") }
        val manager = type.getDeclaredMethod("getInstance").invoke(null)
        val method = type.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        return { event ->
            val accepted = method.invoke(manager, event, 0) as Boolean
            event.recycle()
            check(accepted) { "Sentuhan ditolak sistem" }
        }
    }

    private fun runInput(command: List<String>): String {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        return "exit=${process.waitFor()}\n$output"
    }

    private companion object { const val CHUNK = 100_000 }
}
