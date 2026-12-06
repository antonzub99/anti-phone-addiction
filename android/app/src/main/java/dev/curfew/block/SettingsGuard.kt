package dev.curfew.block

import android.content.Context
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import dev.curfew.R

/**
 * Recognises the Settings pages that would switch Curfew off, for blocking during a lock (§5.4):
 * Curfew's App info and storage pages (Force stop, Clear storage), its Accessibility page, and
 * Date & time. Matches the visible text, using the Settings app's own strings so it works in
 * any language, with English fallbacks if a string can't be found. Checked only while Settings
 * is in front during a lock.
 */
class SettingsGuard(context: Context) {

    private val settings = try {
        context.packageManager.getResourcesForApplication(SETTINGS_PACKAGE)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** Never blank: a blank marker would match every page. */
    private fun settingsString(name: String, fallback: String, vararg args: Any): String {
        val id = settings?.getIdentifier(name, "string", SETTINGS_PACKAGE) ?: 0
        val found = if (id != 0) runCatching { settings?.getString(id, *args) }.getOrNull() else null
        return found?.takeIf { it.isNotBlank() } ?: fallback.format(*args)
    }

    private val appLabel = context.getString(R.string.app_name)
    private val forceStop = settingsString("force_stop", "Force stop")
    private val clearStorage = settingsString("clear_user_data_text", "Clear storage")
    // Labels found only on the Date & time page. Which ones show depends on the Android version
    // and the page's state, so any of them identifies it.
    private val dateTimeMarkers = listOf(
        settingsString("date_time_auto", "Automatic date and time"),
        settingsString("zone_auto_title", "Automatic time zone"),
        settingsString("location_time_zone_detection_toggle_title", "Use location for time zone"),
        settingsString("time_notifications_summary", "Get notified when your time changes automatically"),
    )
    private val accessibilityDescription = context.getString(R.string.accessibility_description)
    private val useSwitch = settingsString("accessibility_service_primary_switch_title", "Use %1\$s", appLabel)

    fun isProtectedPage(root: AccessibilityNodeInfo): Boolean {
        // The active window can briefly belong to another app, whose text mustn't be judged.
        if (root.packageName?.toString() != SETTINGS_PACKAGE) return false
        val texts = visibleTexts(root)
        fun shows(text: String) = texts.any { it.contains(text, ignoreCase = true) }
        val curfewAppPage = shows(appLabel) && (shows(forceStop) || shows(clearStorage))
        val curfewAccessibilityPage = shows(useSwitch) || shows(accessibilityDescription)
        return curfewAppPage || curfewAccessibilityPage || dateTimeMarkers.any(::shows)
    }

    /**
     * Text and descriptions of the page, walking the node tree. findAccessibilityNodeInfosByText
     * would be simpler, but it doesn't search Compose screens, and much of Settings is Compose.
     */
    private fun visibleTexts(root: AccessibilityNodeInfo): List<String> {
        val texts = ArrayList<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (queue.isNotEmpty() && visited++ < MAX_NODES) {
            val node = queue.removeFirst()
            node.text?.let { texts += it.toString() }
            node.contentDescription?.let { texts += it.toString() }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return texts
    }

    companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        private const val MAX_NODES = 400
    }
}
