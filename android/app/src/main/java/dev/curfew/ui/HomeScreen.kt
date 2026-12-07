package dev.curfew.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.curfew.admin.AdminReceiver
import dev.curfew.bank.BankMode
import dev.curfew.block.BlockerService
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.notify.NotificationSilencer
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
    onOpenSetup: () -> Unit,
    onOpenStats: () -> Unit,
) {
    val context = LocalContext.current

    // Both can be switched off in Settings while Curfew is in the background. Bank mode switches
    // blocking off and on while Curfew may be in front, so read again when it starts or ends.
    val setup = rememberSetupStatus(refreshKey = if (state.bank == null) 0 else 1)
    var bankDialog by rememberSaveable { mutableStateOf(false) }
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
        // An overdue bank mode is being ended (CurfewApp): show the real blocking status meanwhile.
        val bank = state.bank?.takeIf { it.isLive(clock) }
        if (bank != null) {
            item {
                MessageCard(
                    title = "Bank mode: blocking is off",
                    text = "Blocking comes back on at ${formatTime(bank.end(clock))}. Until then, locked apps aren't blocked either.",
                ) {
                    Button(onClick = { BankMode.end(context) }) { Text("Turn blocking back on") }
                }
            }
        } else if (!setup.blocking) {
            item { BlockerOffCard() }
        }
        if (!state.armed) {
            val done = setup.requiredDone(config.silenceNotifications)
            item {
                MessageCard(
                    title = "Finish setting up",
                    text = "$done of $REQUIRED_STEPS steps done. Until you arm Curfew, changes apply immediately.",
                ) {
                    Button(onClick = onOpenSetup) { Text("Continue setup") }
                }
            }
        } else if (!setup.admin) {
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
        if (state.armed && config.silenceNotifications && !setup.notificationAccess) {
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
                            if (setup.paired) "${state.unlocksLeft(clock)} of ${config.weeklyCap} left this week · needs your laptop"
                            else "Not available: no laptop paired",
                        )
                    },
                ) { Text("Emergency unlock") }
                if (setup.blocking && bank == null) {
                    ListItem(
                        modifier = Modifier.clickable { bankDialog = true },
                        supportingContent = { Text("Blocking off for ${BankMode.LENGTH.toMinutes()} minutes, for banking apps that won't run alongside Curfew") },
                    ) { Text("Bank mode") }
                }
                ListItem(
                    modifier = Modifier.clickable(onClick = onOpenStats),
                    supportingContent = { Text("Blocked attempts, unlocks, your streak") },
                ) { Text("Stats") }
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
    if (bankDialog) BankModeDialog(onDismiss = { bankDialog = false })
}

/** Confirms bank mode, or explains the one-time setup it needs. */
@Composable
private fun BankModeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val available = BankMode.isAvailable(context)
    val minutes = BankMode.LENGTH.toMinutes()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (available) "Switch blocking off for $minutes minutes?" else "Bank mode needs a one-time setup") },
        text = {
            Text(
                if (available) {
                    "For banking apps that refuse to run while Curfew is on. Until blocking comes back on, locked " +
                        "apps aren't blocked either. Each use shows in Stats, but doesn't end your streak."
                } else {
                    "Curfew needs permission to switch its blocking back on by itself. Connect the phone to your Mac " +
                        "with USB debugging on, and run `make grant` in the Curfew folder."
                },
            )
        },
        confirmButton = {
            if (available) {
                TextButton(onClick = {
                    onDismiss()
                    BankMode.start(context)
                    // Straight to the home screen, to open the banking app.
                    context.startActivity(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }) { Text("Start") }
            } else {
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = { if (available) TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
