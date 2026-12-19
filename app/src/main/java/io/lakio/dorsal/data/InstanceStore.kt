package io.lakio.dorsal.data

import android.util.Log
import io.lakio.dorsal.domain.Instance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

// The paired instances (docs/ARCHITECTURE.md "Persistence"): a JSON file in the private files and a
// StateFlow over it, the write running on the scope the container passes so it stays off the caller.
// A write that fails is logged, not swallowed: the change stands in memory until the relaunch.

class InstanceStore(private val file: File, private val scope: CoroutineScope) {

    private val json = Json { ignoreUnknownKeys = true }

    private val mutable = MutableStateFlow(load())

    /** The saved instances as a state: the settings and the welcome list follow their changes. */
    val instances: StateFlow<List<Instance>> = mutable.asStateFlow()

    fun upsert(instance: Instance) {
        val updated = mutable.value.filterNot { it.id == instance.id } + instance
        mutable.value = updated
        persist(updated)
    }

    fun remove(id: String) {
        val updated = mutable.value.filterNot { it.id == id }
        mutable.value = updated
        persist(updated)
    }

    private fun persist(instances: List<Instance>) {
        scope.launch {
            runCatching { file.writeText(json.encodeToString(INSTANCES, instances)) }
                .onFailure { Log.w(TAG, "the instances could not be written; the change lives until the relaunch", it) }
        }
    }

    /** A missing file is the first launch, not a failure; a file that will not parse is, and is logged. */
    private fun load(): List<Instance> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(INSTANCES, file.readText()) }
            .getOrElse {
                Log.w(TAG, "the instances file could not be read; no instance stands", it)
                emptyList()
            }
    }

    private companion object {
        const val TAG = "InstanceStore"
        val INSTANCES = ListSerializer(Instance.serializer())
    }
}
