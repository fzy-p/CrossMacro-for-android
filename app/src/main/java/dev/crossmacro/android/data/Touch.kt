package dev.crossmacro.android.data

/*
 * Multi-finger touch data. Pure Kotlin so it can be unit tested.
 * Text form: one finger per line, "time,x,y time,x,y ..." (time in ms).
 */
data class Point(val t: Long, val x: Int, val y: Int)
typealias Finger = List<Point>

object Touch {
    fun encode(fingers: List<Finger>): String =
        fingers.joinToString("\n") { finger -> finger.joinToString(" ") { "${it.t},${it.x},${it.y}" } }

    fun decode(text: String): List<Finger> = text.lineSequence().filter { it.isNotBlank() }.map { line ->
        line.trim().split(' ').map { part ->
            val v = part.split(',')
            Point(v[0].toLong(), v[1].toInt(), v[2].toInt())
        }
    }.toList()

    /** Groups fingers that overlap in time into one step each; pauses between groups become delays. */
    fun toSteps(fingers: List<Finger>): List<MacroStep> {
        val groups = mutableListOf<MutableList<Finger>>()
        var end = Long.MIN_VALUE
        for (finger in fingers.filter { it.isNotEmpty() }.sortedBy { it.first().t }) {
            if (groups.isEmpty() || finger.first().t > end) groups.add(mutableListOf())
            groups.last().add(finger)
            end = maxOf(end, finger.last().t)
        }
        return groups.mapIndexed { index, group ->
            val start = group.first().first().t
            val stop = group.maxOf { it.last().t }
            val next = groups.getOrNull(index + 1)?.first()?.first()?.t
            MacroStep(
                StepType.TOUCH,
                touch = encode(group.map { f -> f.map { it.copy(t = it.t - start) } }),
                durationMs = (stop - start).coerceAtLeast(1),
                delayMs = if (next == null) 250 else next - stop,
                // Wait between pressing Record and the first touch.
                leadMs = if (index == 0) start.coerceAtLeast(0) else 0
            )
        }
    }

    /** Joins consecutive touch steps onto one timeline, so playback delays cannot pile up between them. */
    fun merge(steps: List<MacroStep>): List<MacroStep> {
        val result = mutableListOf<MacroStep>()
        var index = 0
        while (index < steps.size) {
            if (steps[index].type != StepType.TOUCH) { result.add(steps[index++]); continue }
            val fingers = mutableListOf<Finger>()
            var clock = 0L
            var last = steps[index]
            while (index < steps.size && steps[index].type == StepType.TOUCH) {
                last = steps[index++]
                clock += last.leadMs
                decode(last.touch).forEach { f -> fingers.add(f.map { it.copy(t = it.t + clock) }) }
                clock += last.durationMs
                if (index < steps.size && steps[index].type == StepType.TOUCH) clock += last.delayMs
            }
            result.add(MacroStep(StepType.TOUCH, touch = encode(fingers), durationMs = clock, delayMs = last.delayMs))
        }
        return result
    }

    /** Raw capture uses 0..SCALE in the panel's natural orientation. [rotation] is 0..3 (Surface.ROTATION_*). */
    const val SCALE = 100_000

    fun toScreen(nx: Int, ny: Int, rotation: Int, naturalWidth: Int, naturalHeight: Int): Pair<Int, Int> {
        val x = nx.toDouble() / SCALE
        val y = ny.toDouble() / SCALE
        val (sx, sy) = when (rotation) {
            1 -> y * naturalHeight to (1 - x) * naturalWidth
            2 -> (1 - x) * naturalWidth to (1 - y) * naturalHeight
            3 -> (1 - y) * naturalHeight to x * naturalWidth
            else -> x * naturalWidth to y * naturalHeight
        }
        return sx.toInt().coerceAtLeast(0) to sy.toInt().coerceAtLeast(0)
    }

    enum class Action { DOWN, MOVE, UP }

    /** One injected event. [pointers] lists every finger on screen as (pointerId, position), ordered by id. */
    data class Frame(val t: Long, val action: Action, val index: Int, val pointers: List<Pair<Int, Point>>)

    /** Turns finger paths into an ordered, consistent down/move/up sequence. */
    fun schedule(fingers: List<Finger>): List<Frame> {
        data class Change(val t: Long, val action: Action, val finger: Int, val point: Point)
        val changes = fingers.flatMapIndexed { i, path ->
            if (path.isEmpty()) emptyList() else
                listOf(Change(path.first().t, Action.DOWN, i, path.first())) +
                    path.drop(1).map { Change(it.t, Action.MOVE, i, it) } +
                    Change(path.last().t + 1, Action.UP, i, path.last())
        }.sortedWith(compareBy<Change>({ it.t }, { it.action.ordinal }))
        val ids = HashMap<Int, Int>()                // finger -> pointer id
        val positions = HashMap<Int, Point>()
        val frames = mutableListOf<Frame>()
        // Real touchscreen events list pointers by id, so a finger that touches again gets its old place back.
        fun snapshot() = ids.entries.sortedBy { it.value }.map { (finger, id) -> id to positions.getValue(finger) }
        for (change in changes) {
            positions[change.finger] = change.point
            if (change.action == Action.DOWN) ids[change.finger] = (0..31).first { it !in ids.values }
            val id = ids[change.finger] ?: continue
            val pointers = snapshot()
            frames.add(Frame(change.t, change.action, pointers.indexOfFirst { it.first == id }, pointers))
            if (change.action == Action.UP) ids.remove(change.finger)
        }
        return frames
    }
}
