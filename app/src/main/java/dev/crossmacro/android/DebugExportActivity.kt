package dev.crossmacro.android

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import java.io.File

class DebugExportActivity : ComponentActivity() {
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) finish()
        else lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    File(filesDir, "export.csv").inputStream().use { source ->
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output -> source.copyTo(output) }
                    }
                }
            }
            Toast.makeText(this@DebugExportActivity, if (result.isSuccess) "CSV tersimpan" else "Ekspor gagal", Toast.LENGTH_LONG).show()
            finish()
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null) lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    File(filesDir, "debug.csv").copyTo(File(filesDir, "export.csv"), overwrite = true)
                }
                export.launch("CrossMacro-${System.currentTimeMillis()}.csv")
            } catch (e: Exception) {
                Toast.makeText(this@DebugExportActivity, "Laporan tidak tersedia", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }
}
