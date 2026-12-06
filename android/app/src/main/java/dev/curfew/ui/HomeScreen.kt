package dev.curfew.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.curfew.admin.AdminReceiver
import dev.curfew.block.BlockerService
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.data.UnlockKey
import dev.curfew.notify.NotificationSilencer
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun HomeScreen(
    state: AppState,
    clock: Clock,
    onArm: () -> Unit,
    onDiscardPending: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenGroups: () -> Unit,
    onOpenUnlock: () -> Unit,
    onOpenPauses: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Both can be switched off in Settings while Curfew is in the background.
    var blockerOn by remember { mutableStateOf(BlockerService.isEnabled(context)) }
    var adminOn by remember { mutableStateOf(AdminReceiver.isActive(context)) }
    var paired by remember { mutableStateOf(UnlockKey.isPaired()) }
    var notificationAccess by remember { mutableStateOf(NotificationSilencer.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        notificationAccess = NotificationSilencer.isEnabled(context)
        blockerOn = BlockerService.isEnabled(context)
        adminOn = AdminReceiver.isActive(context)
        paired = UnlockKey.isPaired()
        onPauseOrDispose { }
    }

    val locks = state.activeLocks(clock).associateBy { it.group.id }
    val unlocked = state.scheduledLocks(clock).map { it.group.id }.filter { it !in locks }.associateWith { id ->
        state.unlocks.filter { it.isLive(clock) && it.covers(id) }.maxOf { it.end(clock) }
    }
    val config = state.effective(clock)
    val statuses = state.statuses(clock).associateBy { it.group.id }
    val rows = config.groups.map { g ->
        GroupRow(
            id = g.id,
            name = g.name,
            lockedUntil = locks[g.id]?.until,
            unlockedUntil = unlocked[g.id],
            nextLockAt = statuses[g.id]?.nextLockAt,
            apps = g.apps.size,
            sites = g.domains.size,
        )
    } + locks.values.filter { config.group(it.group.id) == null }.map {
        // Deleted while its lock was running: it stays locked until the lock ends.
        GroupRow(it.group.id, it.group.name, it.until, null, null, it.group.apps.size, it.group.domains.size)
    }

    ScreenScaffold("Curfew") {
        if (!blockerOn) item { BlockerOffCard() }
        if (!adminOn) {
            item {
                MessageCard(
                    title = "Curfew can be force-stopped",
                    text = "Make Curfew a device admin app. Android then greys out its Force stop button, " +
                        "and won't uninstall it until you remove it from the device admin apps.",
                    warning = true,
                ) {
                    Button(onClick = { context.startActivity(AdminReceiver.activationIntent(context)) }) { Text("Protect") }
                }
            }
        }
        if (!paired && !state.armed) {
            item {
                MessageCard(
                    title = "Pair your laptop",
                    text = "Emergency unlocks need a code from your Mac. On the Mac, run `curfew pair`, " +
                        "then scan the QR code it shows. You can only pair in setup mode.",
                ) {
                    Button(onClick = {
                        scanPairingCode(context) { result ->
                            scope.launch {
                                val outcome = pairWith(result)
                                paired = UnlockKey.isPaired()
                                Toast.makeText(context, outcome, Toast.LENGTH_LONG).show()
                            }
                        }
                    }) { Text("Scan code") }
                }
            }
        }
        if (!state.armed) item { ArmCard(onArm, paired) }
        state.activePause(clock)?.let { pause ->
            item {
                MessageCard(
                    title = "Paused through ${formatLastDay(pause, clock.zone)}",
                    text = "Nothing is locked until the end of that day.",
                ) {
                    OutlinedButton(onClick = onOpenPauses) { Text("Manage pauses") }
                }
            }
        }
        if (config.silenceNotifications && !notificationAccess) {
            item {
                MessageCard(
                    title = "Notifications aren't silenced",
                    text = "Give Curfew notification access so locked apps' notifications wait until the lock ends. " +
                        "You can also switch silencing off in Settings.",
                    warning = true,
                ) {
                    Button(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                NotificationSilencer.component(context).flattenToString(),
                            ),
                        )
                    }) { Text("Allow") }
                }
            }
        }
        if (state.pending != null) {
            val canDiscard = state.canEdit(clock)
            item {
                MessageCard(
                    title = "Changes take effect at midnight",
                    text = "You changed your settings. Until midnight, today's settings stay in force." +
                        if (canDiscard) "" else " You can discard the changes once nothing is locked.",
                ) {
                    if (canDiscard) OutlinedButton(onClick = onDiscardPending) { Text("Discard changes") }
                }
            }
        }
        items(rows, key = { it.id }) { GroupStatusCard(it, clock.now) }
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
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenUnlock),
                    supportingContent = {
                        Text(
                            if (paired) "${state.unlocksLeft(clock)} of ${config.weeklyCap} left this week · needs your laptop"
                            else "Not available: no laptop paired",
                        )
                    },
                ) { Text("Emergency unlock") }
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenPauses),
                    supportingContent = { Text("Days off and holidays with nothing locked") },
                ) { Text("Pauses") }
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenSettings),
                    supportingContent = { Text("Emergency unlocks per week, notification silencing") },
                ) { Text("Settings") }
            }
        }
    }
}

private data class GroupRow(
    val id: String,
    val name: String,
    val lockedUntil: Instant?,
    /** End of an emergency unlock that is opening this group during a scheduled lock. */
    val unlockedUntil: Instant?,
    val nextLockAt: Instant?,
    val apps: Int,
    val sites: Int,
)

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
                    row.unlockedUntil != null -> "Emergency unlock until ${formatDayTime(row.unlockedUntil, now)}"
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
private fun ArmCard(onArm: () -> Unit, paired: Boolean) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    MessageCard(
        title = "Setup mode",
        text = "Changes apply immediately while you set things up. When your schedule is right, arm Curfew: " +
            "after that, settings can't be changed during a lock, and changes only take effect at midnight.",
    ) {
        OutlinedButton(onClick = { confirm = true }) { Text("Arm Curfew") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Arm Curfew?") },
            text = {
                Text(
                    "From now on you can only change settings outside a lock, and every change waits " +
                        "until midnight. The only way back to setup mode is to uninstall Curfew." +
                        if (paired) "" else "\n\nYou haven't paired a laptop, so you won't have emergency unlocks.",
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

/** A notice with its actions underneath; a [warning] is something the user should fix. */
@Composable
private fun MessageCard(title: String, text: String, warning: Boolean = false, actions: @Composable RowScope.() -> Unit) {
    val color = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    Card(colors = CardDefaults.cardColors(containerColor = color)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}

@Composable
private fun BlockerOffCard() {
    val context = LocalContext.current
    MessageCard(
        title = "Blocking is off",
        text = "Turn on Curfew in Accessibility settings. If its switch is greyed out, open App info, " +
            "tap ⋮ → Allow restricted settings, then try again.",
        warning = true,
    ) {
        Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Accessibility") }
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }) { Text("App info") }
    }
}
