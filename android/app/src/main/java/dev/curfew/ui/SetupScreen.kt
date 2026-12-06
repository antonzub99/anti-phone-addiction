package dev.curfew.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.curfew.data.UnlockKey
import dev.curfew.notify.NotificationSilencer
import kotlinx.coroutines.launch

/** Everything Curfew needs from the phone, for the setup checklist and the home screen. */
data class SetupStatus(
    val blocking: Boolean,
    val admin: Boolean,
    val alerts: Boolean,
    val notificationAccess: Boolean,
    val paired: Boolean,
)

/**
 * Reads the setup status, again each time the screen comes back (it all changes in Settings) and
 * whenever [refreshKey] changes.
 */
@Composable
fun rememberSetupStatus(refreshKey: Int = 0): SetupStatus {
    val context = LocalContext.current
    fun read() = SetupStatus(
        blocking = BlockerService.isEnabled(context),
        admin = AdminReceiver.isActive(context),
        alerts = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        notificationAccess = NotificationSilencer.isEnabled(context),
        paired = UnlockKey.isPaired(),
    )
    var status by remember(refreshKey) { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        status = read()
        onPauseOrDispose { }
    }
    return status
}

/** The required setup steps done so far, out of [REQUIRED_STEPS]. Pairing is optional. */
fun SetupStatus.requiredDone(silencing: Boolean): Int =
    listOf(blocking, admin, alerts && (notificationAccess || !silencing)).count { it }

const val REQUIRED_STEPS = 3

/**
 * The setup checklist (§11): the permissions Curfew needs, pairing the laptop, a look at the
 * schedule, then arming. Shown from the home screen until Curfew is armed.
 */
@Composable
fun SetupScreen(
    state: AppState,
    onArm: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenGroups: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Pairing finishes after the scanner has returned, so it bumps this to re-read the status.
    var refresh by remember { mutableIntStateOf(0) }
    val s = rememberSetupStatus(refresh)
    val silencing = state.active.silenceNotifications
    val askAlerts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    ScreenScaffold("Set up Curfew", onBack) {
        item {
            Step(
                title = "1. Turn on blocking",
                text = "Switch Curfew on in Accessibility settings. If the switch is greyed out, open App info, " +
                    "tap ⋮ → Allow restricted settings, then try again.",
                done = s.blocking,
            ) {
                Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Accessibility") }
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                }) { Text("App info") }
            }
        }
        item {
            Step(
                title = "2. Protect Curfew",
                text = "Make Curfew a device admin app, so it can't be force-stopped or uninstalled on impulse.",
                done = s.admin,
            ) {
                Button(onClick = { context.startActivity(AdminReceiver.activationIntent(context)) }) { Text("Protect") }
            }
        }
        item {
            Step(
                title = "3. Notifications",
                text = "Allow Curfew to warn you if blocking is ever switched off" +
                    if (silencing) ", and to hold back locked apps' notifications until a lock ends." else ".",
                done = s.alerts && (s.notificationAccess || !silencing),
            ) {
                if (!s.alerts) Button(onClick = { askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow alerts") }
                if (silencing && !s.notificationAccess) {
                    OutlinedButton(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                NotificationSilencer.component(context).flattenToString(),
                            ),
                        )
                    }) { Text("Allow access") }
                }
            }
        }
        item {
            Step(
                title = "4. Pair your laptop (optional)",
                text = "Emergency unlocks need a code from your Mac. On the Mac, run `curfew pair`, then scan the " +
                    "QR code it shows. Only possible before arming.",
                done = s.paired,
            ) {
                Button(onClick = {
                    scanPairingCode(context) { result ->
                        scope.launch {
                            val outcome = pairWith(result)
                            refresh++
                            Toast.makeText(context, outcome, Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("Scan code") }
            }
        }
        item {
            Step(
                title = "5. Check your schedule",
                text = "Your wake and sleep times, and which apps and websites each group locks.",
                done = null,
            ) {
                OutlinedButton(onClick = onOpenSchedule) { Text("Schedule") }
                OutlinedButton(onClick = onOpenGroups) { Text("Groups") }
            }
        }
        item { ArmStep(onArm, s, silencing) }
    }
}

@Composable
private fun ArmStep(onArm: () -> Unit, status: SetupStatus, silencing: Boolean) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Step(
        title = "6. Arm Curfew",
        text = "Until now, changes apply immediately. Once armed, settings can't be changed during a lock, " +
            "and changes only take effect at midnight.",
        done = null,
    ) {
        Button(onClick = { confirm = true }) { Text("Arm Curfew") }
    }
    if (confirm) {
        val missing = buildList {
            if (status.requiredDone(silencing) < REQUIRED_STEPS) add("Steps 1–3 aren't all done, so Curfew isn't fully protected yet.")
            if (!status.paired) add("You haven't paired a laptop, so you won't have emergency unlocks.")
        }
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Arm Curfew?") },
            text = {
                Text(
                    (
                        listOf(
                            "From now on you can only change settings outside a lock, and every change waits until " +
                                "midnight. The only way back to setup mode is to uninstall Curfew.",
                        ) + missing
                        ).joinToString("\n\n"),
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

/** A checklist step; [done] null means it has no done state (a review or a final action). */
@Composable
private fun Step(title: String, text: String, done: Boolean?, actions: @Composable RowScope.() -> Unit) {
    Card(
        colors = if (done == true) CardDefaults.cardColors() else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (done == true) "$title  ✓" else title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (done != true) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        }
    }
}
