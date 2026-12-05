package dev.curfew.block

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fired by the alarm at the start or end of a lock window. */
class BoundaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BlockerService.instance?.recheck()
    }
}
