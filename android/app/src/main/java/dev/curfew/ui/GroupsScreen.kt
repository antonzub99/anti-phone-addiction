package dev.curfew.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.curfew.core.Config
import dev.curfew.core.Domains
import dev.curfew.core.Group
import dev.curfew.core.Weekday
import java.util.UUID

@Composable
fun GroupsScreen(
    config: Config,
    edit: Edit?,
    banner: String?,
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
) {
    ScreenScaffold("Groups", onBack, banner) {
        items(config.groups, key = { it.id }) { g ->
            Card {
                ListItem(
                    supportingContent = {
                        Text(
                            "${g.apps.size} apps · ${g.domains.size} sites · morning ${formatDuration(g.morningMinutes)} · " +
                                "evening ${formatDuration(g.eveningMinutes)}${if (g.eveningMinutes > 0) " + night" else ""}",
                        )
                    },
                    modifier = Modifier.clickable { onOpenGroup(g.id) },
                ) { Text(g.name) }
            }
        }
        if (edit != null) {
            item {
                FilledTonalButton(onClick = {
                    val group = Group(id = UUID.randomUUID().toString(), name = "New group")
                    edit { it.addGroup(group) }
                    onOpenGroup(group.id)
                }) { Text("Add group") }
            }
        }
    }
}

private const val STEP_MINUTES = 15
private const val MAX_MINUTES = 12 * 60

@Composable
fun GroupEditScreen(
    group: Group,
    edit: Edit?,
    banner: String?,
    onBack: () -> Unit,
    onPickApps: () -> Unit,
) {
    val enabled = edit != null
    // Each change is applied to the stored group, not to the copy this screen was drawn from.
    val update: ((Group) -> Group) -> Unit = { change -> edit?.invoke { it.updateGroup(group.id, change) } }

    // Local so typing isn't disturbed by the save round-trip.
    var name by rememberSaveable(group.id) { mutableStateOf(group.name) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val apps by rememberAppLabels(group.apps)

    ScreenScaffold(group.name.ifBlank { "Group" }, onBack, banner) {
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { typed ->
                    name = typed
                    update { it.copy(name = typed) }
                },
                label = { Text("Name") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            WindowRuleCard(
                title = "After waking",
                minutes = group.morningMinutes,
                days = group.morningDays,
                enabled = enabled,
                onMinutes = { m -> update { it.copy(morningMinutes = m) } },
                onToggleDay = { d -> update { it.copy(morningDays = it.morningDays.toggle(d)) } },
            )
        }
        item {
            WindowRuleCard(
                title = "Before sleep, then overnight until you wake",
                minutes = group.eveningMinutes,
                days = group.eveningDays,
                enabled = enabled,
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
                    if (enabled) FilledTonalButton(onClick = onPickApps) { Text("Choose apps") }
                }
            }
        }
        item {
            WebsitesCard(
                domains = group.domains,
                enabled = enabled,
                onAdd = { d -> update { it.copy(domains = it.domains + d) } },
                onRemove = { d -> update { it.copy(domains = it.domains - d) } },
            )
        }
        if (enabled) {
            item {
                TextButton(onClick = { confirmDelete = true }) {
                    Text("Delete group", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete && edit != null) {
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
private fun WebsitesCard(
    domains: Set<String>,
    enabled: Boolean,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val add = {
        val domain = Domains.normalize(input)
        if (domain == null) {
            invalid = true
        } else {
            onAdd(domain)
            input = ""
        }
    }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Websites in Chrome", style = MaterialTheme.typography.titleMedium)
            Text(
                "Includes subdomains: x.com also blocks m.x.com.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (domains.isEmpty()) {
                Text("No websites yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            domains.sorted().forEach { domain ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(domain, Modifier.weight(1f))
                    if (enabled) TextButton(onClick = { onRemove(domain) }) { Text("Remove") }
                }
            }
            if (enabled) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            invalid = false
                        },
                        label = { Text("Add website") },
                        placeholder = { Text("example.com") },
                        isError = invalid,
                        supportingText = if (invalid) ({ Text("Not a website address") }) else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add() }),
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(onClick = add, enabled = input.isNotBlank()) { Text("Add") }
                }
            }
        }
    }
}

@Composable
private fun WindowRuleCard(
    title: String,
    minutes: Int,
    days: Set<Weekday>,
    enabled: Boolean,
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
                    enabled = enabled && minutes > 0,
                ) { Text("−", style = MaterialTheme.typography.titleLarge) }
                Text(formatDuration(minutes), style = MaterialTheme.typography.headlineSmall)
                FilledTonalIconButton(
                    onClick = { onMinutes((minutes + STEP_MINUTES).coerceAtMost(MAX_MINUTES)) },
                    enabled = enabled && minutes < MAX_MINUTES,
                ) { Text("+", style = MaterialTheme.typography.titleLarge) }
            }
            if (minutes > 0) DayToggles(days, onToggleDay, enabled = enabled)
        }
    }
}

private fun Set<Weekday>.toggle(day: Weekday): Set<Weekday> = if (day in this) this - day else this + day
