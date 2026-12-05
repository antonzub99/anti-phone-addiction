package dev.curfew.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.curfew.core.Config
import dev.curfew.core.Group
import dev.curfew.core.Weekday
import java.util.UUID

@Composable
fun GroupsScreen(
    config: Config,
    edit: ((Config) -> Config) -> Unit,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
) {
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
                    modifier = Modifier.clickable { onOpenGroup(g.id) },
                ) { Text(g.name) }
            }
        }
        item {
            FilledTonalButton(onClick = {
                val group = Group(id = UUID.randomUUID().toString(), name = "New group")
                edit { it.addGroup(group) }
                onOpenGroup(group.id)
            }) { Text("Add group") }
        }
    }
}

private const val STEP_MINUTES = 15
private const val MAX_MINUTES = 12 * 60

@Composable
fun GroupEditScreen(
    group: Group,
    edit: ((Config) -> Config) -> Unit,
    onBack: () -> Unit,
    onPickApps: () -> Unit,
) {
    // Each change is applied to the stored group, not to the copy this screen was drawn from.
    val update: ((Group) -> Group) -> Unit = { change -> edit { it.updateGroup(group.id, change) } }

    // Local so typing isn't disturbed by the save round-trip.
    var name by rememberSaveable(group.id) { mutableStateOf(group.name) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val apps by rememberAppLabels(group.apps)

    ScreenScaffold(group.name.ifBlank { "Group" }, onBack) {
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { typed ->
                    name = typed
                    update { it.copy(name = typed) }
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
                onMinutes = { m -> update { it.copy(morningMinutes = m) } },
                onToggleDay = { d -> update { it.copy(morningDays = it.morningDays.toggle(d)) } },
            )
        }
        item {
            WindowRuleCard(
                title = "Before sleep",
                minutes = group.eveningMinutes,
                days = group.eveningDays,
                onMinutes = { m -> update { it.copy(eveningMinutes = m) } },
                onToggleDay = { d -> update { it.copy(eveningDays = it.eveningDays.toggle(d)) } },
            )
        }
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Apps", style = MaterialTheme.typography.titleMedium)
                    if (group.apps.isEmpty()) {
                        Text("No apps yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    apps.forEach { Text(it.displayLabel) }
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
                    onBack()
                    edit { it.removeGroup(group.id) }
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
