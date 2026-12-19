package io.lakio.dorsal.data

import android.util.Log
import io.lakio.dorsal.domain.Instance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import java.io.File

/** The instances' JSON store (docs/ARCHITECTURE.md "Persistence"): the default, the round-trip, the replace and the corrupt file. */
@RunWith(RobolectricTestRunner::class)
class InstanceStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    // An unconfined scope runs the persisted write inline, so the assertions see it without waiting;
    // the app passes a scope whose dispatcher keeps the I/O off the caller.
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun storeFile(): File = File(folder.root, "instances.json")

    private fun instance(id: String = "inst-1") = Instance(id, "Desk", "ws://desk:6768", "key", null, null)

    @Test
    fun `a missing file reads as no instance`() {
        assertEquals(emptyList<Instance>(), InstanceStore(storeFile(), scope).instances.value)
    }

    @Test
    fun `an upsert persists and reloads`() {
        InstanceStore(storeFile(), scope).upsert(instance())

        assertEquals(listOf(instance()), InstanceStore(storeFile(), scope).instances.value)
    }

    @Test
    fun `an upsert with a known id replaces it`() {
        val store = InstanceStore(storeFile(), scope)
        store.upsert(instance())
        store.upsert(instance().copy(name = "Renamed"))

        assertEquals(1, store.instances.value.size)
        assertEquals("Renamed", store.instances.value.single().name)
    }

    @Test
    fun `a remove drops the instance and persists`() {
        val store = InstanceStore(storeFile(), scope)
        store.upsert(instance())
        store.upsert(instance("inst-2"))
        store.remove("inst-1")

        assertEquals(listOf("inst-2"), store.instances.value.map { it.id })
        assertEquals(listOf("inst-2"), InstanceStore(storeFile(), scope).instances.value.map { it.id })
    }

    @Test
    fun `a write that fails logs a warning and keeps the change`() {
        val store = InstanceStore(File(folder.root, "missing/instances.json"), scope)
        store.upsert(instance())

        assertEquals(1, store.instances.value.size)
        assertTrue("the failed write was not logged", ShadowLog.getLogs().any { it.type == Log.WARN })
    }

    @Test
    fun `a corrupt file falls back to no instance and logs a warning`() {
        storeFile().writeText("{ not json")

        val store = InstanceStore(storeFile(), scope)

        assertEquals(emptyList<Instance>(), store.instances.value)
        assertTrue("the corrupt file was not logged", ShadowLog.getLogs().any { it.type == Log.WARN })
    }
}
