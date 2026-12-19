package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The unified diff parser (docs/SPEC.md, screen 9): hunks, line kinds and the new-side numbers. */
class DiffTest {

    @Test
    fun `a patch parses into one hunk with its kinds and numbers`() {
        val hunks = parseDiff(
            """
            @@ -1,3 +1,4 @@
             context one
            -removed line
            +added line
            +another added
             context two
            """.trimIndent(),
        )

        assertEquals(1, hunks.size)
        assertEquals("@@ -1,3 +1,4 @@", hunks.single().header)
        assertEquals(
            listOf(
                DiffLine(DiffLine.Kind.CONTEXT, 1, "context one"),
                DiffLine(DiffLine.Kind.DELETED, null, "removed line"),
                DiffLine(DiffLine.Kind.ADDED, 2, "added line"),
                DiffLine(DiffLine.Kind.ADDED, 3, "another added"),
                DiffLine(DiffLine.Kind.CONTEXT, 4, "context two"),
            ),
            hunks.single().lines,
        )
    }

    @Test
    fun `each hunk header starts a hunk of its own`() {
        val hunks = parseDiff(
            """
            @@ -10,2 +10,2 @@
            -old ten
            +new ten
            @@ -40,1 +40,1 @@
            -old forty
            +new forty
            """.trimIndent(),
        )

        assertEquals(listOf("@@ -10,2 +10,2 @@", "@@ -40,1 +40,1 @@"), hunks.map { it.header })
        assertEquals(listOf(1, 1), hunks.map { it.lines.count { line -> line.kind == DiffLine.Kind.ADDED } })
    }

    @Test
    fun `the no-newline marker carries no line of its own`() {
        val hunks = parseDiff(
            """
            @@ -1,1 +1,1 @@
            -old
            \ No newline at end of file
            +new
            """.trimIndent(),
        )

        assertEquals(2, hunks.single().lines.size)
    }
}
