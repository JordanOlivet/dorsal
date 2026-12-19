package io.lakio.dorsal

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The import guard of docs/ARCHITECTURE.md (ADR-006). `domain` and `protocol` import nothing from
 * Android or OkHttp, so the JVM tests reach them, nor from the layers above them. `ui` is split by
 * file: its view models import no Android framework, no Compose, no `protocol`, no `data.remote`
 * and no root-package class; its screens import no `protocol` and no `data.remote`. The root
 * package is the `app` layer, `R` and the container included. It reads import lines only: a fully
 * qualified name in the code slips through, as a review catches it.
 */
class LayerImportsTest {

    @Test
    fun `every source file imports only what its rule allows`() {
        val violations = SOURCE_ROOTS.flatMap { root ->
            RULES.flatMap { rule ->
                File(root, rule.dir).walk()
                    .filter { it.extension == "kt" && rule.appliesTo(it) }
                    .flatMap { file -> forbiddenImports(file.readText(), rule.forbidden).map { "${file.path}: $it" } }
                    .toList()
            }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun `the guard reads the app's source root`() {
        // A moved source tree would leave the guard scanning nothing and passing.
        assertTrue(File(SOURCE_ROOTS.first()).isDirectory, "missing source root ${SOURCE_ROOTS.first()}")
    }

    @Test
    fun `a forbidden import is reported and an allowed one is not`() {
        val source = """
            package io.lakio.dorsal.protocol

            import kotlin.math.max
            import io.lakio.dorsal.domain.Agent
            import android.os.Bundle
            import okhttp3.WebSocket as Socket
            import io.lakio.dorsal.R
            import io.lakio.dorsal.ui.DorsalApp
        """.trimIndent()

        val found = forbiddenImports(source, PROTOCOL_FORBIDDEN)

        val expected = listOf(
            "import android.os.Bundle",
            "import okhttp3.WebSocket as Socket",
            "import io.lakio.dorsal.R",
            "import io.lakio.dorsal.ui.DorsalApp",
        )
        assertEquals(expected, found)
    }

    @Test
    fun `the view-model rule reports UI and wire imports and allows logic ones`() {
        val source = """
            package io.lakio.dorsal.ui.dashboard

            import androidx.lifecycle.ViewModel
            import androidx.compose.runtime.Composable
            import android.widget.Toast
            import io.lakio.dorsal.domain.Project
            import io.lakio.dorsal.data.FleetRepository
            import io.lakio.dorsal.protocol.Message
            import io.lakio.dorsal.data.remote.RemoteOrcaClient
            import io.lakio.dorsal.AppContainer
        """.trimIndent()

        val found = forbiddenImports(source, VIEW_MODEL_FORBIDDEN)

        val expected = listOf(
            "import androidx.compose.runtime.Composable",
            "import android.widget.Toast",
            "import io.lakio.dorsal.protocol.Message",
            "import io.lakio.dorsal.data.remote.RemoteOrcaClient",
            "import io.lakio.dorsal.AppContainer",
        )
        assertEquals(expected, found)
    }

    @Test
    fun `the ui partition pins the view-model and screen selectors`() {
        // A typo in a selector would silently unguard the view models: they would fall to the
        // lenient screen rule and the guard would stay green. These pin the two predicates.
        assertTrue(viewModels(File("DashboardViewModel.kt")))
        assertFalse(viewModels(File("DashboardScreen.kt")))
        assertTrue(screens(File("DashboardScreen.kt")))
        assertFalse(screens(File("DashboardViewModel.kt")))
    }

    // One rule per source subset: the directory to scan, which files of it the rule governs, and
    // the imports those files may not make.
    private data class Rule(
        val dir: String,
        val appliesTo: (File) -> Boolean,
        val forbidden: List<Regex>,
    )

    private companion object {
        // Gradle runs the unit tests from the module's directory. AGP compiles both roots; the
        // first holds the code today.
        val SOURCE_ROOTS = listOf("src/main/java/io/lakio/dorsal", "src/main/kotlin/io/lakio/dorsal")

        private val PLATFORM = listOf("android", "androidx", "okhttp3").map { Regex("""^import $it\.""") }

        // A class of the root package: `R`, `MainActivity`, the application container.
        private val APP_LAYER = Regex("""^import io\.lakio\.dorsal\.[A-Z]""")

        // The Android framework and widgets, kept apart from `androidx` so a view model may still
        // use `androidx.lifecycle` while using no Compose and no widget.
        private val ANDROID = Regex("""^import android\.""")

        private val COMPOSE = Regex("""^import androidx\.compose\.""")

        private val DATA_REMOTE = Regex("""^import io\.lakio\.dorsal\.data\.remote\.""")

        private fun layer(name: String) = Regex("""^import io\.lakio\.dorsal\.$name\.""")

        private val PROTOCOL = layer("protocol")

        private val DOMAIN_FORBIDDEN = PLATFORM + APP_LAYER + listOf("protocol", "data", "ui").map(::layer)

        private val PROTOCOL_FORBIDDEN = PLATFORM + APP_LAYER + listOf("data", "ui").map(::layer)

        // A view model is logic: it talks to the repository and the domain, never to a screen, a
        // widget, the wire or the container.
        private val VIEW_MODEL_FORBIDDEN = listOf(ANDROID, COMPOSE, PROTOCOL, DATA_REMOTE, APP_LAYER)

        // A screen renders and drives through its view model: it never touches the wire directly.
        private val SCREEN_FORBIDDEN = listOf(PROTOCOL, DATA_REMOTE)

        private val viewModels: (File) -> Boolean = { it.name.endsWith("ViewModel.kt") }
        private val screens: (File) -> Boolean = { !it.name.endsWith("ViewModel.kt") }

        val RULES = listOf(
            Rule("domain", { true }, DOMAIN_FORBIDDEN),
            Rule("protocol", { true }, PROTOCOL_FORBIDDEN),
            Rule("ui", viewModels, VIEW_MODEL_FORBIDDEN),
            Rule("ui", screens, SCREEN_FORBIDDEN),
        )

        fun forbiddenImports(source: String, forbidden: List<Regex>): List<String> =
            source.lineSequence()
                .map { it.trim() }
                .filter { line -> forbidden.any { it.containsMatchIn(line) } }
                .toList()
    }
}
