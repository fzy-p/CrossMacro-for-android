package dev.crossmacro.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import dev.crossmacro.android.shizuku.ShizukuBridge
import rikka.shizuku.Shizuku

private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

private fun toast(context: Context, message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

fun openAccessibilitySettings(context: Context) {
    toast(context, "Aktifkan layanan CrossMacro di halaman Aksesibilitas")
    runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        .onFailure { toast(context, "Pengaturan Aksesibilitas tidak bisa dibuka") }
}

/** Opens the Shizuku app, or its download page when it is not installed. */
fun openShizukuApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")).also { toast(context, "Shizuku belum terpasang") }
    runCatching { context.startActivity(intent) }.onFailure { toast(context, "Shizuku tidak bisa dibuka") }
}

/** Running but not yet allowed: show the permission dialog. Every other case: open the Shizuku app. */
fun handleShizuku(context: Context) {
    val canAsk = ShizukuBridge.isAvailable() && !ShizukuBridge.hasPermission() &&
        runCatching { !Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
    if (canAsk) ShizukuBridge.requestPermission() else openShizukuApp(context)
}
