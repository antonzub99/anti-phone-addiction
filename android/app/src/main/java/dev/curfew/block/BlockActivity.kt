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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.curfew.core.TrustedTime
import dev.curfew.ui.CurfewTheme
import dev.curfew.ui.formatTime
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/** Full-screen cover shown over a blocked app. Leaving it always goes to the home screen. */
class BlockActivity : ComponentActivity() {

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
                BlockScreen(groupName, until, onGoHome = ::goHome, onExpired = ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readExtras(intent)
    }

    private fun readExtras(intent: Intent) {
        groupName = intent.getStringExtra(EXTRA_GROUP).orEmpty()
        until = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_UNTIL, 0))
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_GROUP = "group"
        private const val EXTRA_UNTIL = "until"

        fun show(context: Context, groupName: String, until: Instant) {
            context.startActivity(
                Intent(context, BlockActivity::class.java)
                    .putExtra(EXTRA_GROUP, groupName)
                    .putExtra(EXTRA_UNTIL, until.toEpochMilli())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }
    }
}

@Composable
private fun BlockScreen(groupName: String, until: Instant, onGoHome: () -> Unit, onExpired: () -> Unit) {
    var remaining by remember(until) { mutableStateOf(Duration.between(TrustedTime.now(), until)) }
    LaunchedEffect(until) {
        while (true) {
            remaining = Duration.between(TrustedTime.now(), until)
            if (remaining.isNegative || remaining.isZero) {
                onExpired()
                break
            }
            delay(1_000)
        }
    }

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
            Spacer(Modifier.height(48.dp))
            Button(onClick = onGoHome) { Text("Go home") }
        }
    }
}

private fun formatCountdown(d: Duration): String {
    val s = d.seconds.coerceAtLeast(0)
    return "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}
