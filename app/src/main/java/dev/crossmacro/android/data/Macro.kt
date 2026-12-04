package dev.crossmacro.android.data

import org.json.JSONArray
import org.json.JSONObject

enum class StepType { TAP, TEXT, KEY, WAIT, SWIPE, NOTIFICATIONS }
data class MacroStep(val type: StepType, val x: Int = 0, val y: Int = 0, val value: String = "", val keyCode: Int = 0, val delayMs: Long = 250, val x2: Int = 0, val y2: Int = 0, val durationMs: Long = 70)
data class Macro(val name: String, val steps: List<MacroStep>, val repeatCount: Int = 1)

object MacroCodec {
    fun encode(macro: Macro): String = JSONObject().apply {
        put("format", "crossmacro-android")
        put("version", 1)
        put("name", macro.name)
        put("repeat", macro.repeatCount)
        put("steps", JSONArray().apply { macro.steps.forEach { s -> put(JSONObject().apply {
            put("type", s.type.name); put("x", s.x); put("y", s.y); put("value", s.value); put("keyCode", s.keyCode); put("delayMs", s.delayMs); put("x2", s.x2); put("y2", s.y2); put("durationMs", s.durationMs)
        }) } })
    }.toString(2)

    fun decode(raw: String): Macro {
        val obj = JSONObject(raw)
        val array = obj.getJSONArray("steps")
        val steps = (0 until array.length()).map { i -> array.getJSONObject(i).let { s ->
            MacroStep(StepType.valueOf(s.getString("type")), s.optInt("x"), s.optInt("y"), s.optString("value"), s.optInt("keyCode"), s.optLong("delayMs", 250), s.optInt("x2"), s.optInt("y2"), s.optLong("durationMs", 70))
        } }
        return Macro(obj.optString("name", "Imported macro"), steps, obj.optInt("repeat", 1))
    }
}
