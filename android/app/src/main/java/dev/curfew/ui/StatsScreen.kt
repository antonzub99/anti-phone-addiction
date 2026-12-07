package dev.curfew.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.Event
import dev.curfew.core.EventType
import dev.curfew.core.StatsCalculator
import dev.curfew.curfew
import java.time.Instant

/** Stats (§10): today's attempts, unlocks, the streak, when the urges hit, and the tamper log. */
@Composable
fun StatsScreen(state: AppState, clock: Clock, onBack: () -> Unit) {
    val context = LocalContext.current
    var hourDays by rememberSaveable { mutableIntStateOf(7) }
    // Re-read on every clock tick (15 s) while the screen is open: the file is small.
    val events by produceState<List<Event>?>(null, clock.now) { value = context.curfew.eventLog.read(clock.now) }
    val installed = remember {
        Instant.ofEpochMilli(context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime)
    }
    val loaded = events ?: return ScreenScaffold("Stats", onBack) { }
    val stats = StatsCalculator.compute(loaded, state.unlockHistory, clock, installed, hourDays)
    val config = state.effective(clock)

    ScreenScaffold("Stats", onBack) {
        item {
            StatCard("Today") {
                Text(
                    "${stats.blockedToday} blocked ${if (stats.blockedToday == 1) "attempt" else "attempts"}",
                    style = MaterialTheme.typography.headlineMedium,
                )
                stats.blockedTodayByTarget.take(5).forEach { (target, count) ->
                    Text("${targetLabel(context, target)} · $count", style = MaterialTheme.typography.bodyMedium)
                }
                if (stats.blockedTodayByGroup.size > 1) {
                    Text(
                        stats.blockedTodayByGroup.joinToString(" · ") { (id, n) -> "${config.group(id)?.name ?: "Deleted group"} $n" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            StatCard("Streak") {
                Text("${stats.streakDays} ${if (stats.streakDays == 1) "day" else "days"}", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "In a row without an emergency unlock or getting around Curfew.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            StatCard("Emergency unlocks") {
                Text("Today: ${stats.unlocksToday}")
                Text("This week: ${stats.unlocksThisWeek} of ${config.weeklyCap}")
                Text("This month: ${stats.unlocksThisMonth}")
                Text("Last 90 days: ${stats.unlocksAll}")
                Text(
                    "Bank mode this week: ${stats.bankModeThisWeek}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            StatCard("When the urges hit") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 30).forEach { days ->
                        FilterChip(selected = hourDays == days, onClick = { hourDays = days }, label = { Text("$days days") })
                    }
                }
                HourChart(stats.attemptsByHour)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("00", "06", "12", "18", "24").forEach {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "Blocked attempts by hour of day.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            StatCard("Getting around Curfew") {
                if (stats.tamper.isEmpty()) {
                    Text("Nothing in the last 90 days.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                stats.tamper.take(20).forEach { e ->
                    Text("${formatDayTime(e.at, clock.now)} · ${describe(e.type)}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun StatCard(title: String, content: @Composable () -> Unit) {
    Card {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun HourChart(counts: List<Int>) {
    val bar = MaterialTheme.colorScheme.primary
    // Cards are surfaceContainerHighest, so the empty-hour track needs its own faint colour.
    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
    val max = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val peak = counts.indexOf(counts.max())
    Canvas(
        Modifier.fillMaxWidth().height(96.dp).semantics {
            contentDescription = if (counts.all { it == 0 }) "No blocked attempts" else "Most attempts around $peak:00"
        },
    ) {
        val slot = size.width / counts.size
        val width = slot * 0.7f
        counts.forEachIndexed { hour, n ->
            val x = hour * slot + (slot - width) / 2
            drawRoundRect(track, Offset(x, 0f), Size(width, size.height), CornerRadius(4f))
            val h = size.height * n / max
            if (n > 0) drawRoundRect(bar, Offset(x, size.height - h), Size(width, h), CornerRadius(4f))
        }
    }
}

/** An app's name for a package, or the website as is. */
private fun targetLabel(context: android.content.Context, target: String): String =
    appLabel(context, target).takeIf { it.installed }?.label ?: target

private fun describe(type: EventType): String = when (type) {
    EventType.SETTINGS_PAGE_BLOCKED -> "Opened a locked settings page"
    EventType.CLOCK_CHANGED -> "Changed the clock during a lock"
    EventType.TIME_ZONE_CHANGED -> "Changed the time zone during a lock"
    EventType.BLOCKING_SWITCHED_OFF -> "Switched blocking off"
    EventType.ADMIN_DEACTIVATED -> "Removed Curfew's device admin protection"
    EventType.BLOCKED_APP, EventType.BLOCKED_SITE -> "Blocked attempt"
    EventType.BANK_MODE -> "Bank mode"
}
