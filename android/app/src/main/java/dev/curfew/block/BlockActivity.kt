package dev.curfew.block

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.curfew.core.TrustedTime
import dev.curfew.curfew
import dev.curfew.data.UnlockKey
import dev.curfew.ui.CurfewTheme
import dev.curfew.ui.MainActivity
import dev.curfew.ui.rememberClock
import dev.curfew.ui.formatTime
import dev.curfew.ui.rememberNow
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Full-screen cover shown over a blocked app. Leaving it always goes to the home screen. */
class BlockActivity : ComponentActivity() {

    private var groupId by mutableStateOf("")
    private var groupName by mutableStateOf("")
    private var until by mutableStateOf(Instant.EPOCH)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readExtras(intent)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        setContent {
            CurfewTheme {
                val state = curfew.stateRepository.state.collectAsStateWithLifecycle().value
                val clock = rememberClock(1.minutes)
                // Without a paired laptop there are no emergency unlocks to offer.
                val paired = remember { UnlockKey.isPaired() }
                // Read when this block is shown; its own attempt was logged just before.
                val attemptsToday by produceState<Int?>(null, until) {
                    val clock = TrustedTime.clock(this@BlockActivity)
                    value = curfew.eventLog.read(clock.now).count {
                        !it.type.isTamper && it.at.atZone(clock.zone).toLocalDate() == clock.today
                    }
                }
                BlockScreen(
                    groupName,
                    until,
                    attemptsToday = attemptsToday,
                    unlocksLeft = state?.takeIf { paired }?.unlocksLeft(clock),
                    weeklyCap = state?.effective(clock)?.weeklyCap,
                    onGoHome = ::goHome,
                    onEmergencyUnlock = {
                        startActivity(MainActivity.unlockIntent(this, groupId))
                        finish()
                    },
                    onExpired = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Keep it as the activity's intent too, so a recreation (rotation, theme change) re-reads this lock.
        setIntent(intent)
        readExtras(intent)
    }

    private fun readExtras(intent: Intent) {
        groupId = intent.getStringExtra(EXTRA_GROUP_ID).orEmpty()
        groupName = intent.getStringExtra(EXTRA_GROUP).orEmpty()
        until = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_UNTIL, 0))
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_GROUP_ID = "group_id"
        private const val EXTRA_GROUP = "group"
        private const val EXTRA_UNTIL = "until"

        fun show(context: Context, groupId: String, groupName: String, until: Instant) {
            context.startActivity(
                Intent(context, BlockActivity::class.java)
                    .putExtra(EXTRA_GROUP_ID, groupId)
                    .putExtra(EXTRA_GROUP, groupName)
                    .putExtra(EXTRA_UNTIL, until.toEpochMilli())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }
}

@Composable
private fun BlockScreen(
    groupName: String,
    until: Instant,
    attemptsToday: Int?,
    unlocksLeft: Int?,
    weeklyCap: Int?,
    onGoHome: () -> Unit,
    onEmergencyUnlock: () -> Unit,
    onExpired: () -> Unit,
) {
    val now by rememberNow(1.seconds)
    val remaining = Duration.between(now, until)
    val expired = !now.isBefore(until)
    LaunchedEffect(expired) { if (expired) onExpired() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(groupName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(
                "Locked until ${formatTime(until)}",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                formatCountdown(remaining),
                fontSize = 48.sp,
                fontWeight = FontWeight.Light,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (attemptsToday != null && attemptsToday > 0) {
                Text(
                    "Attempt $attemptsToday today",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(48.dp))
            Button(onClick = onGoHome) { Text("Go home") }
            if (unlocksLeft != null && weeklyCap != null) {
                Spacer(Modifier.height(24.dp))
                // Deliberately quiet: it's there for real emergencies.
                TextButton(onClick = onEmergencyUnlock) {
                    Text(
                        "Emergency unlock · $unlocksLeft of $weeklyCap left this week",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatCountdown(d: Duration): String {
    val s = d.seconds.coerceAtLeast(0)
    return "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}
