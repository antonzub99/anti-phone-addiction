package dev.curfew.data

import android.content.Context
import dev.curfew.core.Event
import dev.curfew.core.StatsCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/**
 * The stats log (§10): one line per blocked attempt or tamper event, appended as they happen and
 * kept for 90 days. A plain file rather than a database: a few thousand short lines at most.
 * All file access runs on one background thread, so appends and reads never interleave.
 */
class EventLog(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "events.log")
    private val io = Dispatchers.IO.limitedParallelism(1)

    fun record(event: Event) {
        scope.launch(io) { file.appendText(event.toLine() + "\n") }
    }

    /** Everything from the last 90 days. Drops older or unreadable lines from the file as it goes. */
    suspend fun read(now: Instant): List<Event> = withContext(io) {
        if (!file.exists()) return@withContext emptyList()
        val lines = file.readLines().filter { it.isNotBlank() }
        val cutoff = now.minus(StatsCalculator.RETENTION)
        val kept = lines.mapNotNull(Event::parse).filter { !it.at.isBefore(cutoff) }
        if (kept.size != lines.size) file.writeText(kept.joinToString("") { it.toLine() + "\n" })
        kept
    }
}
