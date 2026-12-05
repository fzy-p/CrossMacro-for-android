package dev.crossmacro.android.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.Shizuku.UserServiceArgs

object ShizukuBridge {
    private const val REQUEST_CODE = 7104
    @Volatile private var remote: IShellService? = null
    @Volatile private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = IShellService.Stub.asInterface(service)
        }
        override fun onServiceDisconnected(name: ComponentName?) { remote = null; bound = false }
    }

    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    fun hasPermission(): Boolean = isAvailable() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun requestPermission() {
        if (isAvailable() && !hasPermission()) Shizuku.requestPermission(REQUEST_CODE)
    }
    fun bind(context: Context) {
        if (!hasPermission() || bound) return
        val args = UserServiceArgs(ComponentName(context, ShellUserService::class.java))
            .daemon(false)
            .processNameSuffix("crossmacro")
            .debuggable(false)
            .version(6)
        Shizuku.bindUserService(args, connection)
        bound = true
    }
    suspend fun tap(context: Context, x: Int, y: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).tap(x, y).also { check(it.startsWith("exit=0")) { it } } }
    }
    suspend fun text(context: Context, value: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).text(value).also { check(it.startsWith("exit=0")) { it } } }
    }
    suspend fun keyEvent(context: Context, keyCode: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).keyEvent(keyCode).also { check(it.startsWith("exit=0")) { it } } }
    }
    suspend fun swipe(context: Context, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Result<String> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).swipe(x1, y1, x2, y2, durationMs).also { check(it.startsWith("exit=0")) { it } } }
    }
    suspend fun expandNotifications(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).expandNotifications().also { check(it.startsWith("exit=0")) { it } } }
    }
    suspend fun startCapture(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { requireRemote(context).startCapture().let { check(it.isEmpty()) { it } } }
    }
    /** [data] holds the finger paths; [report] the raw touchscreen details for diagnostics. */
    class CaptureResult(val data: String, val report: String)

    suspend fun stopCapture(context: Context): Result<CaptureResult> = withContext(Dispatchers.IO) {
        runCatching {
            val service = requireRemote(context)
            val length = service.stopCapture()
            val data = buildString { while (this.length < length) append(service.readCapture(this.length)) }
            CaptureResult(data, service.captureReport())
        }
    }
    /** Blocks until the gesture ends; cancelling the coroutine stops it. */
    suspend fun playGesture(context: Context, touch: String): Result<String> {
        val service = runCatching { requireRemote(context) }.getOrElse { return Result.failure(it) }
        return coroutineScope {
            val call = async(Dispatchers.IO) {
                runCatching {
                    service.clearGesture()
                    touch.chunked(100_000).forEach(service::appendGesture)
                    val error = service.playGesture()
                    val report = service.playReport()
                    check(error.isEmpty()) { "$error ($report)" }
                    report
                }
            }
            try { call.await() } catch (e: CancellationException) { runCatching { service.cancelGesture() }; throw e }
        }
    }
    private suspend fun requireRemote(context: Context): IShellService {
        check(hasPermission()) { "Shizuku belum diberi izin" }
        bind(context)
        for (attempt in 0 until 50) {
            val current = remote
            if (current != null) return current
            delay(100)
        }
        error("Shizuku UserService belum siap. Periksa status Shizuku lalu coba lagi.")
    }
}
