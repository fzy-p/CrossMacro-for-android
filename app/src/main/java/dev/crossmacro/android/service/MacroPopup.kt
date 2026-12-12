package dev.crossmacro.android.service

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.InputType
import android.view.*
import android.widget.*
import dev.crossmacro.android.shizuku.ShizukuBridge
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID
import kotlin.math.abs

internal class MacroPopup(private val host: MacroAccessibilityService) {
    private val wm = requireNotNull(host.getSystemService(WindowManager::class.java))
    private val debugPrefs = host.getSharedPreferences("debug", 0)
    private val report = File(host.filesDir, "debug.csv")
    private val store = PopupStore(host)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val params = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT; y = dp(90) }
    private var view: View? = null
    private lateinit var body: LinearLayout
    private enum class Phase { IDLE, STARTING, RECORDING, FINISHING, PLAYING }
    private var phase = Phase.IDLE
    private var work: Job? = null
    private var ticker: Job? = null
    private var pending: File? = null
    private var token = 0L
    private var closed = false
    private var stopRequested = false
    private fun dp(n: Int) = (host.resources.displayMetrics.density * n + .5f).toInt()
    private fun dimensions(): List<Int> {
        val display = wm.defaultDisplay
        val p = Point().also { display.getRealSize(it) }
        return listOf(p.x, p.y, display.rotation)
    }
    private fun remove() { view?.let { runCatching { wm.removeViewImmediate(it) } }; view = null }
    fun show() { if (view == null && !closed) bubble() }

    private fun render(title: String, panel: Boolean = true, editable: Boolean = false,
                       tap: (() -> Unit)? = null, content: () -> Unit = {}) {
        if (closed) return
        remove()
        body = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.rgb(19, 25, 38)); cornerRadius = dp(if (panel) 14 else 26).toFloat()
            }
        }
        val grip = label(title).apply { gravity = Gravity.CENTER; minHeight = dp(42); setTextColor(Color.rgb(117, 231, 212)); minWidth = dp(32) }
        if (tap != null) grip.setOnClickListener { tap() }
        if (phase == Phase.IDLE) grip.setOnTouchListener(object : View.OnTouchListener {
            var x = 0f; var y = 0f; var left = 0; var top = 0; var dragging = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; left = params.x; top = params.y; dragging = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - x; val dy = e.rawY - y
                        if (abs(dx) + abs(dy) > dp(5)) dragging = true
                        if (dragging) {
                            params.x = left + dx.toInt(); params.y = top + dy.toInt()
                            val root = view ?: return true
                            clamp(root.width, root.height); wm.updateViewLayout(root, params)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!dragging) v.performClick()
                }
                return true
            }
        })
        content()
        val root = ScrollView(host).apply { addView(body); isFillViewport = false }
        view = root
        val dm = host.resources.displayMetrics
        params.width = when {
            panel -> minOf(dp(300), dm.widthPixels)
            phase == Phase.STARTING || phase == Phase.RECORDING -> minOf(dp(180), dm.widthPixels)
            else -> -2
        }
        val maxHeight = (dm.heightPixels * .7).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(if (params.width > 0) params.width else dm.widthPixels,
            if (params.width > 0) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        params.height = minOf(root.measuredHeight, maxHeight)
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if (editable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        clamp(root.measuredWidth, params.height)
        wm.addView(root, params)
    }
    private fun clamp(w: Int, h: Int) {
        val dm = host.resources.displayMetrics
        params.x = params.x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
    }
    private fun label(s: String) = TextView(host).apply {
        text = s; textSize = 15f; setTextColor(Color.LTGRAY); body.addView(this)
    }
    private fun button(s: String, f: () -> Unit) = Button(host).apply {
        text = s; isAllCaps = false; textSize = 14f
        setTextColor(Color.WHITE)
        backgroundTintList = android.content.res.ColorStateList.valueOf(when (s) {
            "●  Rekam" -> Color.rgb(163, 50, 73)
            "▶  Putar" -> Color.rgb(0, 105, 98)
            else -> Color.rgb(46, 57, 78)
        })
        body.addView(this); setOnClickListener { f() }
    }
    private fun pair(first: Button, second: Button) {
        val row = LinearLayout(host)
        for (item in listOf(first, second)) {
            body.removeView(item)
            row.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(row)
    }
    private fun notice(s: String) { Toast.makeText(host, s, Toast.LENGTH_LONG).show() }
    private fun bubble() = render("●", panel = false, tap = { menu() })
    private fun menu() {
        render("CrossMacro   ▾", tap = { bubble() }) {
            val m = store.draft
            label(m.name + if (store.dirty) "  •  belum disimpan" else "")
            label("Mulai ${seconds(m.start)} d   ·   Jeda ${seconds(m.gap)} d   ·   ${m.count}×")
            pair(button("●  Rekam") { record() }, button("▶  Putar") { requestPlay() }.apply {
                isEnabled = m.file.isNotEmpty()
                if (!isEnabled) alpha = .45f
            })
            pair(button("Edit") { editor() }, button("Simpan") { save(store.draft) }.apply { isEnabled = store.dirty })
            pair(button("Log") { render("Log") { button("Kembali") { menu() }; label(store.history()) } },
                button("Debug") { debugMenu() })
            if (store.dirty && store.saved.file.isNotEmpty()) button("Pulihkan versi tersimpan") {
                render("Pulihkan versi tersimpan?") {
                    label("Perubahan pada draf akan dibuang.")
                    button("Pulihkan") { save(store.saved) }
                    button("Batal") { menu() }
                }
            }
            pair(button("Pengaturan") { settings() }, button("Tutup") { remove() })
        }
    }
    private fun debugMenu() = render("Debug pemutaran") {
        body.addView(CheckBox(host).apply {
            text = "Catat waktu sentuhan"; setTextColor(Color.WHITE)
            isChecked = debugPrefs.getBoolean("enabled", false)
            setOnCheckedChangeListener { _, enabled -> debugPrefs.edit().putBoolean("enabled", enabled).apply() }
        })
        label("Putar macro dari popup. Setiap sesi debug mengganti laporan sebelumnya.")
        label(debugPrefs.getString("summary", null) ?: "Belum ada laporan")
        button("Ekspor CSV") {
            bubble()
            host.startActivity(android.content.Intent(host, dev.crossmacro.android.DebugExportActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isEnabled = report.length() > 0
        button("Kembali") { menu() }
    }
    private suspend fun summarize(file: File) {
        val summary = withContext(Dispatchers.IO) {
            var events = 0
            var peak = 0L
            var contacts = 0
            file.useLines { rows ->
                rows.drop(1).forEach { row ->
                    val fields = row.split(',')
                    if (fields.size == 9) {
                        events++
                        if (fields[1].endsWith("DOWN")) contacts++
                        peak = maxOf(peak, fields[6].toLong())
                    }
                }
            }
            check(events > 0 && file.renameTo(report)) { "Laporan debug kosong" }
            "$contacts sentuhan • $events event\nTerlambat maksimum $peak ms"
        }
        debugPrefs.edit().putString("summary", summary).apply()
        store.log(summary)
    }
    private fun settings() = render("Pengaturan") {
        val box = CheckBox(host).apply {
            text = "Ingatkan jika perubahan belum disimpan"; setTextColor(Color.WHITE)
            isChecked = store.warn; setOnCheckedChangeListener { _, on -> store.warn = on }
        }
        body.addView(box)
        button("Kembali") { menu() }
    }
    private fun input(title: String, value: String, type: Int): EditText {
        label(title)
        return EditText(host).apply {
            inputType = type; setSingleLine(); setTextColor(Color.WHITE); setText(value); body.addView(this)
        }
    }
    private fun seconds(ms: Long) = java.math.BigDecimal.valueOf(ms, 3).stripTrailingZeros().toPlainString().replace('.', ',')
    private fun parseSeconds(field: EditText): Long {
        val n = field.text.toString().trim().replace(',', '.').toBigDecimalOrNull()
        require(n != null && n.signum() >= 0 && n <= 3600.toBigDecimal()) { "Masukkan jeda 0–3600 detik" }
        return n.movePointRight(3).longValueExact()
    }
    private fun editor() = render("Edit macro", editable = true) {
        val m = store.draft
        val name = input("Nama", m.name, InputType.TYPE_CLASS_TEXT)
        val decimal = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val start = input("Jeda awal (detik)", seconds(m.start), decimal)
        val gap = input("Jeda antarulangan (detik)", seconds(m.gap), decimal)
        val count = input("Jumlah putaran", m.count.toString(), InputType.TYPE_CLASS_NUMBER)
        fun applyEdit(saveNow: Boolean) {
            runCatching {
                val n = count.text.toString().toIntOrNull()
                require(n != null && n in 1..1000) { "Jumlah putaran harus 1–1000" }
                val changed = m.copy(name = name.text.toString().trim().ifEmpty { "Macro saya" },
                    start = parseSeconds(start), gap = parseSeconds(gap), count = n)
                store.update(changed, saveNow)
                store.log(if (saveNow) "Macro disimpan" else "Edit diterapkan ke draf")
                menu()
            }.onFailure { notice(it.message ?: "Periksa angka yang dimasukkan") }
        }
        button("Terapkan ke draf") { applyEdit(false) }
        button("Simpan") { applyEdit(true) }
        button("Batal") { menu() }
    }
    private fun save(m: PopupMacro) {
        runCatching { store.update(m, true); store.log("Macro disimpan"); menu() }.onFailure { notice("Gagal menyimpan") }
    }
    private fun requestPlay() {
        if (!store.dirty || !store.warn) { play(); return }
        render("perubahan tadi belum disimpan") {
            label("Jalankan draf ini tanpa menyimpan?")
            val skip = CheckBox(host).apply { text = "Abaikan"; setTextColor(Color.WHITE); body.addView(this) }
            button("Ya") { if (skip.isChecked) store.warn = false; play() }
            button("Tidak") { if (skip.isChecked) store.warn = false; menu() }
        }
    }

    private fun ready(): Boolean {
        if (ShizukuBridge.hasPermission()) return true
        notice("Hubungkan Shizuku melalui pengaturan CrossMacro dahulu")
        return false
    }

    private fun done(message: String) {
        ticker?.cancel(); ticker = null
        phase = Phase.IDLE; store.log(message)
        if (!closed) { notice(message); menu() }
    }

    private fun record() {
        if (phase != Phase.IDLE || !ready()) return
        val file = File(host.filesDir, "touch-" + UUID.randomUUID())
        pending = file
        phase = Phase.STARTING
        stopRequested = false
        render("Menyiapkan · Stop", panel = false, tap = { stop() })
        val (w,h,r) = dimensions()
        work = scope.launch {
            try {
                val root = checkNotNull(view)
                while (!root.isLaidOut && !closed && !stopRequested) delay(8)
                check(!closed && !stopRequested) { "Rekaman dibatalkan" }
                val pos = IntArray(2).also { root.getLocationOnScreen(it) }
                val bounds = intArrayOf(pos[0], pos[1], pos[0] + root.width, pos[1] + root.height)
                ShizukuBridge.touch(host) { remote ->
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY).use {
                        remote.startTouch(it, w, h, r, bounds)
                    }
                }
                phase = Phase.RECORDING
                if (closed || stopRequested) { finishRecord(); return@launch }
                store.log("Mulai merekam")
                val started = SystemClock.elapsedRealtime()
                val clock = body.getChildAt(0) as TextView
                ticker = scope.launch {
                    while (isActive) {
                        val t = (SystemClock.elapsedRealtime() - started) / 1000
                        clock.text = "● %02d:%02d · Stop".format(t / 60, t % 60)
                        delay(250)
                    }
                }
            } catch (e: Exception) { file.delete(); done(e.message ?: "Gagal merekam") }
        }
    }
    private fun finishRecord() {
        if (phase != Phase.RECORDING) return
        phase = Phase.FINISHING; ticker?.cancel()
        val file = checkNotNull(pending)
        work = scope.launch {
            try {
                ShizukuBridge.touch(host) { it.finishTouch() }
                check(!closed) { "Rekaman dibatalkan" }
                store.update(store.draft.copy(file = file.name))
                done("Rekaman selesai • draf belum disimpan")
            } catch (e: Exception) { file.delete(); done(e.message ?: "Gagal menyelesaikan rekaman") }
        }
    }
    private fun play() {
        if (phase != Phase.IDLE || !ready()) return
        val m = store.draft
        val file = File(host.filesDir, m.file)
        if (!file.isFile) { notice("Rekam gerakan dahulu"); menu(); return }
        phase = Phase.PLAYING
        val id = UUID.randomUUID().leastSignificantBits
        token = id
        val debug = debugPrefs.getBoolean("enabled", false)
        val pendingReport = File(host.filesDir, "pending.csv")
        val (w,h,r) = dimensions()
        work = scope.launch {
            try {
                if (debug) pendingReport.delete()
                store.log("Mulai putar • ${m.count} kali")
                waitFor(m.start, "Mulai")
                repeat(m.count) { i ->
                    if (i > 0) waitFor(m.gap, "Ulang")
                    playbackIndicator(file, "▶ ${i+1}/${m.count} · Stop", w, h, r)
                    ShizukuBridge.touch(host) { remote ->
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                            val output = if (debug) ParcelFileDescriptor.open(pendingReport,
                                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or
                                    (if (i == 0) ParcelFileDescriptor.MODE_TRUNCATE else ParcelFileDescriptor.MODE_APPEND)) else null
                            output.use { csv -> remote.playTouch(it, w, h, r, id, csv, i + 1) }
                        }
                    }
                }
                if (debug) summarize(pendingReport)
                done("Pemutaran selesai")
            } catch (e: Exception) {
                if (debug && pendingReport.exists()) withContext(NonCancellable) {
                    runCatching { summarize(pendingReport) }
                }
                done(if (e is CancellationException) "Pemutaran dihentikan" else e.message ?: "Pemutaran gagal")
            }
        }
    }

    private suspend fun playbackIndicator(file: File, title: String, w: Int, h: Int, rotation: Int) {
        render(title, panel = false, tap = { stop() })
        val root = checkNotNull(view)
        // Measure the real overlay location including system-bar insets.
        while (!root.isLaidOut) delay(8)
        val origin = IntArray(2).also { root.getLocationOnScreen(it) }
        val hit = android.graphics.Rect(origin[0] - dp(8), origin[1] - dp(8),
            origin[0] + root.width + dp(8), origin[1] + root.height + dp(8))
        val overlaps = withContext(Dispatchers.IO) {
            java.io.DataInputStream(file.inputStream().buffered()).use { input ->
                input.readInt()
                check(input.readInt() == w && input.readInt() == h && input.readInt() == rotation) {
                    "Samakan ukuran dan orientasi layar dengan rekaman"
                }
                var overlap = false
                while (!overlap && input.readInt() != -1) {
                    repeat(input.readUnsignedByte()) {
                        input.readUnsignedByte(); input.readInt()
                        val x = input.readFloat(); val y = input.readFloat()
                        val (u,v) = when (rotation) {
                            1 -> y to 1f - x
                            2 -> 1f - x to 1f - y
                            3 -> 1f - y to x
                            else -> x to y
                        }
                        if (hit.contains((u * (w - 1)).toInt(), (v * (h - 1)).toInt())) overlap = true
                    }
                }
                overlap
            }
        }
        if (overlaps) {
            error("Geser popup ke area kosong agar tombol Stop tidak menutupi sentuhan")
        }
    }
    private suspend fun waitFor(ms: Long, verb: String) {
        if (ms == 0L) return
        val until = SystemClock.elapsedRealtime() + ms
        render(verb, panel = false, tap = { stop() })
        val clock = body.getChildAt(0) as TextView
        while (true) {
            val left = until - SystemClock.elapsedRealtime()
            if (left <= 0) return
            clock.text = "$verb ${seconds(((left + 99) / 100) * 100)} d · Stop"
            delay(minOf(left, 100))
        }
    }
    private fun stop(): Boolean {
        when (phase) {
            Phase.IDLE -> return false
            Phase.STARTING -> stopRequested = true
            Phase.RECORDING -> finishRecord()
            Phase.PLAYING -> { ShizukuBridge.cancelTouch(token); work?.cancel() }
            Phase.FINISHING -> Unit
        }
        return true
    }
    fun close() {
        closed = true; remove(); ticker?.cancel()
        stop()
    }
}
