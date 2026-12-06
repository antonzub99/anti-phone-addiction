package dev.curfew.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.curfew.core.Config
import dev.curfew.notify.NotificationSilencer

private const val MAX_WEEKLY_UNLOCKS = 14

/** Emergency-unlock cap and notification silencing; both follow the edit rules (§4). */
@Composable
fun SettingsScreen(config: Config, edit: Edit?, banner: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    var notificationAccess by remember { mutableStateOf(NotificationSilencer.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        notificationAccess = NotificationSilencer.isEnabled(context)
        onPauseOrDispose { }
    }

    ScreenScaffold("Settings", onBack, banner) {
        item {
            Card {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Emergency unlocks per week", style = MaterialTheme.typography.titleMedium)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FilledTonalIconButton(
                            onClick = { edit?.invoke { it.copy(weeklyCap = (it.weeklyCap - 1).coerceAtLeast(0)) } },
                            enabled = edit != null && config.weeklyCap > 0,
                        ) { Text("−", style = MaterialTheme.typography.titleLarge) }
                        Text("${config.weeklyCap}", style = MaterialTheme.typography.headlineSmall)
                        FilledTonalIconButton(
                            onClick = { edit?.invoke { it.copy(weeklyCap = (it.weeklyCap + 1).coerceAtMost(MAX_WEEKLY_UNLOCKS)) } },
                            enabled = edit != null && config.weeklyCap < MAX_WEEKLY_UNLOCKS,
                        ) { Text("+", style = MaterialTheme.typography.titleLarge) }
                    }
                    Text(
                        "The count resets every Monday.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            Card {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Silence notifications during locks", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Switch(
                            checked = config.silenceNotifications,
                            onCheckedChange = { on -> edit?.invoke { it.copy(silenceNotifications = on) } },
                            enabled = edit != null,
                        )
                    }
                    Text(
                        "Notifications from locked apps are held back and come back when the lock ends.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (config.silenceNotifications && !notificationAccess) {
                        Text("Needs notification access.", color = MaterialTheme.colorScheme.error)
                        FilledTonalButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                                    .putExtra(
                                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                        NotificationSilencer.component(context).flattenToString(),
                                    ),
                            )
                        }) { Text("Allow") }
                    }
                }
            }
        }
    }
}
