package dev.curfew.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import dev.curfew.core.AppState
import dev.curfew.core.Clock
import dev.curfew.core.Config
import dev.curfew.curfew
import dev.curfew.data.StateRepository
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.seconds

@Serializable private data object Home : NavKey
@Serializable private data object Schedules : NavKey
@Serializable private data object Groups : NavKey
@Serializable private data class GroupEdit(val id: String) : NavKey
@Serializable private data class AppPicker(val groupId: String) : NavKey
@Serializable private data class Unlock(val groupId: String?) : NavKey
@Serializable private data object Pauses : NavKey
@Serializable private data object AppSettings : NavKey
@Serializable private data object Setup : NavKey
@Serializable private data object StatsKey : NavKey

/** Applies a settings change; null when settings can't be changed right now (§4). */
typealias Edit = ((Config) -> Config) -> Unit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val unlockGroup = intent.getStringExtra(EXTRA_UNLOCK_GROUP)
        val openUnlock = intent.hasExtra(EXTRA_UNLOCK_GROUP)
        setContent { CurfewTheme { CurfewNav(curfew.stateRepository, if (openUnlock) Unlock(unlockGroup.takeIf { it != "" }) else null) } }
    }

    companion object {
        private const val EXTRA_UNLOCK_GROUP = "unlock_group"

        /** Opens Curfew straight on the emergency-unlock screen for [groupId] (from the block screen). */
        fun unlockIntent(context: Context, groupId: String?): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_UNLOCK_GROUP, groupId.orEmpty())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}

/** Collects the state once and hands it down, so no screen ever sees a not-yet-loaded state. */
@Composable
private fun CurfewNav(repo: StateRepository, start: NavKey?) {
    val backStack = if (start != null) rememberNavBackStack(Home, start) else rememberNavBackStack(Home)
    val stored = repo.state.collectAsStateWithLifecycle().value ?: return
    val clock = rememberClock(15.seconds)
    // What the stored state means right now: the blocker only tidies it up at its next wake-up.
    val state = stored.settled(clock)
    val edit: Edit? = if (state.canEdit(clock)) repo::edit else null
    val banner = editBanner(state, clock)
    // Editing screens show tomorrow's settings when changes are pending.
    val draft = state.draft
    val back: () -> Unit = { backStack.removeLastOrNull() }
    NavDisplay(
        backStack = backStack,
        onBack = back,
        entryProvider = entryProvider {
            entry<Home> {
                HomeScreen(
                    state,
                    clock,
                    onArm = repo::arm,
                    onDiscardPending = repo::discardPending,
                    onOpenSchedule = { backStack.add(Schedules) },
                    onOpenGroups = { backStack.add(Groups) },
                    onOpenUnlock = { backStack.add(Unlock(null)) },
                    onOpenPauses = { backStack.add(Pauses) },
                    onOpenSettings = { backStack.add(AppSettings) },
                    onOpenSetup = { backStack.add(Setup) },
                    onOpenStats = { backStack.add(StatsKey) },
                )
            }
            entry<Setup> {
                SetupScreen(
                    state,
                    onArm = {
                        repo.arm()
                        back()
                    },
                    onOpenSchedule = { backStack.add(Schedules) },
                    onOpenGroups = { backStack.add(Groups) },
                    onBack = back,
                )
            }
            entry<StatsKey> { StatsScreen(state, clock, onBack = back) }
            entry<Pauses> { PausesScreen(state, clock, onAdd = repo::addPause, onEnd = repo::endPause, onBack = back) }
            entry<AppSettings> { SettingsScreen(draft, edit, banner, onBack = back) }
            entry<Unlock> { key -> UnlockScreen(state, clock, key.groupId, onGrant = repo::grantUnlock, onBack = back) }
            entry<Schedules> { ScheduleScreen(draft, edit, banner, onBack = back) }
            entry<Groups> { GroupsScreen(draft, edit, banner, onBack = back, onOpenGroup = { backStack.add(GroupEdit(it)) }) }
            // A group is missing only for a moment: just after "Add group" or just after deleting it.
            entry<GroupEdit> { key ->
                draft.group(key.id)?.let { group ->
                    GroupEditScreen(group, edit, banner, onBack = back, onPickApps = { backStack.add(AppPicker(key.id)) })
                }
            }
            entry<AppPicker> { key ->
                draft.group(key.groupId)?.let { AppPickerScreen(it, edit, banner, onBack = back) }
            }
        },
    )
}

/** Tells the user when an edit will apply, or why they can't edit. */
private fun editBanner(state: AppState, clock: Clock): String? = when {
    !state.armed -> null
    !state.canEdit(clock) ->
        // Scheduled locks, as in canEdit: during an emergency unlock there may be no active lock at all.
        "Locked until ${formatDayTime(state.scheduledLocks(clock).maxOf { it.until }, clock.now)}. " +
            "Settings can't be changed during a lock."
    state.pending != null -> "You're editing tomorrow's settings. Changes take effect at midnight."
    else -> "Changes you make here take effect at midnight."
}
