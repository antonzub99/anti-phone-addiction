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
import dev.curfew.curfew
import dev.curfew.data.ConfigRepository
import kotlinx.serialization.Serializable

@Serializable private data object Home : NavKey
@Serializable private data object Schedules : NavKey
@Serializable private data object Groups : NavKey
@Serializable private data class GroupEdit(val id: String) : NavKey
@Serializable private data class AppPicker(val groupId: String) : NavKey

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CurfewTheme { CurfewNav(curfew.configRepository) } }
    }
}

/** Collects the config once and hands it down, so no screen ever sees a not-yet-loaded config. */
@Composable
private fun CurfewNav(repo: ConfigRepository) {
    val backStack = rememberNavBackStack(Home)
    val config = repo.config.collectAsStateWithLifecycle().value ?: return
    val edit = repo::update
    val back: () -> Unit = { backStack.removeLastOrNull() }
    NavDisplay(
        backStack = backStack,
        onBack = back,
        entryProvider = entryProvider {
            entry<Home> {
                HomeScreen(config, onOpenSchedule = { backStack.add(Schedules) }, onOpenGroups = { backStack.add(Groups) })
            }
            entry<Schedules> { ScheduleScreen(config, edit, onBack = back) }
            entry<Groups> { GroupsScreen(config, edit, onBack = back, onOpenGroup = { backStack.add(GroupEdit(it)) }) }
            // A group is missing only for a moment: just after "Add group" or just after deleting it.
            entry<GroupEdit> { key ->
                config.group(key.id)?.let { group ->
                    GroupEditScreen(group, edit, onBack = back, onPickApps = { backStack.add(AppPicker(key.id)) })
                }
            }
            entry<AppPicker> { key ->
                config.group(key.groupId)?.let { AppPickerScreen(it, edit, onBack = back) }
            }
        },
    )
}
