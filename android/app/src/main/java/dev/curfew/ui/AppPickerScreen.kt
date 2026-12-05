package dev.curfew.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.curfew.curfew
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppPickerScreen(groupId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = context.curfew.configRepository
    val config by repo.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val selected = config.group(groupId)?.apps.orEmpty()

    // Order is fixed when the screen opens (selected first) so rows don't jump while ticking boxes.
    val apps by produceState<List<AppInfo>?>(null) {
        val initial = selected
        value = withContext(Dispatchers.IO) {
            val installed = loadLaunchableApps(context)
            val missing = (initial - installed.map { it.packageName }.toSet()).map { appLabel(context, it) }
            missing + installed.sortedByDescending { it.packageName in initial }
        }
    }
    var query by remember { mutableStateOf("") }

    ScreenScaffold("Choose apps", onBack) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val list = apps
        if (list == null) {
            item { CircularProgressIndicator() }
        } else {
            val shown = list.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
            items(shown, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                val toggle = {
                    scope.launch {
                        repo.update { c ->
                            val g = c.group(groupId) ?: return@update c
                            c.withGroup(g.copy(apps = if (checked) g.apps - app.packageName else g.apps + app.packageName))
                        }
                    }
                    Unit
                }
                ListItem(
                    supportingContent = { Text(app.packageName) },
                    trailingContent = { Checkbox(checked = checked, onCheckedChange = { toggle() }) },
                    modifier = Modifier.clickableRow(toggle),
                ) { Text(if (app.installed) app.label else "${app.label} (not installed)") }
            }
        }
    }
}
