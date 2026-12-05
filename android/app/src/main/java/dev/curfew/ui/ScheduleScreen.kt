package dev.curfew.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import dev.curfew.core.Config
import dev.curfew.core.DaySchedule
import dev.curfew.curfew
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun ScheduleScreen(onBack: () -> Unit) {
    val repo = LocalContext.current.curfew.configRepository
    val config by repo.config.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val edit: ((Config) -> Config) -> Unit = { t -> scope.launch { repo.update(t) } }

    ScreenScaffold("Schedule", onBack) {
        items(config.schedules, key = { it.id }) { s ->
            ScheduleCard(
                schedule = s,
                onChange = { new -> edit { it.withSchedule(new) } },
                onToggleDay = { day -> edit { it.toggleScheduleDay(s.id, day) } },
                onDelete = { edit { it.withoutSchedule(s.id) } },
            )
        }
        val free = config.unscheduledDays
        if (free.isNotEmpty()) {
            item {
                Text(
                    "No schedule (nothing locked): ${free.sorted().joinToString { dayShort(it) }}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            FilledTonalButton(
                onClick = {
                    edit { it.withSchedule(DaySchedule(UUID.randomUUID().toString(), 8 * 60, 0, emptySet())) }
                },
            ) { Text("Add schedule") }
        }
    }
}

private enum class Editing { WAKE, SLEEP }

@Composable
private fun ScheduleCard(
    schedule: DaySchedule,
    onChange: (DaySchedule) -> Unit,
    onToggleDay: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    var editing by remember { mutableStateOf<Editing?>(null) }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TimeColumn("Wake", schedule.wakeMinute, note = null) { editing = Editing.WAKE }
                TimeColumn(
                    "Sleep",
                    schedule.sleepMinute,
                    note = if (schedule.sleepMinute <= schedule.wakeMinute) "next day" else null,
                ) { editing = Editing.SLEEP }
            }
            DayToggles(schedule.days, onToggleDay)
            TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.End)) { Text("Delete") }
        }
    }

    editing?.let { which ->
        TimePickerDialog(
            title = if (which == Editing.WAKE) "Wake up" else "Go to sleep",
            initialMinute = if (which == Editing.WAKE) schedule.wakeMinute else schedule.sleepMinute,
            onDismiss = { editing = null },
            onConfirm = { minute ->
                editing = null
                val updated = if (which == Editing.WAKE) schedule.copy(wakeMinute = minute) else schedule.copy(sleepMinute = minute)
                if (updated.wakeMinute != updated.sleepMinute) onChange(updated)
            },
        )
    }
}

@Composable
private fun TimeColumn(label: String, minute: Int, note: String?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onClick) {
            Text(formatMinuteOfDay(minute), style = MaterialTheme.typography.displaySmall)
        }
        Text(note ?: " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
