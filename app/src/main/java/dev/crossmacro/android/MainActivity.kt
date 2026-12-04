package dev.crossmacro.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.crossmacro.android.data.*
import dev.crossmacro.android.engine.*
import dev.crossmacro.android.service.MacroAccessibilityService
import dev.crossmacro.android.shizuku.ShizukuBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { CrossMacroApp(resumeCount) } }
    override fun onResume() { super.onResume(); resumeCount++ }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CrossMacroApp(resumeCount: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(MacroStore.load(context)) }
    var steps by remember { mutableStateOf(Recorder.steps.ifEmpty { saved?.steps.orEmpty() }) }
    var status by remember { mutableStateOf("Siap") }
    var backend by remember { mutableStateOf("Otomatis") }
    var repeatCount by remember { mutableIntStateOf(saved?.repeatCount ?: 1) }
    var showSettings by remember { mutableStateOf(false) }
    var showMultiTouchDialog by remember { mutableStateOf(false) }
    var firstX by remember { mutableStateOf("") }
    var firstY by remember { mutableStateOf("") }
    var secondX by remember { mutableStateOf("") }
    var secondY by remember { mutableStateOf("") }
    var touchDuration by remember { mutableStateOf("250") }
    var macroName by remember { mutableStateOf(saved?.name ?: "Macro baru") }
    val serviceEnabled = remember { mutableStateOf(isAccessibilityEnabled(context)) }
    val shizukuReady = remember { mutableStateOf(ShizukuBridge.hasPermission()) }
    fun refreshStatus() {
        serviceEnabled.value = isAccessibilityEnabled(context)
        shizukuReady.value = ShizukuBridge.hasPermission()
        if (shizukuReady.value) runCatching { ShizukuBridge.bind(context) }
    }
    LaunchedEffect(resumeCount) { refreshStatus() }
    DisposableEffect(Unit) {
        val received = Shizuku.OnBinderReceivedListener { refreshStatus() }
        val dead = Shizuku.OnBinderDeadListener { refreshStatus() }
        val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshStatus() }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(MacroCodec.encode(Macro(macroName, steps, repeatCount))) } }
            .onSuccess { status = "Macro diekspor" }.onFailure { status = "Ekspor gagal: ${it.message}" }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { MacroCodec.decode(it.readText()) } ?: error("File tidak bisa dibaca") }
            .onSuccess { macro -> macroName = macro.name; steps = macro.steps; repeatCount = macro.repeatCount; status = "Macro berhasil diimpor" }
            .onFailure { status = "Impor gagal: ${it.message}" }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF8AB4F8), secondary = androidx.compose.ui.graphics.Color(0xFF80CBC4))) {
        Scaffold(topBar = { TopAppBar(title = { Column { Text("CrossMacro", fontWeight = FontWeight.Bold); Text("Android • v0.1.1", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }, actions = { IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Pengaturan") } }) }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.RadioButtonChecked, null, tint = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)); Text(if (recording) "Sedang merekam" else if (playing) "Macro berjalan" else "Perekam macro", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                            Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(modifier = Modifier.weight(1f), enabled = !playing, onClick = {
                                    if (!recording && MacroAccessibilityService.instance == null) { status = "Perekaman memerlukan Accessibility"; openAccessibilitySettings(context) }
                                    else if (!recording) { Recorder.start(); recording = true; status = "Rekam interaksi UI yang didukung" }
                                    else { Recorder.stop(); recording = false; steps = Recorder.steps; status = "Perekaman selesai: ${steps.size} langkah" }
                                }) { Icon(if (recording) Icons.Default.Stop else Icons.Default.FiberManualRecord, null); Spacer(Modifier.width(6.dp)); Text(if (recording) "Stop" else "Rekam") }
                                OutlinedButton(modifier = Modifier.weight(1f), enabled = !recording && !playing && steps.isNotEmpty(), onClick = {
                                    playing = true
                                    scope.launch {
                                        try {
                                            val active = MacroAccessibilityService.instance
                                            if (steps.any { it.type == StepType.MULTI_TAP } && active == null) {
                                                status = "Multi-touch memerlukan Accessibility Service aktif"
                                                playing = false
                                                openAccessibilitySettings(context)
                                                return@launch
                                            }
                                            if (backend == "Shizuku" && !ShizukuBridge.hasPermission()) { status = "Shizuku belum siap"; playing = false; handleShizuku(context); return@launch }
                                            if (backend != "Shizuku" && active == null && (backend == "Accessibility" || !ShizukuBridge.hasPermission())) { status = "Aktifkan Accessibility atau Shizuku"; playing = false; openAccessibilitySettings(context); return@launch }
                                            status = "Menjalankan macro…"
                                            kotlin.repeat(repeatCount) {
                                                for (step in steps) {
                                                    when (step.type) {
                                                        StepType.TAP -> {
                                                            val usedShizuku = backend == "Shizuku" || (backend == "Otomatis" && active == null)
                                                            if (usedShizuku) ShizukuBridge.tap(context, step.x, step.y).onFailure { status = it.message ?: "Shizuku gagal" }
                                                            else active?.tap(step.x, step.y)
                                                        }
                                                        StepType.MULTI_TAP -> {
                                                            val points = step.touches
                                                            if (points.size < 2) error("Macro multi-touch tidak memiliki dua titik koordinat")
                                                            active?.multiTap(points, step.gestureDurationMs)
                                                                ?: error("Accessibility Service tidak aktif")
                                                        }
                                                        StepType.TEXT -> {
                                                            val done = if (backend != "Shizuku") active?.setFocusedText(step.value) == true else false
                                                            if (!done) ShizukuBridge.text(context, step.value).onFailure { status = "Input teks gagal: ${it.message}" }
                                                        }
                                                        StepType.KEY -> {
                                                            if (backend == "Accessibility" || (backend == "Otomatis" && !ShizukuBridge.hasPermission())) status = "Replay tombol keyboard memerlukan Shizuku"
                                                            else ShizukuBridge.keyEvent(context, step.keyCode).onFailure { status = "Key event gagal: ${it.message}" }
                                                        }
                                                        StepType.WAIT -> delay(step.delayMs)
                                                    }
                                                    if (step.type != StepType.WAIT && step.delayMs > 0L) delay(step.delayMs)
                                                }
                                            }
                                            status = "Playback selesai"
                                        } catch (error: Exception) {
                                            status = "Playback gagal: ${error.message ?: "kesalahan tidak diketahui"}"
                                        } finally {
                                            playing = false
                                        }
                                    }
                                }) { Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Putar") }
                            }
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusCard("Accessibility", if (serviceEnabled.value) "Aktif" else "Belum aktif", serviceEnabled.value, Modifier.weight(1f)) { openAccessibilitySettings(context) }
                        StatusCard("Shizuku", if (shizukuReady.value) "Terhubung" else "Tidak siap", shizukuReady.value, Modifier.weight(1f)) { handleShizuku(context) }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Langkah macro", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = { showMultiTouchDialog = true }) {
                            Icon(Icons.Default.TouchApp, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Tambah 2 jari")
                        }
                    }
                }
                if (steps.isEmpty()) item { Text("Belum ada langkah. Rekam interaksi UI, atau tambahkan koordinat multi-touch untuk game.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                itemsIndexed(steps) { index, step ->
                    ListItem(leadingContent = { Icon(when(step.type) { StepType.TAP -> Icons.Default.TouchApp; StepType.TEXT, StepType.KEY -> Icons.Default.Keyboard; StepType.WAIT -> Icons.Default.Timer; else -> Icons.Default.Info }, null) }, headlineContent = { Text("${index + 1}. ${step.type}") }, supportingContent = { Text(when(step.type) { StepType.TAP -> "Posisi ${step.x}, ${step.y}"; StepType.MULTI_TAP -> step.touches.joinToString(" • ") { "(${it.x}, ${it.y})" } + " • ${step.gestureDurationMs} ms"; StepType.TEXT -> step.value.take(80); StepType.KEY -> "KeyCode ${step.keyCode}"; StepType.WAIT -> "${step.delayMs} ms" }) }, trailingContent = { IconButton(onClick = { steps = steps.toMutableList().also { it.removeAt(index) } }) { Icon(Icons.Default.DeleteOutline, "Hapus") } })
                    HorizontalDivider()
                }
                item {
                    OutlinedTextField(value = macroName, onValueChange = { macroName = it }, label = { Text("Nama macro") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = repeatCount.toString(), onValueChange = { repeatCount = it.toIntOrNull()?.coerceIn(1, 1000) ?: repeatCount }, label = { Text("Jumlah pengulangan (1–1000)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        val macro = Macro(macroName, steps, repeatCount)
                        MacroStore.save(context, macro); saved = macro; status = "Macro tersimpan di penyimpanan aplikasi"
                    }, enabled = steps.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Save, null); Spacer(Modifier.width(8.dp)); Text("Simpan macro") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { exportLauncher.launch("${macroName.ifBlank { "macro" }}.json") }, enabled = steps.isNotEmpty(), modifier = Modifier.weight(1f)) { Icon(Icons.Default.FileUpload, null); Spacer(Modifier.width(5.dp)); Text("Ekspor") }
                        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.weight(1f)) { Icon(Icons.Default.FileDownload, null); Spacer(Modifier.width(5.dp)); Text("Impor") }
                    }
                }
                item { Text("Backend: $backend", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { Text("Catatan: perekaman otomatis menangkap klik komponen dan perubahan teks yang dilaporkan Android. Sentuhan mentah di game tidak selalu tersedia untuk Accessibility, jadi koordinat multi-touch saat ini ditambahkan manual.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (showMultiTouchDialog) AlertDialog(
            onDismissRequest = { showMultiTouchDialog = false },
            title = { Text("Tambah sentuhan dua jari") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Masukkan koordinat layar dalam piksel. Kedua titik akan ditekan bersamaan.")
                    OutlinedTextField(value = firstX, onValueChange = { firstX = it.filter(Char::isDigit) }, label = { Text("Jari 1: X") }, singleLine = true)
                    OutlinedTextField(value = firstY, onValueChange = { firstY = it.filter(Char::isDigit) }, label = { Text("Jari 1: Y") }, singleLine = true)
                    OutlinedTextField(value = secondX, onValueChange = { secondX = it.filter(Char::isDigit) }, label = { Text("Jari 2: X") }, singleLine = true)
                    OutlinedTextField(value = secondY, onValueChange = { secondY = it.filter(Char::isDigit) }, label = { Text("Jari 2: Y") }, singleLine = true)
                    OutlinedTextField(value = touchDuration, onValueChange = { touchDuration = it.filter(Char::isDigit) }, label = { Text("Durasi tekan (ms)") }, singleLine = true)
                    Text("Playback multi-touch menggunakan Accessibility Service, bukan Shizuku.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = listOf(firstX, firstY, secondX, secondY).all { it.toIntOrNull() != null } && (touchDuration.toLongOrNull() ?: 0L) in 1L..60000L,
                    onClick = {
                        steps = steps + MacroStep(
                            type = StepType.MULTI_TAP,
                            touches = listOf(
                                TouchPoint(firstX.toInt(), firstY.toInt()),
                                TouchPoint(secondX.toInt(), secondY.toInt())
                            ),
                            delayMs = 0,
                            gestureDurationMs = touchDuration.toLong()
                        )
                        showMultiTouchDialog = false
                        status = "Langkah sentuhan dua jari ditambahkan"
                    }
                ) { Text("Tambah") }
            },
            dismissButton = { TextButton(onClick = { showMultiTouchDialog = false }) { Text("Batal") } }
        )
        if (showSettings) AlertDialog(onDismissRequest = { showSettings = false }, title = { Text("Pengaturan & izin") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Metode kontrol")
                listOf("Otomatis", "Accessibility", "Shizuku").forEach { value -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = backend == value, onClick = { backend = value }); Text(value) } }
                OutlinedButton(onClick = { openAccessibilitySettings(context) }, modifier = Modifier.fillMaxWidth()) { Text("Aktifkan Accessibility Service") }
                OutlinedButton(onClick = { handleShizuku(context) }, modifier = Modifier.fillMaxWidth()) { Text("Hubungkan Shizuku") }
                OutlinedButton(onClick = { openShizukuApp(context) }, modifier = Modifier.fillMaxWidth()) { Text("Buka aplikasi Shizuku") }
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, modifier = Modifier.fillMaxWidth()) { Text("Info aplikasi") }
                Text("Shizuku harus sudah terpasang dan berjalan. Izin diminta secara eksplisit.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = { refreshStatus(); showSettings = false }) { Text("Selesai") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun StatusCard(title: String, value: String, ok: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(onClick, modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) { Column(Modifier.padding(14.dp)) { Text(title, style = MaterialTheme.typography.labelMedium); Text(value, fontWeight = FontWeight.SemiBold, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant); Text("Ketuk untuk membuka", style = MaterialTheme.typography.labelSmall) } }
}

private fun isAccessibilityEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${MacroAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return enabled.split(':').any { it.equals(expected, true) }
}
