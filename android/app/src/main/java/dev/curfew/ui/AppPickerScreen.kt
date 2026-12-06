package dev.curfew.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import dev.curfew.core.Group
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppPickerScreen(group: Group, edit: Edit?, banner: String?, onBack: () -> Unit) {
    val context = LocalContext.current

    // Order is fixed when the screen opens (selected first) so rows don't jump while ticking boxes.
    val apps by produceState<List<AppInfo>?>(null) {
        val initial = group.apps
        value = withContext(Dispatchers.IO) {
            val installed = loadLaunchableApps(context)
            val missing = (initial - installed.map { it.packageName }.toSet()).map { appLabel(context, it) }
            missing + installed.sortedByDescending { it.packageName in initial }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }

    ScreenScaffold("Choose apps", onBack, banner) {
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
                val checked = app.packageName in group.apps
                ListItem(
                    supportingContent = { Text(app.packageName) },
                    trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                    modifier = Modifier.toggleable(checked, enabled = edit != null, role = Role.Checkbox) { on ->
                        edit?.invoke { c ->
                            c.updateGroup(group.id) {
                                it.copy(apps = if (on) it.apps + app.packageName else it.apps - app.packageName)
                            }
                        }
                    },
                ) { Text(app.displayLabel) }
            }
        }
    }
}
