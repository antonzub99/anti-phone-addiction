package dev.curfew.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.curfew.core.Event
import dev.curfew.core.EventType
import dev.curfew.core.TrustedTime
import dev.curfew.curfew

/**
 * Device Admin with no policies (§5.2). Being an active admin means Curfew can't be uninstalled
 * without deactivating it first, and Android greys out its Force stop button.
 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisabled(context: Context, intent: Intent) {
        context.curfew.eventLog.record(Event(TrustedTime.now(), EventType.ADMIN_DEACTIVATED))
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Curfew will no longer be protected against Force stop and uninstalling."

    companion object {
        fun component(context: Context) = ComponentName(context, AdminReceiver::class.java)

        fun isActive(context: Context): Boolean =
            context.getSystemService(DevicePolicyManager::class.java).isAdminActive(component(context))

        fun activationIntent(context: Context): Intent =
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(context))
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Stops Curfew from being force-stopped or uninstalled on impulse.",
                )
    }
}
