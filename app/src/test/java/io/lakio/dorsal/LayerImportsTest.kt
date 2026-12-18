package io.lakio.dorsal

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The import guard of docs/ARCHITECTURE.md (ADR-006): `domain` and `protocol` import nothing from
 * Android or OkHttp, so the JVM tests reach them, nor from the layers above them — the root
 * package is the `app` layer, `R` included. It reads import lines only: a fully qualified name
 * in the code slips through, as a review catches it.
 */
class LayerImportsTest {

    @Test
    fun `domain and protocol import only what their layer may`() {
        val violations = SOURCE_ROOTS.flatMap { root ->
            FORBIDDEN_BY_LAYER.flatMap { (layer, forbidden) ->
                File(root, layer).walk()
                    .filter { it.extension == "kt" }
                    .flatMap { file -> forbiddenImports(file.readText(), forbidden).map { "${file.path}: $it" } }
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

        val found = forbiddenImports(source, FORBIDDEN_BY_LAYER.getValue("protocol"))

        val expected = listOf(
            "import android.os.Bundle",
            "import okhttp3.WebSocket as Socket",
            "import io.lakio.dorsal.R",
            "import io.lakio.dorsal.ui.DorsalApp",
        )
        assertEquals(expected, found)
    }

    private companion object {
        // Gradle runs the unit tests from the module's directory. AGP compiles both roots; the
        // first holds the code today.
        val SOURCE_ROOTS = listOf("src/main/java/io/lakio/dorsal", "src/main/kotlin/io/lakio/dorsal")

        private val PLATFORM = listOf("android", "androidx", "okhttp3").map { Regex("""^import $it\.""") }

        // A class of the root package: `R`, `MainActivity`, the application container.
        private val APP_LAYER = Regex("""^import io\.lakio\.dorsal\.[A-Z]""")

        private fun layer(name: String) = Regex("""^import io\.lakio\.dorsal\.$name\.""")

        val FORBIDDEN_BY_LAYER = mapOf(
            "domain" to PLATFORM + APP_LAYER + listOf("protocol", "data", "ui").map(::layer),
            "protocol" to PLATFORM + APP_LAYER + listOf("data", "ui").map(::layer),
        )

        fun forbiddenImports(source: String, forbidden: List<Regex>): List<String> =
            source.lineSequence()
                .map { it.trim() }
                .filter { line -> forbidden.any { it.containsMatchIn(line) } }
                .toList()
    }
}
