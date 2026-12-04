package dev.crossmacro.android.data

import org.json.JSONArray
import org.json.JSONObject

enum class StepType { TAP, MULTI_TAP, TEXT, KEY, WAIT }

data class TouchPoint(val x: Int, val y: Int)

data class MacroStep(
    val type: StepType,
    val x: Int = 0,
    val y: Int = 0,
    val value: String = "",
    val keyCode: Int = 0,
    val delayMs: Long = 250,
    val touches: List<TouchPoint> = emptyList(),
    val gestureDurationMs: Long = 70
)

data class Macro(val name: String, val steps: List<MacroStep>, val repeatCount: Int = 1)

object MacroCodec {
    fun encode(macro: Macro): String = JSONObject().apply {
        put("format", "crossmacro-android")
        put("version", 2)
        put("name", macro.name)
        put("repeat", macro.repeatCount)
        put("steps", JSONArray().apply {
            macro.steps.forEach { step ->
                put(JSONObject().apply {
                    put("type", step.type.name)
                    put("x", step.x)
                    put("y", step.y)
                    put("value", step.value)
                    put("keyCode", step.keyCode)
                    put("delayMs", step.delayMs)
                    put("gestureDurationMs", step.gestureDurationMs)
                    if (step.touches.isNotEmpty()) {
                        put("touches", JSONArray().apply {
                            step.touches.forEach { point ->
                                put(JSONObject().apply {
                                    put("x", point.x)
                                    put("y", point.y)
                                })
                            }
                        })
                    }
                })
            }
        })
    }.toString(2)

    fun decode(raw: String): Macro {
        val obj = JSONObject(raw)
        val array = obj.getJSONArray("steps")
        val steps = (0 until array.length()).map { index ->
            val step = array.getJSONObject(index)
            val touchesJson = step.optJSONArray("touches")
            val touches = if (touchesJson == null) emptyList() else
                (0 until touchesJson.length()).map { pointIndex ->
                    touchesJson.getJSONObject(pointIndex).let { TouchPoint(it.getInt("x"), it.getInt("y")) }
                }
            MacroStep(
                type = StepType.valueOf(step.getString("type")),
                x = step.optInt("x"),
                y = step.optInt("y"),
                value = step.optString("value"),
                keyCode = step.optInt("keyCode"),
                delayMs = step.optLong("delayMs", 250),
                touches = touches,
                gestureDurationMs = step.optLong("gestureDurationMs", 70)
            )
        }
        return Macro(obj.optString("name", "Imported macro"), steps, obj.optInt("repeat", 1))
    }
}
