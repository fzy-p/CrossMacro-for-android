package dev.crossmacro.android.shizuku

import android.os.ParcelFileDescriptor
import java.io.DataOutputStream
import java.io.DataInputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

internal class TouchSession {
    private var process: Process? = null
    private var pid = 0
    private var reader: Thread? = null
    @Volatile private var failure: Throwable? = null
    @Volatile private var stopping = false
    private val cancellation = AtomicLong()

    @Synchronized fun start(fd: ParcelFileDescriptor, w: Int, h: Int, rotation: Int, stopBounds: IntArray) {
        val output = DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(fd).buffered())
        try {
            check(reader == null)
            val probe = ProcessBuilder("/system/bin/getevent", "-lp").redirectErrorStream(true).start()
            val listing = probe.inputStream.bufferedReader().use { it.readText() }
            probe.waitFor()
            val devices = TouchTrace.devices(listing)
            check(devices.size == 1) { "Shizuku harus bisa membaca tepat satu layar sentuh multitouch" }
            val device = devices.entries.single()
            val trace = TouchTrace(device.value)
            trace.setStopArea(w, h, rotation, stopBounds)
            val proc = ProcessBuilder("/system/bin/sh", "-c",
                "echo \$\$; exec /system/bin/getevent -t \"\$1\"", "getevent", device.key).redirectErrorStream(true).start()
            val events = proc.inputStream.bufferedReader()
            pid = events.readLine()?.toIntOrNull() ?: run { proc.destroy(); error("Gagal memulai getevent") }
            process = proc
            stopping = false
            failure = null
            reader = thread(name = "CrossMacro-touch") {
                try {
                    output.use { stream ->
                        stream.writeInt(TouchTrace.MAGIC)
                        stream.writeInt(w); stream.writeInt(h); stream.writeInt(rotation)
                        events.useLines { lines ->
                            lines.forEach { trace.accept(it, stream) }
                        }
                        check(stopping) { "Pembacaan layar sentuh terputus" }
                        check(trace.started && trace.complete) { "Lepaskan semua jari sebelum selesai merekam" }
                        stream.writeInt(-1)
                    }
                } catch (e: Exception) { failure = e }
                finally { proc.destroy() }
            }
        } catch (e: Exception) { output.close(); throw e }
    }

    @Synchronized fun finish() {
        val worker = checkNotNull(reader) { "Perekam belum aktif" }
        stopping = true
        if (process?.isAlive == true) runCatching {
            android.system.Os.kill(pid, android.system.OsConstants.SIGTERM)
        }
        worker.join(2000)
        check(!worker.isAlive) { "Perekam belum berhenti" }
        process = null
        reader = null
        failure?.let { throw IllegalStateException(it.message, it) }
    }

    fun cancel(token: Long) { cancellation.set(token) }

    fun play(fd: ParcelFileDescriptor, w: Int, h: Int, rotation: Int, token: Long,
             report: ParcelFileDescriptor?, round: Int) {
        report?.let { ParcelFileDescriptor.AutoCloseOutputStream(it).bufferedWriter(Charsets.UTF_8, 65536) }.use { csv ->
            if (round == 1) csv?.write("round,action,slot,fingers,target_ms,sent_ms,late_ms,inject_us,accepted\n")
            DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(fd).buffered()).use { stream ->
                check(stream.readInt() == TouchTrace.MAGIC && stream.readInt() == w &&
                    stream.readInt() == h && stream.readInt() == rotation) { "Samakan ukuran dan orientasi layar dengan rekaman" }
                TouchPlayer(w, h, rotation, csv, round).play(stream) { cancellation.get() == token }
            }
        }
    }
}
