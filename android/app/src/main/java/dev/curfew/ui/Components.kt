package dev.curfew.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.curfew.core.Clock
import dev.curfew.core.TrustedTime
import dev.curfew.core.Weekday
import kotlinx.coroutines.delay
import java.time.Instant
import kotlin.time.Duration

/** The trusted time, refreshed every [period], but only while the screen is visible. */
@Composable
fun rememberNow(period: Duration): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(TrustedTime.now(), lifecycle, period) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = TrustedTime.now()
                delay(period)
            }
        }
    }
}

/** A full [Clock] reading, refreshed every [period] while the screen is visible. */
@Composable
fun rememberClock(period: Duration): Clock {
    val context = LocalContext.current
    val now by rememberNow(period)
    return remember(now) { TrustedTime.clock(context) }
}

/** Seven round toggles, Monday first, like the Clock app's alarm days. */
@Composable
fun DayToggles(
    selected: Set<Weekday>,
    onToggle: (Weekday) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (day in 1..7) {
            val on = day in selected
            Surface(
                onClick = { onToggle(day) },
                enabled = enabled,
                shape = CircleShape,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(dayNarrow(day), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
    title: String,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (minuteOfDay: Int) -> Unit,
) {
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val state = rememberTimePickerState(initialMinute / 60, initialMinute % 60, is24h)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
