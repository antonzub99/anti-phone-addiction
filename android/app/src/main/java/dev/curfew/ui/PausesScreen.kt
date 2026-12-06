package dev.curfew.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.Pause
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** Pauses (§6): whole days with nothing locked, booked ahead, cancellable at any time. */
@Composable
fun PausesScreen(
    state: AppState,
    clock: Clock,
    onAdd: (start: LocalDate, end: LocalDate) -> Unit,
    onEnd: (id: String) -> Unit,
    onBack: () -> Unit,
) {
    val canAdd = state.canEdit(clock)
    val earliest = state.earliestPauseStart(clock)
    var picking by rememberSaveable { mutableStateOf(false) }

    val banner = if (canAdd) null else "Pauses can be booked once nothing is locked. Cancelling works at any time."
    ScreenScaffold("Pauses", onBack, banner) {
        item {
            Text(
                "Nothing is locked during a pause: for holidays or days off. " +
                    (if (state.armed) "Book it at least a day ahead. " else "") +
                    "You can cancel or end it at any time.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.pauses.isEmpty()) item { Text("No pauses booked.") }
        items(state.pauses, key = { it.id }) { pause -> PauseCard(pause, clock, onEnd) }
        if (canAdd) item { FilledTonalButton(onClick = { picking = true }) { Text("Add pause") } }
    }

    if (picking) {
        PauseDatePicker(
            earliest = earliest,
            onDismiss = { picking = false },
            onConfirm = { start, end ->
                picking = false
                onAdd(start, end)
            },
        )
    }
}

@Composable
private fun PauseCard(pause: Pause, clock: Clock, onEnd: (String) -> Unit) {
    val start = pause.interval.start.atZone(clock.zone).toLocalDate()
    // The pause ends at the midnight after its last day.
    val last = pause.interval.end.minusMillis(1).atZone(clock.zone).toLocalDate()
    val running = clock.now in pause.interval
    Card {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (start == last) dateFormat.format(start) else "${dateFormat.format(start)} – ${dateFormat.format(last)}") +
                    if (running) "\nRunning now" else "",
                Modifier.weight(1f),
            )
            TextButton(onClick = { onEnd(pause.id) }) { Text(if (running) "End now" else "Cancel") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PauseDatePicker(earliest: LocalDate, onDismiss: () -> Unit, onConfirm: (LocalDate, LocalDate) -> Unit) {
    // The picker works in UTC midnights.
    val earliestUtc = earliest.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val state = rememberDateRangePickerState(
        initialDisplayedMonthMillis = earliestUtc,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= earliestUtc
            override fun isSelectableYear(year: Int) = year >= earliest.year
        },
    )
    fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val start = state.selectedStartDateMillis
            TextButton(
                onClick = { if (start != null) onConfirm(date(start), date(state.selectedEndDateMillis ?: start)) },
                enabled = start != null,
            ) { Text("Book") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DateRangePicker(state, Modifier.weight(1f))
    }
}
