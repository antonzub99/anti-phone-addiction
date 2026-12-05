package dev.curfew.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppInfo(val packageName: String, val label: String, val installed: Boolean = true) {
    val displayLabel: String get() = if (installed) label else "$label (not installed)"
}

/** Apps with a launcher icon, i.e. the ones a person can actually open. */
fun loadLaunchableApps(context: Context): List<AppInfo> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

fun appLabel(context: Context, packageName: String): AppInfo =
    try {
        val info = context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        AppInfo(packageName, context.packageManager.getApplicationLabel(info).toString())
    } catch (_: PackageManager.NameNotFoundException) {
        AppInfo(packageName, packageName, installed = false)
    }

@Composable
fun rememberAppLabels(packages: Set<String>): State<List<AppInfo>> {
    val context = LocalContext.current
    return produceState(emptyList(), packages) {
        value = withContext(Dispatchers.IO) { packages.map { appLabel(context, it) }.sortedBy { it.label.lowercase() } }
    }
}
