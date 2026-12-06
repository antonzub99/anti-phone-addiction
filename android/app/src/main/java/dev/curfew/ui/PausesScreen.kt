package dev.curfew.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

/** "9 Dec 2026", or "9 Dec 2026 – 11 Dec 2026": the whole days [pause] covers, in the phone's time zone. */
fun formatPauseDays(pause: Pause, zone: ZoneId): String {
    val first = dateFormat.format(pause.interval.start.atZone(zone).toLocalDate())
    val last = formatLastDay(pause, zone)
    return if (first == last) first else "$first – $last"
}

/** The pause ends at the midnight after its last day. */
fun formatLastDay(pause: Pause, zone: ZoneId): String =
    dateFormat.format(pause.interval.end.minusMillis(1).atZone(zone).toLocalDate())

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
    var picking by rememberSaveable { mutableStateOf(false) }
    var ending by rememberSaveable { mutableStateOf<String?>(null) }

    val banner = if (canAdd) null else "You can book a pause once nothing is locked. Cancelling works at any time."
    ScreenScaffold("Pauses", onBack, banner) {
        item {
            Text(
                "A pause is for holidays and days off: nothing is locked on those days." +
                    if (state.armed) " Book it at least a day ahead." else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.pauses.isEmpty()) item { Text("No pauses booked.") }
        items(state.pauses, key = { it.id }) { pause -> PauseCard(pause, clock, onEnd = { ending = pause.id }) }
        if (canAdd) item { FilledTonalButton(onClick = { picking = true }) { Text("Add pause") } }
    }

    if (picking) {
        PauseDatePicker(
            earliest = state.earliestPauseStart(clock),
            onDismiss = { picking = false },
            onConfirm = { start, end ->
                picking = false
                onAdd(start, end)
            },
        )
    }

    // Ending a pause can't be taken back once armed (a new one needs a day's notice), so ask first.
    state.pauses.firstOrNull { it.id == ending }?.let { pause ->
        val running = clock.now in pause.interval
        AlertDialog(
            onDismissRequest = { ending = null },
            title = { Text(if (running) "End this pause now?" else "Cancel this pause?") },
            text = {
                Text(
                    (if (running) "Your locks apply again straight away." else "Your locks will apply on those days.") +
                        if (state.armed) " A new pause has to be booked at least a day ahead." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    ending = null
                    onEnd(pause.id)
                }) { Text(if (running) "End pause" else "Cancel pause") }
            },
            dismissButton = { TextButton(onClick = { ending = null }) { Text("Keep it") } },
        )
    }
}

@Composable
private fun PauseCard(pause: Pause, clock: Clock, onEnd: () -> Unit) {
    val running = clock.now in pause.interval
    Card {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(formatPauseDays(pause, clock.zone), style = MaterialTheme.typography.titleMedium)
                if (running) {
                    Text("Running now", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = onEnd) { Text(if (running) "End now" else "Cancel") }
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
