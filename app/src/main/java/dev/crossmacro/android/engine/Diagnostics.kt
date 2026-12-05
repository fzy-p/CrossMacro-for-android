package dev.crossmacro.android.engine

import android.content.Context
import android.os.Build
import java.io.File

/** Keeps details of the last recording and playback so a position problem can be examined. */
object Diagnostics {
    private const val RECORD = "diagnostic_record.txt"
    private const val PLAY = "diagnostic_play.txt"

    fun saveRecording(context: Context, text: String) {
        runCatching {
            File(context.filesDir, PLAY).delete()
            File(context.filesDir, RECORD).writeText(text)
        }
    }

    fun savePlayback(context: Context, text: String) {
        runCatching { File(context.filesDir, PLAY).writeText(text) }
    }

    fun report(context: Context): String {
        fun read(name: String) = runCatching { File(context.filesDir, name).readText() }.getOrDefault("(belum ada)")
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        return "CrossMacro $version - log diagnostik\n" +
            "HP: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n" +
            "\n===== REKAMAN TERAKHIR =====\n${read(RECORD)}\n\n===== PEMUTARAN TERAKHIR =====\n${read(PLAY)}\n"
    }
}
