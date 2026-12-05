package dev.curfew.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.curfew.block.BlockerService
import dev.curfew.core.GroupStatus
import dev.curfew.core.TrustedTime
import dev.curfew.core.WindowEngine
import dev.curfew.curfew
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(onOpenSchedule: () -> Unit, onOpenGroups: () -> Unit) {
    val context = LocalContext.current
    val config by context.curfew.configRepository.config.collectAsStateWithLifecycle()

    var now by remember { mutableStateOf(TrustedTime.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = TrustedTime.now()
                delay(15_000)
            }
        }
    }

    var blockerOn by remember { mutableStateOf(BlockerService.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        blockerOn = BlockerService.isEnabled(context)
        onPauseOrDispose { }
    }

    val statuses = WindowEngine.statuses(config, now, TrustedTime.zone())

    ScreenScaffold("Curfew") {
        if (!blockerOn) item { BlockerOffCard() }
        items(statuses, key = { it.group.id }) { GroupStatusCard(it) }
        item {
            Card {
                ListItem(
                    modifier = Modifier.clickableRow(onOpenSchedule),
                    supportingContent = { Text("Wake and sleep times for each day") },
                ) { Text("Schedule") }
                ListItem(
                    modifier = Modifier.clickableRow(onOpenGroups),
                    supportingContent = { Text("Which apps are locked, and for how long") },
                ) { Text("Groups") }
            }
        }
    }
}

@Composable
private fun GroupStatusCard(status: GroupStatus) {
    val locked = status.locked
    Card(
        colors = if (locked) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(status.group.name, style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    locked -> "Locked until ${formatDayTime(status.lockedUntil!!)}"
                    status.nextLockAt != null -> "Unlocked · next lock ${formatDayTime(status.nextLockAt)}"
                    else -> "No locks scheduled"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            val apps = status.group.apps.size
            Text(
                "$apps app${if (apps == 1) "" else "s"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BlockerOffCard() {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Blocking is off", style = MaterialTheme.typography.titleMedium)
            Text(
                "Turn on Curfew in Accessibility settings. If its switch is greyed out, open App info, " +
                    "tap ⋮ → Allow restricted settings, then try again.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) { Text("Accessibility") }
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                }) { Text("App info") }
            }
        }
    }
}
