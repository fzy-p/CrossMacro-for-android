package dev.crossmacro.android.service

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

internal data class PopupMacro(val file: String = "", val name: String = "Macro saya",
    val start: Long = 0, val gap: Long = 0, val count: Int = 1) {
    fun encode() = JSONObject().put("file", file).put("name", name).put("start", start)
        .put("gap", gap).put("count", count).toString()

    companion object {
        fun decode(raw: String) = JSONObject(raw).run {
            PopupMacro(getString("file"), getString("name"), getLong("start"), getLong("gap"), getInt("count"))
        }
    }
}

internal class PopupStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("floating-macros", Context.MODE_PRIVATE)
    private fun initial(): PopupMacro {
        val legacy = File(context.filesDir, "alight.touch")
        val old = context.getSharedPreferences("alight-timing", Context.MODE_PRIVATE)
        fun ms(key: String) = old.getString(key, null)?.replace(',', '.')?.toBigDecimalOrNull()
            ?.movePointRight(3)?.toLong()?.coerceIn(0L, 3600000L) ?: 0L
        return PopupMacro(if (legacy.exists()) legacy.name else "", start = ms("start"), gap = ms("pause"),
            count = old.getInt("count", 1).coerceIn(1, 1000))
    }
    private fun read(key: String) = prefs.getString(key, null)?.let(PopupMacro::decode)
    val saved get() = read("saved") ?: initial()
    val draft get() = read("draft") ?: saved
    val dirty get() = draft != saved
    var warn: Boolean
        get() = prefs.getBoolean("warn", true)
        set(value) { prefs.edit().putBoolean("warn", value).apply() }

    fun update(macro: PopupMacro, save: Boolean = false) {
        val before = listOf(draft.file, saved.file)
        val edit = prefs.edit().putString("draft", macro.encode())
        if (save) edit.putString("saved", macro.encode())
        else if (!prefs.contains("saved")) edit.putString("saved", saved.encode())
        check(edit.commit()) { "Penyimpanan gagal" }
        for (old in before.distinct()) if (old.startsWith("touch-") && old != draft.file && old != saved.file)
            File(context.filesDir, old).delete()
    }

    fun log(message: String) {
        val entries = JSONArray(prefs.getString("log", "[]"))
        while (entries.length() >= 80) entries.remove(0)
        entries.put(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) + "  " + message)
        prefs.edit().putString("log", entries.toString()).apply()
    }
    fun history(): String = JSONArray(prefs.getString("log", "[]")).run {
        (length() - 1 downTo 0).joinToString("\n") { getString(it) }.ifEmpty { "Belum ada aktivitas" }
    }
}
