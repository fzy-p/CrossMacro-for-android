package dev.crossmacro.android.engine

import android.content.Context
import dev.crossmacro.android.data.Macro
import dev.crossmacro.android.data.MacroCodec
import org.json.JSONArray

object MacroStore {
    private const val PREFS = "crossmacro_store"
    private const val LIST = "macro_list"
    private const val OLD_SINGLE = "macro_json"

    fun load(context: Context): List<Macro> {
        val prefs = context.getSharedPreferences(PREFS, 0)
        val raw = prefs.getString(LIST, null)
        if (raw != null) return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map { MacroCodec.decode(array.getString(it)) }
        }.getOrDefault(emptyList())
        // Migrate the single macro saved by older versions.
        val old = runCatching { prefs.getString(OLD_SINGLE, null)?.let(MacroCodec::decode) }.getOrNull()
        return listOfNotNull(old?.copy(id = System.currentTimeMillis()))
    }

    fun save(context: Context, macros: List<Macro>) {
        val array = JSONArray().apply { macros.forEach { put(MacroCodec.encode(it)) } }
        context.getSharedPreferences(PREFS, 0).edit().putString(LIST, array.toString()).apply()
    }

    fun popupEnabled(context: Context) = context.getSharedPreferences(PREFS, 0).getBoolean("popup", true)
    fun setPopupEnabled(context: Context, enabled: Boolean) = context.getSharedPreferences(PREFS, 0).edit().putBoolean("popup", enabled).apply()
}
