package dev.curfew

import android.app.Application
import android.content.Context
import dev.curfew.data.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Hand-wired dependencies: there are few enough that a DI framework isn't worth its weight. */
class CurfewApp : Application() {
    lateinit var configRepository: ConfigRepository
        private set

    override fun onCreate() {
        super.onCreate()
        // Created here, not lazily, so the config starts loading before any component asks for it.
        configRepository = ConfigRepository(this, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}

val Context.curfew: CurfewApp get() = applicationContext as CurfewApp
