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
    private fun runInput(command: List<String>): String {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        return "exit=$exit\n$output"
    }
}
