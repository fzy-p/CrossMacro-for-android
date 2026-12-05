package dev.crossmacro.android

import dev.crossmacro.android.data.Point
import dev.crossmacro.android.data.Touch
import dev.crossmacro.android.shizuku.TouchDevice
import dev.crossmacro.android.shizuku.TouchParser
import dev.crossmacro.android.shizuku.findTouchDevices
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TouchTest {
    private val getevent = """
add device 1: /dev/input/event0
  name:     "gpio-keys"
  events:
    KEY (0001): 0072  0073
add device 2: /dev/input/event3
  name:     "touchscreen"
  events:
    KEY (0001): 014a
    ABS (0003): 002f  : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
                0035  : value 0, min 0, max 1079, fuzz 0, flat 0, resolution 0
                0036  : value 0, min 0, max 2399, fuzz 0, flat 0, resolution 0
                0039  : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
"""

    @Test fun findsOnlyTheTouchscreen() {
        assertEquals(listOf(TouchDevice("/dev/input/event3", 0, 1079, 0, 2399)), findTouchDevices(getevent))
    }

    @Test fun parsesTwoFingersAtOnce() {
        val p = TouchParser(TouchDevice("x", 0, 999, 0, 999), is64Bit = true)
        fun send(t: Long, type: Int, code: Int, value: Int) {
            val b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            b.putLong(t / 1000).putLong(t % 1000 * 1000).putShort(type.toShort()).putShort(code.toShort()).putInt(value)
            p.feed(b.array())
        }
        // finger 0 down
        send(1000, 3, 0x39, 1); send(1000, 3, 0x35, 100); send(1000, 3, 0x36, 200); send(1000, 0, 0, 0)
        // finger 1 down while finger 0 is held
        send(1100, 3, 0x2f, 1); send(1100, 3, 0x39, 2); send(1100, 3, 0x35, 500); send(1100, 3, 0x36, 600); send(1100, 0, 0, 0)
        // finger 1 up, then finger 0 moves and lifts
        send(1200, 3, 0x39, -1); send(1200, 0, 0, 0)
        send(1300, 3, 0x2f, 0); send(1300, 3, 0x35, 300); send(1300, 0, 0, 0)
        send(1400, 3, 0x39, -1); send(1400, 0, 0, 0)

        val fingers = p.result().sortedBy { it.first().t }
        assertEquals(2, fingers.size)
        assertEquals(Point(1000, 10_000, 20_000), fingers[0].first())
        assertEquals(1400L, fingers[0].last().t)
        assertEquals(30_000, fingers[0].last().x)
        assertEquals(1100L, fingers[1].first().t)
        assertEquals(1200L, fingers[1].last().t)
    }

    private fun parser(slot: Int = 0) = TouchParser(TouchDevice("x", 0, 999, 0, 999, slot), is64Bit = true)

    /** One kernel report: (code, value) pairs followed by SYN_REPORT. */
    private fun TouchParser.touch(t: Long, vararg values: Pair<Int, Int>) {
        values.forEach { event(t, 3, it.first, it.second) }
        event(t, 0, 0, 0)
    }

    @Test fun liftOfAnEarlierFingerDoesNotTurnTheNextDragIntoATap() {
        val p = parser()
        // A finger that was already down before recording moves and lifts.
        p.touch(10, 0x35 to 50)
        p.touch(20, 0x39 to -1)
        p.touch(100, 0x39 to 7, 0x35 to 100, 0x36 to 100)
        p.touch(200, 0x35 to 400)
        p.touch(300, 0x39 to -1)
        val finger = p.result().single()
        assertEquals(listOf(100L, 200L, 300L), finger.map { it.t })
        assertEquals(40_000, finger.last().x)
    }

    @Test fun startsOnTheSlotReportedByTheProbe() {
        assertEquals(1, findTouchDevices(getevent.replace("002f  : value 0,", "002f  : value 1,")).single().slot)
        val p = parser(slot = 1)
        // The first finger uses the current slot, so the kernel sends no slot number for it.
        p.touch(0, 0x39 to 1, 0x35 to 100, 0x36 to 100)
        p.touch(50, 0x2f to 0, 0x39 to 2, 0x35 to 800, 0x36 to 800)
        p.touch(90, 0x39 to -1)
        p.touch(120, 0x2f to 1, 0x39 to -1)
        assertEquals(listOf(10_000, 80_000), p.result().sortedBy { it.first().t }.map { it.first().x })
    }

    @Test fun fillsOrSkipsACoordinateTheKernelDidNotResend() {
        val p = parser()
        // X equals the slot's value from before recording, so only Y arrives at first.
        p.touch(0, 0x39 to 1, 0x36 to 200)
        p.touch(50, 0x35 to 300)
        p.touch(90, 0x39 to -1)
        // X never arrives for this slot: skip the touch instead of tapping the screen edge.
        p.touch(200, 0x2f to 1, 0x39 to 2, 0x36 to 500)
        p.touch(250, 0x39 to -1)
        val finger = p.result().single()
        assertEquals(30_000, finger.first().x)
        assertEquals(20_000, finger.first().y)
    }

    @Test fun groupsOverlappingFingersAndKeepsPauses() {
        val a = listOf(Point(0, 1, 1), Point(500, 2, 2))
        val b = listOf(Point(100, 3, 3), Point(200, 3, 3))
        val c = listOf(Point(900, 4, 4), Point(950, 4, 4))
        val steps = Touch.toSteps(listOf(c, a, b))
        assertEquals(2, steps.size)
        assertEquals(2, Touch.decode(steps[0].touch).size)
        assertEquals(500L, steps[0].durationMs)
        assertEquals(400L, steps[0].delayMs)
        assertEquals(0L, Touch.decode(steps[1].touch)[0].first().t)
    }

    @Test fun mergedPlaybackKeepsTheRecordedTimeline() {
        val original = listOf(
            listOf(Point(700, 1, 1), Point(900, 2, 2)),
            listOf(Point(1500, 3, 3), Point(1600, 3, 3)),
            listOf(Point(4000, 4, 4), Point(4200, 5, 5))
        )
        val steps = Touch.toSteps(original)
        assertEquals(700L, steps[0].leadMs)
        val merged = Touch.merge(steps)
        assertEquals(1, merged.size)
        assertEquals(original, Touch.decode(merged[0].touch))
    }

    @Test fun scheduleProducesConsistentPointerSequence() {
        val frames = Touch.schedule(listOf(
            listOf(Point(0, 1, 1), Point(300, 2, 2)),
            listOf(Point(100, 5, 5), Point(200, 6, 6))
        ))
        assertEquals(listOf("DOWN1", "DOWN2", "MOVE2", "UP2", "MOVE1", "UP1"), frames.map { "${it.action}${it.pointers.size}" })
        assertEquals(1, frames[1].index)
        assertEquals(listOf(0, 1), frames[1].pointers.map { it.first })
    }

    @Test fun fingerThatTouchesAgainKeepsItsPlaceBeforeTheHeldFinger() {
        // Left touches first, right stays down, left lifts once and touches again.
        val frames = Touch.schedule(listOf(
            listOf(Point(0, 1, 1), Point(100, 1, 1)),
            listOf(Point(50, 9, 9), Point(500, 9, 9)),
            listOf(Point(200, 2, 2), Point(400, 3, 3))
        ))
        val again = frames.single { it.t == 200L }
        assertEquals(Touch.Action.DOWN, again.action)
        assertEquals(0, again.index)
        assertEquals(listOf(0 to Point(200, 2, 2), 1 to Point(50, 9, 9)), again.pointers)
        val lift = frames.single { it.t == 401L }
        assertEquals(0, lift.index)
        assertEquals(listOf(0, 1), lift.pointers.map { it.first })
    }

    @Test fun mapsPanelCoordinatesForEachRotation() {
        val w = 1000
        val h = 2000
        assertEquals(100 to 400, Touch.toScreen(10_000, 20_000, 0, w, h))
        assertEquals(400 to 900, Touch.toScreen(10_000, 20_000, 1, w, h))
        assertEquals(900 to 1600, Touch.toScreen(10_000, 20_000, 2, w, h))
        assertEquals(1600 to 100, Touch.toScreen(10_000, 20_000, 3, w, h))
    }
}
