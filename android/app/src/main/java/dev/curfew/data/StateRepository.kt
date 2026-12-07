package dev.curfew.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import dev.curfew.core.AppState
import dev.curfew.core.Config
import dev.curfew.core.TrustedTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.io.InputStream
import java.io.OutputStream

/** Holds everything Curfew persists. A StateFlow so the blocker can read it synchronously. */
class StateRepository(private val context: Context, private val scope: CoroutineScope) {

    private val store = DataStoreFactory.create(
        serializer = JsonSerializer(AppState.serializer(), AppState()),
        corruptionHandler = ReplaceFileCorruptionHandler { AppState() },
        migrations = listOf(ConfigFileMigration(context.dataStoreFile("config.json"))),
        scope = scope,
        produceFile = { context.dataStoreFile("state.json") },
    )

    /** Null until the file has been read, so nobody acts on a stand-in state. */
    val state: StateFlow<AppState?> = store.data.stateIn(scope, SharingStarted.Eagerly, null)

    /** Runs in the app scope, so a change isn't lost when the screen that made it goes away. */
    fun update(transform: (AppState) -> AppState) {
        scope.launch { store.updateData(transform) }
    }

    /** Like [update], but returns once the change is written. */
    suspend fun updateNow(transform: (AppState) -> AppState): AppState = store.updateData(transform)

    /** A settings change, subject to the edit rules (no edits during a lock once armed; delayed to midnight). */
    fun edit(transform: (Config) -> Config) = update { it.edit(TrustedTime.clock(context), transform) }

    fun discardPending() = update { it.discardPending(TrustedTime.clock(context)) }

    fun arm() = update { it.arm() }

    fun addPause(start: LocalDate, end: LocalDate) =
        update { it.addPause(TrustedTime.clock(context), UUID.randomUUID().toString(), start, end) }

    fun endPause(id: String) = update { it.endPause(id) }

    /** Records an emergency unlock that the laptop's code has already authorised. */
    fun grantUnlock(groupId: String?, minutes: Int) = update { it.grantUnlock(TrustedTime.clock(context), groupId, minutes) }
}

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private class JsonSerializer<T>(private val serializer: KSerializer<T>, override val defaultValue: T) : Serializer<T> {
    override suspend fun readFrom(input: InputStream): T =
        try {
            json.decodeFromString(serializer, input.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw CorruptionException("Unreadable state", e)
        }

    override suspend fun writeTo(t: T, output: OutputStream) {
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
    }
}

/** Version 0.1 stored only the config, in config.json. It becomes today's active config. */
private class ConfigFileMigration(private val legacy: File) : DataMigration<AppState> {
    override suspend fun shouldMigrate(currentData: AppState): Boolean = legacy.exists()

    override suspend fun migrate(currentData: AppState): AppState {
        val config = runCatching { json.decodeFromString(Config.serializer(), legacy.readText()) }.getOrNull()
        return if (config != null) currentData.copy(active = config) else currentData
    }

    override suspend fun cleanUp() {
        legacy.delete()
    }
}
