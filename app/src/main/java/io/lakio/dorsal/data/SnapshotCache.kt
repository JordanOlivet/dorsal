package io.lakio.dorsal.data

import android.util.Log
import io.lakio.dorsal.domain.FleetSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

// The snapshot cache (docs/ARCHITECTURE.md "Persistence", E.8): one JSON file per instance in the
// private files, holding the fleet the last connection folded. The client reads it at the launch —
// the fleet stands in, marked stale, until the connection folds a real one — and writes it
// debounced, so a stream of frames does not rewrite the file per signal. A missing file is the
// first launch, not a failure; an unreadable file is one, and is logged. A write that fails is
// logged: the fleet lives in memory until the relaunch.

class SnapshotCache(
    private val file: File,
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var writeJob: Job? = null

    /** The cached fleet, or null: a missing file reads as no cache, an unreadable one is logged. */
    fun read(): FleetSnapshot? {
        if (!file.exists()) return null
        return runCatching { json.decodeFromString(FleetSnapshot.serializer(), file.readText()) }
            .getOrElse {
                Log.w(TAG, "the snapshot file could not be read; the launch stands without a cache", it)
                null
            }
    }

    /** Write the fleet once the debounce settles: a later write replaces the pending one. */
    fun writeDebounced(snapshot: FleetSnapshot) {
        writeJob?.cancel()
        writeJob = scope.launch {
            delay(debounceMs)
            write(snapshot)
        }
    }

    private fun write(snapshot: FleetSnapshot) {
        runCatching { file.writeText(json.encodeToString(FleetSnapshot.serializer(), snapshot)) }
            .onFailure { Log.w(TAG, "the snapshot could not be written; the fleet lives until the relaunch", it) }
    }

    private companion object {
        const val TAG = "SnapshotCache"
        const val DEBOUNCE_MS = 5_000L
    }
}
