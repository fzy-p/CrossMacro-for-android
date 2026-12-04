package dev.crossmacro.android.engine

import android.content.Context
import dev.crossmacro.android.data.Macro
import dev.crossmacro.android.data.MacroCodec

object MacroStore {
    private const val PREFS = "crossmacro_store"
    private const val KEY = "macro_json"
    fun save(context: Context, macro: Macro) = context.getSharedPreferences(PREFS, 0).edit().putString(KEY, MacroCodec.encode(macro)).apply()
    fun load(context: Context): Macro? = runCatching {
        context.getSharedPreferences(PREFS, 0).getString(KEY, null)?.let(MacroCodec::decode)
    }.getOrNull()
}
