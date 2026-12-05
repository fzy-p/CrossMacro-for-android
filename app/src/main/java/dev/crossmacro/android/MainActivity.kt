package dev.crossmacro.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.crossmacro.android.data.*
import dev.crossmacro.android.engine.Controller
import dev.crossmacro.android.engine.Diagnostics
import dev.crossmacro.android.engine.MacroStore
import dev.crossmacro.android.service.MacroAccessibilityService
import dev.crossmacro.android.shizuku.ShizukuBridge
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private var resumeCount by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Controller.load(this)
        setContent { CrossMacroApp(resumeCount) { moveTaskToBack(true) } }
    }
    override fun onResume() { super.onResume(); resumeCount++ }
}

@Composable
private fun CrossMacroApp(resumeCount: Int, leave: () -> Unit) {
    val context = LocalContext.current
    var accessibility by remember { mutableStateOf(false) }
    var shizuku by remember { mutableStateOf(false) }
    var popup by remember { mutableStateOf(MacroStore.popupEnabled(context)) }
    var showSettings by remember { mutableStateOf(false) }

    fun refresh() {
        accessibility = isAccessibilityEnabled(context)
        shizuku = ShizukuBridge.hasPermission()
        if (shizuku) runCatching { ShizukuBridge.bind(context) }
    }
    LaunchedEffect(resumeCount) { refresh() }
    DisposableEffect(Unit) {
        val received = Shizuku.OnBinderReceivedListener { refresh() }
        val dead = Shizuku.OnBinderDeadListener { refresh() }
        val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use {
                it.write(MacroCodec.encode(Macro(Controller.name, Controller.steps, Controller.repeatCount, Controller.pause)))
            }
        }.onSuccess { Controller.status = "Macro diekspor" }.onFailure { Controller.status = "Ekspor gagal: ${it.message}" }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            MacroCodec.decode(context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
        }.onSuccess { Controller.imported(it) }.onFailure { Controller.status = "Impor gagal: ${it.message}" }
    }

    val logExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(Diagnostics.report(context)) }
        }.onSuccess { Controller.status = "Log diekspor" }.onFailure { Controller.status = "Ekspor log gagal: ${it.message}" }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8AB4F8), secondary = Color(0xFF80CBC4))) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("CrossMacro 0.3.3", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showSettings = true }) { Text("⚙ Pengaturan") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusCard("Accessibility", if (accessibility) "Aktif" else "Belum aktif", Modifier.weight(1f)) { openAccessibilitySettings(context) }
                    StatusCard("Shizuku", if (shizuku) "Terhubung" else "Tidak siap", Modifier.weight(1f)) { handleShizuku(context) }
                }
                Text(Controller.status, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(enabled = !Controller.playing, modifier = Modifier.weight(1f), onClick = {
                        if (Controller.recording) Controller.stopRecording()
                        else if (Controller.startRecording()) leave()
                        else openAccessibilitySettings(context)
                    }) { Text(if (Controller.recording) "■ Stop" else "● Rekam") }
                    OutlinedButton(enabled = !Controller.recording && (Controller.playing || Controller.steps.isNotEmpty()), modifier = Modifier.weight(1f), onClick = {
                        if (Controller.playing) Controller.stopPlayback()
                        else if (MacroAccessibilityService.instance == null && !ShizukuBridge.hasPermission()) openAccessibilitySettings(context)
                        else { leave(); Controller.play(context, 350) }
                    }) { Text(if (Controller.playing) "■ Hentikan" else "▶ Putar") }
                }
                SavedPanel()
                OutlinedTextField(Controller.name, { Controller.name = it }, label = { Text("Nama macro") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                NumberField("Jumlah pengulangan (1–1000)", Controller.repeatCount.toLong(), 1000) { Controller.updateSettings(context, newRepeat = it.toInt()) }
                Text("Mode jeda antar pengulangan")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(PauseUnit.OFF to "Mati", PauseUnit.SECONDS to "Detik", PauseUnit.MINUTES to "Menit").forEach { (unit, label) ->
                        FilterChip(selected = Controller.pause.unit == unit, onClick = { Controller.updateSettings(context, newPause = Controller.pause.copy(unit = unit)) }, label = { Text(label) })
                    }
                }
                if (Controller.pause.unit != PauseUnit.OFF) {
                    NumberField(if (Controller.pause.unit == PauseUnit.SECONDS) "Detik (1–60)" else "Menit (1 ke atas)", Controller.pause.value, if (Controller.pause.unit == PauseUnit.SECONDS) 60 else 999_999_999) {
                        Controller.updateSettings(context, newPause = Controller.pause.copy(value = it))
                    }
                }
                Button(onClick = { Controller.save(context) }, enabled = Controller.steps.isNotEmpty() && !Controller.recording, modifier = Modifier.fillMaxWidth()) { Text("Simpan macro") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { exporter.launch("${Controller.name.ifBlank { "macro" }}.json") }, enabled = Controller.steps.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("Ekspor") }
                    OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.weight(1f)) { Text("Impor") }
                }
                OutlinedButton(onClick = { logExporter.launch("crossmacro-log.txt") }, modifier = Modifier.fillMaxWidth()) { Text("Ekspor log diagnostik") }
                Text("Dengan Shizuku: banyak jari, direkam tanpa jeda. Tanpa Shizuku: layar ditahan sampai jari diangkat. Jangan putar layar saat merekam.", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (showSettings) AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Pengaturan & izin") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Popup mengambang", Modifier.weight(1f))
                        Switch(popup, { popup = it; MacroStore.setPopupEnabled(context, it); if (!Controller.recording && !Controller.playing) MacroAccessibilityService.instance?.showIdle() })
                    }
                    Text("Metode kontrol")
                    listOf("Otomatis", "Accessibility", "Shizuku").forEach { value ->
                        Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(Controller.backend == value, { Controller.backend = value }); Text(value) }
                    }
                    OutlinedButton(onClick = { openAccessibilitySettings(context) }, modifier = Modifier.fillMaxWidth()) { Text("Aktifkan Accessibility Service") }
                    OutlinedButton(onClick = { handleShizuku(context) }, modifier = Modifier.fillMaxWidth()) { Text("Hubungkan Shizuku") }
                    OutlinedButton(onClick = { openShizukuApp(context) }, modifier = Modifier.fillMaxWidth()) { Text("Buka aplikasi Shizuku") }
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, modifier = Modifier.fillMaxWidth()) { Text("Info aplikasi") }
                }
            },
            confirmButton = { TextButton(onClick = { refresh(); showSettings = false }) { Text("Selesai") } }
        )
    }
}

/** One box with two swipeable pages: the step log and the saved macros. */
@Composable
private fun SavedPanel() {
    val context = LocalContext.current
    val pager = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<Macro?>(null) }
    var deleting by remember { mutableStateOf<Macro?>(null) }

    Card(Modifier.fillMaxWidth()) {
        TabRow(selectedTabIndex = pager.currentPage) {
            listOf("Log (${Controller.steps.size})", "Simpanan (${Controller.saved.size})").forEachIndexed { index, title ->
                Tab(selected = pager.currentPage == index, onClick = { scope.launch { pager.animateScrollToPage(index) } }, text = { Text(title) })
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().height(280.dp)) { page ->
            LazyColumn(Modifier.fillMaxSize()) {
                if (page == 0) {
                    if (Controller.steps.isEmpty()) item { Text("Belum ada langkah.", Modifier.padding(16.dp)) }
                    itemsIndexed(Controller.steps) { index, step ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}. ${describe(step)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { Controller.steps = Controller.steps.filterIndexed { i, _ -> i != index } }, enabled = !Controller.playing) { Text("✕") }
                        }
                    }
                } else {
                    if (Controller.saved.isEmpty()) item { Text("Belum ada macro tersimpan.", Modifier.padding(16.dp)) }
                    itemsIndexed(Controller.saved, key = { _, macro -> macro.id }) { _, macro ->
                        var menu by remember { mutableStateOf(false) }
                        ListItem(
                            modifier = Modifier.clickable { Controller.select(macro) },
                            headlineContent = { Text((if (macro.id == Controller.selectedId) "✓ " else "") + macro.name) },
                            supportingContent = { Text("${macro.steps.size} langkah • ${macro.repeatCount}× • ${macro.pause.label()}") },
                            trailingContent = {
                                Box {
                                    TextButton(onClick = { menu = true }) { Text("⋮") }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("Ganti nama") }, onClick = { menu = false; renaming = macro })
                                        DropdownMenuItem(text = { Text("Hapus") }, onClick = { menu = false; deleting = macro })
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    renaming?.let { macro ->
        var value by remember(macro.id) { mutableStateOf(macro.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Ganti nama") },
            text = { OutlinedTextField(value, { value = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { Controller.rename(context, macro.id, value); renaming = null }) { Text("Simpan") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Batal") } }
        )
    }
    deleting?.let { macro ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus \"${macro.name}\"?") },
            confirmButton = { TextButton(onClick = { Controller.delete(context, macro.id); deleting = null }) { Text("Hapus") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Batal") } }
        )
    }
}

private fun describe(step: MacroStep) = when (step.type) {
    StepType.TOUCH -> "Sentuh ${Touch.decode(step.touch).size} jari (${step.durationMs} ms)"
    StepType.TAP -> "Ketuk ${step.x}, ${step.y} (${step.durationMs} ms)"
    StepType.SWIPE -> "Usap ${step.x}, ${step.y} → ${step.x2}, ${step.y2}"
    StepType.NOTIFICATIONS -> "Buka panel notifikasi"
    StepType.TEXT -> "Teks: ${step.value.take(40)}"
    StepType.KEY -> "Tombol ${step.keyCode}"
    StepType.WAIT -> "Tunggu ${step.delayMs} ms"
}

/** Lets the field be empty while typing; the stored value is clamped by the caller. */
@Composable
private fun NumberField(label: String, value: Long, max: Long, onChange: (Long) -> Unit) {
    var text by remember(label) { mutableStateOf(value.toString()) }
    LaunchedEffect(value) { if (text.toLongOrNull() != value) text = value.toString() }
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            val digits = input.filter(Char::isDigit).take(10)
            text = if ((digits.toLongOrNull() ?: 0) > max) max.toString() else digits
            text.toLongOrNull()?.let(onChange)
        },
        label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusCard(title: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick, modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium)
            Text(value, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun isAccessibilityEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${MacroAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
    return enabled.split(':').any { it.equals(expected, true) }
}
