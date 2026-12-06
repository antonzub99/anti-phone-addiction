package dev.curfew.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.curfew.admin.AdminReceiver
import dev.curfew.block.BlockerService
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.WindowEngine
import java.time.Instant

@Composable
fun HomeScreen(
    state: AppState,
    clock: Clock,
    onArm: () -> Unit,
    onDiscardPending: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenGroups: () -> Unit,
) {
    val context = LocalContext.current

    // Both can be switched off in Settings while Curfew is in the background.
    var blockerOn by remember { mutableStateOf(BlockerService.isEnabled(context)) }
    var adminOn by remember { mutableStateOf(AdminReceiver.isActive(context)) }
    LifecycleResumeEffect(Unit) {
        blockerOn = BlockerService.isEnabled(context)
        adminOn = AdminReceiver.isActive(context)
        onPauseOrDispose { }
    }

    val locks = state.activeLocks(clock).associateBy { it.group.id }
    val config = state.effective(clock.today)
    val rows = config.groups.map { g ->
        GroupRow(
            name = g.name,
            lockedUntil = locks[g.id]?.until,
            nextLockAt = WindowEngine.status(config, g, clock.now, clock.zone).nextLockAt,
            apps = g.apps.size,
            sites = g.domains.size,
        )
    } + locks.values.filter { config.group(it.group.id) == null }.map {
        // Deleted while its lock was running: it stays locked until the lock ends.
        GroupRow(it.group.name, it.until, null, it.group.apps.size, it.group.domains.size)
    }

    ScreenScaffold("Curfew") {
        if (!blockerOn) item { BlockerOffCard() }
        if (!adminOn) {
            item {
                WarningCard(
                    title = "Curfew can be force-stopped",
                    text = "Make Curfew a device admin. Android then greys out its Force stop button " +
                        "and won't uninstall it without deactivating it first.",
                    action = "Protect",
                ) { context.startActivity(AdminReceiver.activationIntent(context)) }
            }
        }
        if (!state.armed) item { ArmCard(onArm) }
        if (state.pending != null) {
            item {
                NoticeCard(
                    title = "Changes take effect at midnight",
                    text = "Your schedule and groups change tomorrow. Until then, today's settings stay in force.",
                    action = "Discard changes".takeIf { state.canEdit(clock) },
                    onAction = onDiscardPending,
                )
            }
        }
        items(rows, key = { it.name + it.lockedUntil }) { GroupStatusCard(it, clock.now) }
        item {
            Card {
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenSchedule),
                    supportingContent = { Text("Wake and sleep times for each day") },
                ) { Text("Schedule") }
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenGroups),
                    supportingContent = { Text("Which apps and websites are locked, and for how long") },
                ) { Text("Groups") }
            }
        }
    }
}

private data class GroupRow(val name: String, val lockedUntil: Instant?, val nextLockAt: Instant?, val apps: Int, val sites: Int)

@Composable
private fun GroupStatusCard(row: GroupRow, now: Instant) {
    Card(
        colors = if (row.lockedUntil != null) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    row.lockedUntil != null -> "Locked until ${formatDayTime(row.lockedUntil, now)}"
                    row.nextLockAt != null -> "Unlocked · next lock ${formatDayTime(row.nextLockAt, now)}"
                    else -> "No locks scheduled"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                "${row.apps} app${if (row.apps == 1) "" else "s"} · ${row.sites} site${if (row.sites == 1) "" else "s"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ArmCard(onArm: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    NoticeCard(
        title = "Setup mode",
        text = "Changes apply immediately while you set things up. When your schedule is right, arm Curfew: " +
            "after that, settings can't be changed during a lock, and changes only take effect the next day.",
        action = "Arm Curfew",
        onAction = { confirm = true },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Arm Curfew?") },
            text = {
                Text(
                    "From now on you can only change settings outside a lock, and every change waits " +
                        "until midnight. The only way back to setup mode is to uninstall Curfew.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onArm()
                }) { Text("Arm") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Not yet") } },
        )
    }
}

@Composable
private fun NoticeCard(title: String, text: String, action: String?, onAction: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (action != null) OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun WarningCard(title: String, text: String, action: String, onAction: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onAction) { Text(action) }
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
