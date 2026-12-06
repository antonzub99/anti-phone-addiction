package dev.curfew

import android.app.Application
import android.content.Context
import dev.curfew.data.StateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Hand-wired dependencies: there are few enough that a DI framework isn't worth its weight. */
class CurfewApp : Application() {
    lateinit var stateRepository: StateRepository
        private set

    override fun onCreate() {
        super.onCreate()
        // Created here, not lazily, so the state starts loading before any component asks for it.
        stateRepository = StateRepository(this, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }
}

val Context.curfew: CurfewApp get() = applicationContext as CurfewApp
