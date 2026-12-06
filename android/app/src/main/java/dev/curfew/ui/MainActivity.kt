package dev.curfew.ui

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

/** Applies a settings change; null when settings can't be changed right now (§4). */
typealias Edit = ((Config) -> Config) -> Unit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CurfewTheme { CurfewNav(curfew.stateRepository) } }
    }
}

/** Collects the state once and hands it down, so no screen ever sees a not-yet-loaded state. */
@Composable
private fun CurfewNav(repo: StateRepository) {
    val backStack = rememberNavBackStack(Home)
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
                )
            }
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
        "Locked until ${formatDayTime(state.activeLocks(clock).maxOf { it.until }, clock.now)}. " +
            "Settings can't be changed during a lock."
    state.pending != null -> "You're editing tomorrow's settings. Changes take effect at midnight."
    else -> "Changes you make here take effect at midnight."
}
