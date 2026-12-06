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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.curfew.core.Config
import dev.curfew.core.DaySchedule
import dev.curfew.core.Weekday
import java.util.UUID

@Composable
fun ScheduleScreen(config: Config, edit: Edit?, banner: String?, onBack: () -> Unit) {
    ScreenScaffold("Schedule", onBack, banner) {
        items(config.schedules, key = { it.id }) { s ->
            ScheduleCard(
                schedule = s,
                onChange = edit?.let { e -> { change -> e { it.updateSchedule(s.id, change) } } },
                onToggleDay = { day -> edit?.invoke { it.toggleScheduleDay(s.id, day) } },
                onDelete = { edit?.invoke { it.removeSchedule(s.id) } },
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
        if (edit != null) {
            item {
                FilledTonalButton(
                    onClick = {
                        edit { it.addSchedule(DaySchedule(UUID.randomUUID().toString(), 8 * 60, 0, emptySet())) }
                    },
                ) { Text("Add schedule") }
            }
        }
    }
}

private enum class Editing { WAKE, SLEEP }

@Composable
private fun ScheduleCard(
    schedule: DaySchedule,
    /** Null while settings are locked: the card is then read-only. */
    onChange: (((DaySchedule) -> DaySchedule) -> Unit)?,
    onToggleDay: (Weekday) -> Unit,
    onDelete: () -> Unit,
) {
    val enabled = onChange != null
    var editing by rememberSaveable { mutableStateOf<Editing?>(null) }

    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TimeColumn("Wake", schedule.wakeMinute, note = null, enabled) { editing = Editing.WAKE }
                TimeColumn(
                    "Sleep",
                    schedule.sleepMinute,
                    note = if (schedule.sleepMinute <= schedule.wakeMinute) "next day" else null,
                    enabled,
                ) { editing = Editing.SLEEP }
            }
            DayToggles(schedule.days, onToggleDay, enabled = enabled)
            if (enabled) TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.End)) { Text("Delete") }
        }
    }

    if (onChange == null) return
    editing?.let { which ->
        TimePickerDialog(
            title = if (which == Editing.WAKE) "Wake up" else "Go to sleep",
            initialMinute = if (which == Editing.WAKE) schedule.wakeMinute else schedule.sleepMinute,
            onDismiss = { editing = null },
            onConfirm = { minute ->
                editing = null
                onChange {
                    val updated = if (which == Editing.WAKE) it.copy(wakeMinute = minute) else it.copy(sleepMinute = minute)
                    // Wake and sleep must differ (spec §3.1); an equal pair is dropped.
                    if (updated.wakeMinute != updated.sleepMinute) updated else it
                }
            },
        )
    }
}

@Composable
private fun TimeColumn(label: String, minute: Int, note: String?, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onClick, enabled = enabled) {
            Text(formatMinuteOfDay(minute), style = MaterialTheme.typography.displaySmall)
        }
        Text(note ?: " ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
