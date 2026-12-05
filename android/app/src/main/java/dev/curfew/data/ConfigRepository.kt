package dev.curfew.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import dev.curfew.core.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream

/** Holds the schedule and groups. Exposed as a StateFlow so the blocker can read it synchronously. */
class ConfigRepository(context: Context, private val scope: CoroutineScope) {

    private val store = DataStoreFactory.create(
        serializer = ConfigSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler { Config.DEFAULT },
        scope = scope,
        produceFile = { context.dataStoreFile("config.json") },
    )

    /** Null until the file has been read, so nobody acts on a stand-in config. */
    val config: StateFlow<Config?> = store.data.stateIn(scope, SharingStarted.Eagerly, null)

    /** Runs in the app scope, so an edit isn't lost when the screen that made it goes away. */
    fun update(transform: (Config) -> Config) {
        scope.launch { store.updateData(transform) }
    }
}

private object ConfigSerializer : Serializer<Config> {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override val defaultValue: Config = Config.DEFAULT

    override suspend fun readFrom(input: InputStream): Config =
        try {
            json.decodeFromString(Config.serializer(), input.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw CorruptionException("Unreadable config", e)
        }

    override suspend fun writeTo(t: Config, output: OutputStream) {
        output.write(json.encodeToString(Config.serializer(), t).encodeToByteArray())
    }
}
