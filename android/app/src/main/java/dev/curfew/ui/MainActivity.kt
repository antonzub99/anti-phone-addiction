package dev.curfew.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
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
        setContent { CurfewTheme { CurfewNav() } }
    }
}

@Composable
private fun CurfewNav() {
    val backStack = rememberNavBackStack(Home)
    val back: () -> Unit = { backStack.removeLastOrNull() }
    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryProvider = entryProvider {
            entry<Home> {
                HomeScreen(onOpenSchedule = { backStack.add(Schedules) }, onOpenGroups = { backStack.add(Groups) })
            }
            entry<Schedules> { ScheduleScreen(onBack = back) }
            entry<Groups> { GroupsScreen(onBack = back, onOpenGroup = { backStack.add(GroupEdit(it)) }) }
            entry<GroupEdit> { key ->
                GroupEditScreen(key.id, onBack = back, onPickApps = { backStack.add(AppPicker(key.id)) })
            }
            entry<AppPicker> { key -> AppPickerScreen(key.groupId, onBack = back) }
        },
    )
}
