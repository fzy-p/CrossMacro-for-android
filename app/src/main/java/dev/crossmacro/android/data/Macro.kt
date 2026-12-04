package dev.crossmacro.android.data

import org.json.JSONArray
import org.json.JSONObject

enum class StepType { TAP, TEXT, KEY, WAIT, SWIPE, NOTIFICATIONS, TOUCH }
data class MacroStep(val type: StepType, val x: Int = 0, val y: Int = 0, val value: String = "", val keyCode: Int = 0, val delayMs: Long = 250, val x2: Int = 0, val y2: Int = 0, val durationMs: Long = 70, val touch: String = "", val leadMs: Long = 0)
enum class PauseUnit { OFF, SECONDS, MINUTES }

/** Pause between repetitions. Seconds are limited to 1..60, minutes have no practical limit. */
data class Pause(val unit: PauseUnit = PauseUnit.OFF, val value: Long = 1) {
    fun normalized() = copy(value = value.coerceIn(1, if (unit == PauseUnit.SECONDS) 60L else 999_999_999L))
    fun millis(): Long = when (unit) {
        PauseUnit.OFF -> 0
        PauseUnit.SECONDS -> normalized().value * 1_000
        PauseUnit.MINUTES -> normalized().value * 60_000
    }
    fun label() = when (unit) { PauseUnit.OFF -> "tanpa jeda"; PauseUnit.SECONDS -> "jeda $value dtk"; PauseUnit.MINUTES -> "jeda $value mnt" }
}

data class Macro(val name: String, val steps: List<MacroStep>, val repeatCount: Int = 1, val pause: Pause = Pause(), val id: Long = 0)

object MacroCodec {
    fun encode(macro: Macro): String = JSONObject().apply {
        put("format", "crossmacro-android")
        put("version", 1)
        put("name", macro.name)
        put("repeat", macro.repeatCount)
        put("id", macro.id)
        put("pauseUnit", macro.pause.unit.name)
        put("pauseValue", macro.pause.value)
        put("steps", JSONArray().apply { macro.steps.forEach { s -> put(JSONObject().apply {
            put("type", s.type.name); put("x", s.x); put("y", s.y); put("value", s.value); put("keyCode", s.keyCode); put("delayMs", s.delayMs); put("x2", s.x2); put("y2", s.y2); put("durationMs", s.durationMs); if (s.touch.isNotEmpty()) put("touch", s.touch); if (s.leadMs > 0) put("leadMs", s.leadMs)
        }) } })
    }.toString(2)

    fun decode(raw: String): Macro {
        val obj = JSONObject(raw)
        val array = obj.getJSONArray("steps")
        val steps = (0 until array.length()).map { i -> array.getJSONObject(i).let { s ->
            MacroStep(StepType.valueOf(s.getString("type")), s.optInt("x"), s.optInt("y"), s.optString("value"), s.optInt("keyCode"), s.optLong("delayMs", 250), s.optInt("x2"), s.optInt("y2"), s.optLong("durationMs", 70), s.optString("touch"), s.optLong("leadMs", 0))
        } }
        val unit = PauseUnit.values().firstOrNull { it.name == obj.optString("pauseUnit") } ?: PauseUnit.OFF
        return Macro(obj.optString("name", "Imported macro"), steps, obj.optInt("repeat", 1).coerceIn(1, 1000),
            Pause(unit, obj.optLong("pauseValue", 1)).normalized(), obj.optLong("id", 0))
    }
}
