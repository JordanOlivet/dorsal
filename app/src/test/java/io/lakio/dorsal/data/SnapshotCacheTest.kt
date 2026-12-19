package io.lakio.dorsal.data

import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Project
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The snapshot cache (E.8): the fleet the last connection folded, written debounced and read at
// the launch. Robolectric because the cache logs through android.util.Log.

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SnapshotCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val fleet = FleetSnapshot(
        projects = listOf(Project("p1", "One", null, "main", "#2E7D32", null, false, false)),
        worktrees = emptyList(),
        agents = emptyList(),
    )

    @Test
    fun `a missing file reads as no cache`() {
        val cache = SnapshotCache(File(temp.root, "missing.json"), scope())
        assertNull(cache.read())
    }

    @Test
    fun `a file that will not parse reads as no cache`() {
        val file = File(temp.root, "snapshot.json")
        file.writeText("not json")
        val cache = SnapshotCache(file, scope())
        assertNull(cache.read())
    }

    @Test
    fun `the written fleet reads back`() = runTest {
        val file = File(temp.root, "snapshot.json")
        val cache = SnapshotCache(file, this, debounceMs = 100)
        cache.writeDebounced(fleet)
        advanceTimeBy(150)
        runCurrent()
        assertEquals(fleet, cache.read())
    }

    @Test
    fun `the debounce coalesces the writes into the last fleet`() = runTest {
        val file = File(temp.root, "snapshot.json")
        val cache = SnapshotCache(file, this, debounceMs = 100)
        cache.writeDebounced(fleet.copy(projects = fleet.projects.map { it.copy(name = "First") }))
        advanceTimeBy(50)
        cache.writeDebounced(fleet.copy(projects = fleet.projects.map { it.copy(name = "Second") }))
        advanceTimeBy(150)
        runCurrent()
        assertEquals("Second", cache.read()?.projects?.single()?.name)
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
}
