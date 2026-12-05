package dev.curfew.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.curfew.core.Group
import dev.curfew.core.Weekday
import dev.curfew.curfew
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun GroupsScreen(onBack: () -> Unit, onOpenGroup: (String) -> Unit) {
    val repo = LocalContext.current.curfew.configRepository
    val config by repo.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    ScreenScaffold("Groups", onBack) {
        items(config.groups, key = { it.id }) { g ->
            Card {
                ListItem(
                    supportingContent = {
                        Text(
                            "${g.apps.size} apps · morning ${formatDuration(g.morningMinutes)} · " +
                                "evening ${formatDuration(g.eveningMinutes)}",
                        )
                    },
                    modifier = Modifier.clickableRow { onOpenGroup(g.id) },
                ) { Text(g.name) }
            }
        }
        item {
            FilledTonalButton(onClick = {
                val group = Group(id = UUID.randomUUID().toString(), name = "New group")
                scope.launch {
                    repo.update { it.withGroup(group) }
                    onOpenGroup(group.id)
                }
            }) { Text("Add group") }
        }
    }
}

private const val STEP_MINUTES = 15
private const val MAX_MINUTES = 12 * 60

@Composable
fun GroupEditScreen(groupId: String, onBack: () -> Unit, onPickApps: () -> Unit) {
    val repo = LocalContext.current.curfew.configRepository
    val config by repo.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val group = config.group(groupId)
    if (group == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val save: (Group) -> Unit = { g -> scope.launch { repo.update { it.withGroup(g) } } }

    var name by remember(groupId) { mutableStateOf(group.name) }
    var confirmDelete by remember { mutableStateOf(false) }
    val apps by rememberAppLabels(group.apps)

    ScreenScaffold(group.name.ifBlank { "Group" }, onBack) {
        item {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    save(group.copy(name = it))
                },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            WindowRuleCard(
                title = "After waking",
                minutes = group.morningMinutes,
                days = group.morningDays,
                onMinutes = { save(group.copy(morningMinutes = it)) },
                onToggleDay = { d -> save(group.copy(morningDays = group.morningDays.toggle(d))) },
            )
        }
        item {
            WindowRuleCard(
                title = "Before sleep",
                minutes = group.eveningMinutes,
                days = group.eveningDays,
                onMinutes = { save(group.copy(eveningMinutes = it)) },
                onToggleDay = { d -> save(group.copy(eveningDays = group.eveningDays.toggle(d))) },
            )
        }
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Apps", style = MaterialTheme.typography.titleMedium)
                    if (apps.isEmpty()) {
                        Text("No apps yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    apps.forEach {
                        Text(if (it.installed) it.label else "${it.label} (not installed)")
                    }
                    FilledTonalButton(onClick = onPickApps) { Text("Choose apps") }
                }
            }
        }
        item {
            TextButton(onClick = { confirmDelete = true }) {
                Text("Delete group", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${group.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { repo.update { it.withoutGroup(groupId) } }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun WindowRuleCard(
    title: String,
    minutes: Int,
    days: Set<Weekday>,
    onMinutes: (Int) -> Unit,
    onToggleDay: (Weekday) -> Unit,
) {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FilledTonalIconButton(
                    onClick = { onMinutes((minutes - STEP_MINUTES).coerceAtLeast(0)) },
                    enabled = minutes > 0,
                ) { Text("−", style = MaterialTheme.typography.titleLarge) }
                Text(formatDuration(minutes), style = MaterialTheme.typography.headlineSmall)
                FilledTonalIconButton(
                    onClick = { onMinutes((minutes + STEP_MINUTES).coerceAtMost(MAX_MINUTES)) },
                    enabled = minutes < MAX_MINUTES,
                ) { Text("+", style = MaterialTheme.typography.titleLarge) }
            }
            if (minutes > 0) DayToggles(days, onToggleDay)
        }
    }
}

private fun Set<Weekday>.toggle(day: Weekday): Set<Weekday> = if (day in this) this - day else this + day
