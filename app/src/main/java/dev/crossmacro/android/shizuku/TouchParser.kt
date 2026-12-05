package dev.crossmacro.android.shizuku

import dev.crossmacro.android.data.Point
import dev.crossmacro.android.data.Touch
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class TouchDevice(val path: String, val minX: Int, val maxX: Int, val minY: Int, val maxY: Int, val slot: Int = 0)

/** Finds multi-touch devices in the output of `getevent -p`. */
fun findTouchDevices(output: String): List<TouchDevice> {
    val axis = Regex("""\b(002f|0035|0036)\s*:\s*value (-?\d+), min (-?\d+), max (-?\d+)""")
    return output.split(Regex("(?m)^add device \\d+: ")).drop(1).mapNotNull { block ->
        // axis code -> [current value, min, max]
        val axes = axis.findAll(block).associate { m -> m.groupValues[1] to m.groupValues.drop(2).map { it.toInt() } }
        val (_, minX, maxX) = axes["0035"] ?: return@mapNotNull null
        val (_, minY, maxY) = axes["0036"] ?: return@mapNotNull null
        if (maxX <= minX || maxY <= minY) null
        else TouchDevice(block.lineSequence().first().trim(), minX, maxX, minY, maxY, axes["002f"]?.first() ?: 0)
    }
}

/** Parses Linux input_event records (multi-touch protocol B) into finger paths. */
class TouchParser(private val device: TouchDevice, private val is64Bit: Boolean, private val origin: Long = 0) {
    val eventSize = if (is64Bit) 24 else 16
    private class Slot { var x = UNKNOWN; var y = UNKNOWN; var path: MutableList<Point>? = null; var down = false; var up = false }
    private val slots = HashMap<Int, Slot>()
    // The kernel only sends a slot number when it changes, so start from the one it is on now.
    private var current = device.slot
    private val finished = mutableListOf<List<Point>>()

    // Diagnostics
    private val raw = StringBuilder()
    private var events = 0
    private var incomplete = 0
    private var orphanLifts = 0
    private var synDropped = 0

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
        if (events++ < RAW_LIMIT) raw.append("${timeMs - origin} $type ${code.toString(16)} $value\n")
        if (type == 3) {
            if (code == 0x2f) { current = value; return }
            val slot = slots.getOrPut(current) { Slot() }
            when (code) {
                0x35 -> slot.x = value
                0x36 -> slot.y = value
                0x39 -> if (value == -1) slot.up = true else { slot.down = true; slot.up = false }
            }
        } else if (type == 0 && code == 3) {
            synDropped++
        } else if (type == 0 && code == 0) {
            for (slot in slots.values) {
                if (slot.down) { finish(slot); slot.path = mutableListOf(); slot.down = false }
                val path = slot.path
                if (path == null) {
                    // A finger that was down before recording lifted. It must not end the next touch.
                    if (slot.up) { orphanLifts++; slot.up = false }
                    continue
                }
                val point = Point(timeMs, scale(slot.x, device.minX, device.maxX), scale(slot.y, device.minY, device.maxY))
                val last = path.lastOrNull()
                // Keep changes at most every 8 ms, and always the lift-off position.
                if (last == null || slot.up || (point.t - last.t >= 8 && (point.x != last.x || point.y != last.y))) path.add(point)
                if (slot.up) { finish(slot); slot.up = false }
            }
        }
    }

    private fun scale(v: Int, min: Int, max: Int) =
        if (v == UNKNOWN) UNKNOWN else ((v - min).toLong() * Touch.SCALE / (max - min + 1)).toInt()

    private fun finish(slot: Slot) {
        val path = slot.path ?: return
        slot.path = null
        // A value equal to the slot's previous touch is not sent again, so it can be missing at first.
        // Take it from the first point that has it; without any, skip the touch rather than jump to an edge.
        val x = path.firstOrNull { it.x != UNKNOWN }?.x
        val y = path.firstOrNull { it.y != UNKNOWN }?.y
        if (x == null || y == null) { incomplete++; return }
        finished.add(path.map { it.copy(x = if (it.x == UNKNOWN) x else it.x, y = if (it.y == UNKNOWN) y else it.y) })
    }

    /** Completed fingers; fingers still on screen are closed too. */
    fun result(): List<List<Point>> { slots.values.forEach(::finish); return finished.toList() }

    /** Call after [result]. Raw lines are: ms-since-start, type, code (hex), value. */
    fun report(): String = "== ${device.path} X=${device.minX}..${device.maxX} Y=${device.minY}..${device.maxY} " +
        "slot_awal=${device.slot} event=$events tanpa_posisi=$incomplete angkat_tanpa_tekan=$orphanLifts syn_dropped=$synDropped\n$raw"

    private companion object {
        const val UNKNOWN = Int.MIN_VALUE
        const val RAW_LIMIT = 2_500
    }
}
