package dev.crossmacro.android.shizuku

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Narrow Shizuku bridge: exposes only tap and text input, not arbitrary shell execution. */
class ShellUserService : Service() {
    private val binder = object : IShellService.Stub() {
        override fun tap(x: Int, y: Int): String = runInput(listOf("input", "tap", x.toString(), y.toString()))
        override fun text(value: String): String {
            val encoded = value.replace("%", "%25").replace(" ", "%s")
            return runInput(listOf("input", "text", encoded))
        }
        override fun keyEvent(keyCode: Int): String = runInput(listOf("input", "keyevent", keyCode.toString()))
        private fun runInput(command: List<String>): String {
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exit = process.waitFor()
            return "exit=$exit\n$output"
        }
    }
    override fun onBind(intent: Intent?): IBinder = binder
}
