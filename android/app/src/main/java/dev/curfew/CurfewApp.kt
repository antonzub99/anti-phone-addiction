package dev.curfew

import android.app.Application
import android.content.Context
import dev.curfew.data.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Hand-wired dependencies: there are few enough that a DI framework isn't worth its weight. */
class CurfewApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val configRepository by lazy { ConfigRepository(this, appScope) }
}

val Context.curfew: CurfewApp get() = applicationContext as CurfewApp
