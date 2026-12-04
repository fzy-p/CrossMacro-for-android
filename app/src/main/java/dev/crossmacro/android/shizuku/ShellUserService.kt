package dev.crossmacro.android.shizuku

import kotlin.system.exitProcess

/**
 * Shizuku UserService. Shizuku instantiates this class itself and uses it as the Binder,
 * so it must extend the AIDL Stub (not android.app.Service).
 * Narrow bridge: exposes only tap, text and key input, not arbitrary shell execution.
 */
class ShellUserService : IShellService.Stub() {
    override fun destroy() { exitProcess(0) }
    override fun tap(x: Int, y: Int): String = runInput(listOf("input", "tap", x.toString(), y.toString()))
    override fun text(value: String): String {
        val encoded = value.replace("%", "%25").replace(" ", "%s")
        return runInput(listOf("input", "text", encoded))
    }
    override fun keyEvent(keyCode: Int): String = runInput(listOf("input", "keyevent", keyCode.toString()))
    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): String =
        runInput(listOf("input", "swipe", "$x1", "$y1", "$x2", "$y2", "$durationMs"))
    override fun expandNotifications(): String = runInput(listOf("cmd", "statusbar", "expand-notifications"))
    private fun runInput(command: List<String>): String {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        return "exit=$exit\n$output"
    }
}
