package dev.crossmacro.android.shizuku

import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import java.io.DataInputStream

/** Runs only inside the authorized Shizuku shell process. Coordinates target the primary display. */
internal class TouchPlayer(private val width: Int, private val height: Int, private val rotation: Int,
    private val csv: java.io.BufferedWriter?, private val round: Int) {
    private var origin = 0L
    private var target = 0L
    private data class Finger(val tracking: Int, val x: Float, val y: Float)
    private val active = sortedMapOf<Int, Finger>()
    private val managerClass = Class.forName(if (Build.VERSION.SDK_INT >= 34)
        "android.hardware.input.InputManagerGlobal" else "android.hardware.input.InputManager")
    private val manager = managerClass.getMethod("getInstance").invoke(null)
    private val inject = managerClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    private var downTime = 0L

    fun play(input: DataInputStream, cancelled: () -> Boolean) {
        origin = SystemClock.uptimeMillis()
        var previous = -1
        try {
            while (true) {
                val offset = input.readInt()
                if (offset == -1) { check(active.isEmpty()); return }
                require(offset >= previous && offset <= TouchTrace.LIMIT_MS)
                previous = offset
                val count = input.readUnsignedByte()
                require(count <= TouchTrace.SLOTS)
                val next = sortedMapOf<Int, Finger>()
                repeat(count) {
                    val slot = input.readUnsignedByte()
                    val tracking = input.readInt()
                    val x = input.readFloat()
                    val y = input.readFloat()
                    require(slot < TouchTrace.SLOTS && slot !in next && x in 0f..1f && y in 0f..1f)
                    val (u, v) = when (rotation) {
                        1 -> y to 1f - x
                        2 -> 1f - x to 1f - y
                        3 -> 1f - y to x
                        else -> x to y
                    }
                    next[slot] = Finger(tracking, u * (width - 1), v * (height - 1))
                }
                target = offset.toLong()
                val deadline = origin + offset
                while (true) {
                    check(!cancelled()) { "Pemutaran dihentikan" }
                    val left = deadline - SystemClock.uptimeMillis()
                    if (left <= 0) break
                    SystemClock.sleep(minOf(left, 10L))
                }
                val now = SystemClock.uptimeMillis()
                val moved = active.keys.filter { next[it]?.tracking == active[it]?.tracking && next[it] != active[it] }
                for (slot in moved) active[slot] = next.getValue(slot)
                for (slot in active.keys.toList()) if (next[slot]?.tracking != active.getValue(slot).tracking) {
                    send(if (active.size == 1) MotionEvent.ACTION_UP else indexed(MotionEvent.ACTION_POINTER_UP, slot), now)
                    active.remove(slot)
                }
                val added = next.keys.filter { it !in active }
                for (slot in added) {
                    active[slot] = next.getValue(slot)
                    if (active.size == 1) downTime = now
                    send(if (active.size == 1) MotionEvent.ACTION_DOWN else indexed(MotionEvent.ACTION_POINTER_DOWN, slot), now)
                }
                if (moved.isNotEmpty() && added.isEmpty()) send(MotionEvent.ACTION_MOVE, now)
            }
        } finally {
            if (active.isNotEmpty()) runCatching { send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis()) }
            active.clear()
        }
    }

    private fun indexed(action: Int, slot: Int) =
        action or (active.keys.indexOf(slot) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun send(action: Int, time: Long) {
        val properties = active.keys.map { slot ->
            MotionEvent.PointerProperties().apply { id = slot; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }.toTypedArray()
        val coords = active.values.map { point ->
            MotionEvent.PointerCoords().apply { x = point.x; y = point.y; pressure = 1f; size = 1f }
        }.toTypedArray()
        val event = MotionEvent.obtain(downTime, time, action, active.size, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            val sent = SystemClock.uptimeMillis() - origin
            val start = System.nanoTime()
            var accepted = false
            try {
                accepted = inject.invoke(manager, event, 0) == true
                check(accepted) { "Android menolak injeksi sentuhan" }
            } finally {
                if (csv != null) {
                    val duration = (System.nanoTime() - start) / 1000
                    val name = MotionEvent.actionToString(event.actionMasked).substringBefore('(')
                    val slot = if (event.actionMasked == MotionEvent.ACTION_MOVE) -1 else event.getPointerId(event.actionIndex)
                    csv.write("$round,$name,$slot,${active.size},$target,$sent,${sent-target},$duration,$accepted\n")
                }
            }
        }
        finally { event.recycle() }
    }
}
