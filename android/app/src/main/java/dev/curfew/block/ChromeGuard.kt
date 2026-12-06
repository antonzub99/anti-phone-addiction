package dev.curfew.block

import android.view.accessibility.AccessibilityNodeInfo
import dev.curfew.core.Domains

/** Reads the site open in Chrome from its address bar (§5.1). */
object ChromeGuard {
    val packages = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")

    /** The host in the address bar, or null while the user is typing in it or it can't be read. */
    fun currentHost(root: AccessibilityNodeInfo, chromePackage: String): String? {
        val bar = root.findAccessibilityNodeInfosByViewId("$chromePackage:id/url_bar").firstOrNull() ?: return null
        if (bar.isFocused) return null
        return bar.text?.toString()?.let(Domains::hostOf)
    }
}
