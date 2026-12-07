package dev.curfew

import android.app.Application
import android.content.Context
import dev.curfew.bank.BankMode
import dev.curfew.data.EventLog
import dev.curfew.data.StateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-wired dependencies: there are few enough that a DI framework isn't worth its weight. */
class CurfewApp : Application() {
    lateinit var stateRepository: StateRepository
        private set
    lateinit var eventLog: EventLog
        private set

    /** For work that must outlive the screen or receiver that started it. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // Created here, not lazily, so the state starts loading before any component asks for it.
        stateRepository = StateRepository(this, scope)
        eventLog = EventLog(this, scope)
        scope.launch { BankMode.endIfOverdue(this@CurfewApp) }
    }
}

val Context.curfew: CurfewApp get() = applicationContext as CurfewApp
