package dev.crossmacro.android

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.crossmacro.android.service.ALIGHT
import dev.crossmacro.android.service.MacroAccessibilityService
import dev.crossmacro.android.shizuku.ShizukuBridge
import java.math.BigDecimal

private fun millis(text: String): Long? = runCatching {
    val seconds = BigDecimal(text.trim().replace(',', '.'))
    require(seconds >= BigDecimal.ZERO && seconds <= BigDecimal(3600))
    seconds.movePointRight(3).longValueExact()
}.getOrNull()

@Composable
internal fun AlightDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("alight-timing", Context.MODE_PRIVATE) }
    var start by rememberSaveable { mutableStateOf(prefs.getString("start", "0") ?: "0") }
    var pause by rememberSaveable { mutableStateOf(prefs.getString("pause", "0") ?: "0") }
    var count by rememberSaveable { mutableStateOf(prefs.getInt("count", 1).toString()) }
    var error by rememberSaveable { mutableStateOf("") }
    val startMs = millis(start)
    val pauseMs = millis(pause)
    val repeats = count.toIntOrNull()?.takeIf { it in 1..1000 }
    fun open(record: Boolean) {
        val service = MacroAccessibilityService.instance
        if (service == null) { error = "Aktifkan Accessibility lalu coba lagi"; openAccessibilitySettings(context); return }
        if (!ShizukuBridge.hasPermission()) { error = "Hubungkan Shizuku lalu coba lagi"; handleShizuku(context); return }
        val intent = context.packageManager.getLaunchIntentForPackage(ALIGHT)
        if (intent == null) { error = "Alight Motion tidak ditemukan"; return }
        runCatching {
            service.alight.arm(record, repeats ?: 1, startMs ?: 0, pauseMs ?: 0)
            if (repeats != null && startMs != null && pauseMs != null)
                prefs.edit().putString("start", start).putString("pause", pause).putInt("count", repeats).apply()
            context.startActivity(intent)
        }.onSuccess { dismiss() }.onFailure { error = it.message ?: "Gagal membuka sesi" }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Gerakan Alight Motion") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Di Alight Motion, tekan Volume + untuk mulai. Tekan lagi untuk menyimpan rekaman atau menghentikan pemutaran.")
            OutlinedTextField(start, { start = it }, label = { Text("Jeda awal (detik)") }, isError = startMs == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            OutlinedTextField(pause, { pause = it }, label = { Text("Jeda antarulangan (detik)") }, isError = pauseMs == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            OutlinedTextField(count, { count = it }, label = { Text("Jumlah pemutaran") }, isError = repeats == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { open(true) }, modifier = Modifier.fillMaxWidth()) { Text("Rekam gerakan") }
            Button(onClick = { open(false) }, enabled = repeats != null && startMs != null && pauseMs != null,
                modifier = Modifier.fillMaxWidth()) { Text("Putar rekaman") }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Tutup") } })
}
