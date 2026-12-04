package dev.crossmacro.android.service

import android.graphics.Color
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import dev.crossmacro.android.data.Pause
import dev.crossmacro.android.data.PauseUnit
import dev.crossmacro.android.engine.Controller

/** Floating panel built with plain views to stay light. */
fun buildPopup(service: MacroAccessibilityService, close: () -> Unit, rebuild: () -> Unit): View {
    val dp = service.resources.displayMetrics.density
    fun px(value: Int) = (value * dp).toInt()
    fun column() = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
    fun text(value: String) = TextView(service).apply { text = value; setTextColor(Color.WHITE); setPadding(0, px(6), 0, px(2)) }
    fun LinearLayout.button(label: String, enabled: Boolean = true, action: () -> Unit) {
        addView(Button(service).apply { text = label; isAllCaps = false; isEnabled = enabled; setOnClickListener { action() } },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }
    fun number(value: Long, max: Long, onChange: (Long) -> Unit) = EditText(service).apply {
        setText(value.toString()); inputType = InputType.TYPE_CLASS_NUMBER; setTextColor(Color.WHITE)
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI; minWidth = px(90)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val typed = s?.toString()?.take(10)?.toLongOrNull() ?: return
                if (typed > max) { s.replace(0, s.length, max.toString()); return }
                onChange(typed)
            }
        })
    }

    val content = column().apply { setPadding(px(12), px(8), px(12), px(8)) }
    content.addView(text("CrossMacro • ${Controller.name} (${Controller.steps.size} langkah)"))
    content.addView(row().apply {
        button("● Rekam") { close(); Controller.startRecording() }
        button("▶ Putar", Controller.steps.isNotEmpty()) { close(); Controller.play(service, 150) }
        button("Simpan", Controller.steps.isNotEmpty()) { Controller.save(service); rebuild() }
    })

    content.addView(text("Pengulangan (1–1000)"))
    content.addView(number(Controller.repeatCount.toLong(), 1000) { Controller.updateSettings(service, newRepeat = it.toInt()) })

    content.addView(text("Jeda antar pengulangan: ${Controller.pause.label()}"))
    content.addView(row().apply {
        listOf(PauseUnit.OFF to "Mati", PauseUnit.SECONDS to "Detik", PauseUnit.MINUTES to "Menit").forEach { (unit, label) ->
            button(if (Controller.pause.unit == unit) "✓ $label" else label) {
                Controller.updateSettings(service, newPause = Pause(unit, Controller.pause.value)); rebuild()
            }
        }
    })
    if (Controller.pause.unit != PauseUnit.OFF) {
        content.addView(text(if (Controller.pause.unit == PauseUnit.SECONDS) "Detik (1–60)" else "Menit (1 ke atas)"))
        content.addView(number(Controller.pause.value, if (Controller.pause.unit == PauseUnit.SECONDS) 60 else 999_999_999) { Controller.updateSettings(service, newPause = Controller.pause.copy(value = it)) })
    }

    content.addView(text(if (Controller.saved.isEmpty()) "Belum ada macro tersimpan" else "Hasil simpan (ketuk untuk memilih)"))
    Controller.saved.forEach { macro ->
        content.addView(Button(service).apply {
            text = (if (macro.id == Controller.selectedId) "✓ " else "") + macro.name
            isAllCaps = false
            setOnClickListener { Controller.select(macro); rebuild() }
        })
    }
    content.addView(row().apply { button("Tutup") { close() } })

    return ScrollView(service).apply { setBackgroundColor(Color.argb(240, 30, 32, 36)); addView(content) }
}
