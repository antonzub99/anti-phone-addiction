package dev.curfew.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.UnlockCode
import dev.curfew.data.UnlockKey
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import kotlin.time.Duration.Companion.seconds

/** Marks "every locked group" in the group choice, which is saved as a string. */
private const val ALL_GROUPS = "*"
private const val CHALLENGE_MILLIS = 5 * 60_000L
private const val ATTEMPTS = 3
private const val EXPIRED = "The code expired. Get a new one."
private const val KEY_FAILED = "Curfew couldn't check the code: the phone's key store didn't answer. Get a new code and try again."

/**
 * Emergency unlock (§8.2): pick a locked group, get a challenge, run `curfew unlock` on the
 * laptop, type the answer back. The challenge lives only on this screen: leaving it, letting it
 * expire or three wrong answers mean starting over with a new one.
 */
@Composable
fun UnlockScreen(
    state: AppState,
    clock: Clock,
    initialGroup: String?,
    onGrant: (groupId: String?, minutes: Int) -> Unit,
    onBack: () -> Unit,
) {
    val paired = remember { UnlockKey.isPaired() }
    val locks = state.activeLocks(clock).sortedBy { it.group.name }
    val left = state.unlocksLeft(clock)
    val cap = state.effective(clock).weeklyCap

    var picked by rememberSaveable { mutableStateOf(initialGroup ?: ALL_GROUPS) }
    // While choosing, a picked group that has unlocked on its own falls back to "all".
    val choice = picked.takeIf { id -> id == ALL_GROUPS || locks.any { it.group.id == id } } ?: ALL_GROUPS
    var challenge by rememberSaveable { mutableStateOf<String?>(null) }
    var issuedAt by rememberSaveable { mutableLongStateOf(0L) }
    var attemptsLeft by rememberSaveable { mutableIntStateOf(ATTEMPTS) }
    var answer by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    // Elapsed time, so changing the phone's clock can't keep a challenge alive.
    fun remainingMillis() = CHALLENGE_MILLIS - (SystemClock.elapsedRealtime() - issuedAt)

    fun close(why: String?) {
        challenge = null
        answer = ""
        message = why
    }

    // Ticks once a second, only while visible, for the challenge countdown.
    rememberNow(1.seconds).value
    val remaining = remainingMillis().coerceAtLeast(0)
    val expired = challenge != null && remaining == 0L
    LaunchedEffect(expired, locks.isEmpty()) {
        when {
            challenge == null -> Unit
            locks.isEmpty() -> close(null)
            expired -> close(EXPIRED)
        }
    }

    fun newChallenge() {
        // From here on the challenge is for exactly what was chosen. If that group's lock ends
        // while the code is being typed, the answer must not open the other groups instead.
        picked = choice
        val nonce = ByteArray(UnlockCode.NONCE_BYTES).also(SecureRandom()::nextBytes)
        challenge = UnlockCode.challenge(nonce)
        issuedAt = SystemClock.elapsedRealtime()
        attemptsLeft = ATTEMPTS
        answer = ""
        message = null
    }

    fun submit() {
        val nonce = challenge?.let(UnlockCode::parseChallenge) ?: return
        if (remainingMillis() <= 0) return close(EXPIRED)
        val minutes = try {
            UnlockCode.verify(nonce, answer, UnlockKey.mac)
        } catch (_: GeneralSecurityException) {
            return close(KEY_FAILED)
        } catch (_: ProviderException) {
            return close(KEY_FAILED)
        }
        if (minutes == null) {
            attemptsLeft--
            answer = ""
            if (attemptsLeft == 0) {
                close("Too many wrong codes. Get a new one.")
            } else {
                message = "That code doesn't match. $attemptsLeft ${if (attemptsLeft == 1) "try" else "tries"} left."
            }
            return
        }
        val target = picked.takeIf { it != ALL_GROUPS }
        if (!state.canUnlock(clock, target)) return close("That isn't locked any more, so no unlock was used.")
        onGrant(target, minutes)
        close("Unlocked for ${formatDuration(minutes)}.")
    }

    ScreenScaffold("Emergency unlock", onBack) {
        item {
            Text(
                "$left of $cap unlocks left this week. Each one needs a code from your laptop.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        message?.let { item { Card { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) } } }
        when {
            !paired -> item {
                Text(
                    "No laptop is paired, so emergency unlocks aren't available. Pairing is only possible " +
                        "in setup mode.",
                )
            }
            locks.isEmpty() -> item { Text("Nothing is locked right now.") }
            left == 0 && challenge == null -> item {
                Text(
                    if (cap == 0) "Emergency unlocks are switched off: the weekly number is set to 0 in Settings."
                    else "You've used all of this week's unlocks. They reset on Monday.",
                )
            }
            challenge == null -> {
                item { Text("Unlock", style = MaterialTheme.typography.titleMedium) }
                item { GroupChoice("All locked groups", choice == ALL_GROUPS) { picked = ALL_GROUPS } }
                locks.forEach { lock ->
                    item(key = lock.group.id) {
                        GroupChoice(
                            "${lock.group.name} · locked until ${formatDayTime(lock.until, clock.now)}",
                            choice == lock.group.id,
                        ) { picked = lock.group.id }
                    }
                }
                item { Button(onClick = ::newChallenge) { Text("Get code") } }
            }
            else -> {
                val code = challenge.orEmpty()
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("On your Mac, run:", style = MaterialTheme.typography.bodyMedium)
                            SelectionContainer {
                                Text("curfew unlock $code", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "Add -m 30 for 30 minutes. Code valid for " +
                                    "%d:%02d.".format(remaining / 60_000, (remaining / 1000) % 60),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = answer,
                        onValueChange = { answer = it.uppercase() },
                        label = { Text("Code from your Mac") },
                        placeholder = { Text("XXXX-XXXX-XXXX") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::submit, enabled = answer.count { it.isLetterOrDigit() } >= 12) { Text("Unlock") }
                        TextButton(onClick = { close(null) }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupChoice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
