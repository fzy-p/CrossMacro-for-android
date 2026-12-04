package dev.crossmacro.android.shizuku

import dev.crossmacro.android.data.Point
import dev.crossmacro.android.data.Touch
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class TouchDevice(val path: String, val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

/** Finds multi-touch devices in the output of `getevent -p`. */
fun findTouchDevices(output: String): List<TouchDevice> {
    val axis = Regex("""\b(0035|0036)\s*:\s*value -?\d+, min (-?\d+), max (-?\d+)""")
    return output.split(Regex("(?m)^add device \\d+: ")).drop(1).mapNotNull { block ->
        val axes = axis.findAll(block).associate { it.groupValues[1] to (it.groupValues[2].toInt() to it.groupValues[3].toInt()) }
        val x = axes["0035"] ?: return@mapNotNull null
        val y = axes["0036"] ?: return@mapNotNull null
        if (x.second <= x.first || y.second <= y.first) null
        else TouchDevice(block.lineSequence().first().trim(), x.first, x.second, y.first, y.second)
    }
}

/** Parses Linux input_event records (multi-touch protocol B) into finger paths. */
class TouchParser(private val device: TouchDevice, private val is64Bit: Boolean) {
    val eventSize = if (is64Bit) 24 else 16
    private class Slot { var x = 0; var y = 0; var path: MutableList<Point>? = null; var down = false; var up = false }
    private val slots = HashMap<Int, Slot>()
    private var current = 0
    private val finished = mutableListOf<List<Point>>()

    fun feed(record: ByteArray) {
        val b = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
        val seconds = if (is64Bit) b.long else b.int.toLong()
        val micros = if (is64Bit) b.long else b.int.toLong()
        val type = b.short.toInt()
        val code = b.short.toInt()
        val value = b.int
        event(seconds * 1000 + micros / 1000, type, code, value)
    }

    fun event(timeMs: Long, type: Int, code: Int, value: Int) {
        if (type == 3) {
            if (code == 0x2f) { current = value; return }
            val slot = slots.getOrPut(current) { Slot() }
            when (code) {
                0x35 -> slot.x = value
                0x36 -> slot.y = value
                0x39 -> if (value == -1) slot.up = true else slot.down = true
            }
        } else if (type == 0 && code == 0) {
            for (slot in slots.values) {
                if (slot.down) { finish(slot); slot.path = mutableListOf(); slot.down = false }
                val path = slot.path ?: continue
                val point = Point(timeMs, scale(slot.x, device.minX, device.maxX), scale(slot.y, device.minY, device.maxY))
                val last = path.lastOrNull()
                // Keep changes at most every 8 ms, and always the lift-off position.
                if (last == null || slot.up || (point.t - last.t >= 8 && (point.x != last.x || point.y != last.y))) path.add(point)
                if (slot.up) { finish(slot); slot.up = false }
            }
        }
    }

    private fun scale(v: Int, min: Int, max: Int) = ((v - min).toLong() * Touch.SCALE / (max - min + 1)).toInt()
    private fun finish(slot: Slot) { slot.path?.takeIf { it.isNotEmpty() }?.let { finished.add(it) }; slot.path = null }

    /** Completed fingers; fingers still on screen are closed too. */
    fun result(): List<List<Point>> { slots.values.forEach(::finish); return finished.toList() }
}
