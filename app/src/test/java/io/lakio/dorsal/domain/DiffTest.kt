package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The unified diff parser and builder (docs/SPEC.md, screen 9): hunks, line kinds, the new-side
 * numbers, and the patch built from the two contents git.diff answers (R-2.5). */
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

    @Test
    fun `a patch ending with a newline carries no phantom line`() {
        // A bare empty line is never a line of a unified diff: an empty context line carries its
        // space. The patch text ends with a newline, and lines() would answer one empty string.
        val hunks = parseDiff("@@ -1,1 +1,1 @@\n-old\n+new\n")

        assertEquals(
            listOf(
                DiffLine(DiffLine.Kind.DELETED, null, "old"),
                DiffLine(DiffLine.Kind.ADDED, 1, "new"),
            ),
            hunks.single().lines,
        )
    }

    @Test
    fun `a modification builds a patch the parser reads back`() {
        val patch = buildPatch("one\ntwo\nthree\n", "one\nTWO\nthree\n")

        val hunks = parseDiff(patch)
        assertEquals(1, hunks.size)
        assertEquals("@@ -1,3 +1,3 @@", hunks.single().header)
        assertEquals(
            listOf(
                DiffLine(DiffLine.Kind.CONTEXT, 1, "one"),
                DiffLine(DiffLine.Kind.DELETED, null, "two"),
                DiffLine(DiffLine.Kind.ADDED, 2, "TWO"),
                DiffLine(DiffLine.Kind.CONTEXT, 3, "three"),
            ),
            hunks.single().lines,
        )
    }

    @Test
    fun `an addition to an empty file builds one hunk of added lines`() {
        val patch = buildPatch("", "alpha\nbeta\n")

        val hunks = parseDiff(patch)
        assertEquals("@@ -0,0 +1,2 @@", hunks.single().header)
        assertEquals(
            listOf(
                DiffLine(DiffLine.Kind.ADDED, 1, "alpha"),
                DiffLine(DiffLine.Kind.ADDED, 2, "beta"),
            ),
            hunks.single().lines,
        )
    }

    @Test
    fun `a deletion builds a patch of removed lines`() {
        val patch = buildPatch("alpha\nbeta\n", "")

        val hunks = parseDiff(patch)
        assertEquals("@@ -1,2 +0,0 @@", hunks.single().header)
        assertEquals(
            listOf(
                DiffLine(DiffLine.Kind.DELETED, null, "alpha"),
                DiffLine(DiffLine.Kind.DELETED, null, "beta"),
            ),
            hunks.single().lines,
        )
    }

    @Test
    fun `identical or empty contents build no patch`() {
        assertEquals("", buildPatch("one\ntwo\n", "one\ntwo\n"))
        assertEquals("", buildPatch("", ""))
        // A trailing newline is not a line of its own: the two contents carry the same one line.
        assertEquals("", buildPatch("one\n", "one"))
    }

    @Test
    fun `far apart changes build hunks of their own and near ones merge`() {
        val original = (1..20).joinToString("\n") { "line $it" } + "\n"
        val modified = original
            .replace("line 3\n", "LINE THREE\n")
            .replace("line 5\n", "LINE FIVE\n")
            .replace("line 15\n", "LINE FIFTEEN\n")

        val hunks = parseDiff(buildPatch(original, modified))

        assertEquals(2, hunks.size)
        assertEquals(
            listOf("LINE THREE", "LINE FIVE"),
            hunks[0].lines.filter { it.kind == DiffLine.Kind.ADDED }.map { it.text },
        )
        assertEquals(
            listOf("LINE FIFTEEN"),
            hunks[1].lines.filter { it.kind == DiffLine.Kind.ADDED }.map { it.text },
        )
    }

    @Test
    fun `crlf contents split as the lines they carry`() {
        val patch = buildPatch("one\r\ntwo\r\n", "one\r\nTWO\r\n")

        val hunks = parseDiff(patch)
        assertEquals(DiffLine(DiffLine.Kind.DELETED, null, "two"), hunks.single().lines[1])
    }

    @Test
    fun `the coarse fallback stands in past the cell cap`() {
        val original = (1..500).joinToString("\n") { "line $it" } + "\n"
        val modified = (501..1000).joinToString("\n") { "line $it" } + "\n"

        val patch = buildPatch(original, modified)

        // 500 x 500 cells pass the cap: the whole middle reads as one rewrite, one hunk, the
        // removed lines standing before the added ones.
        val lines = patch.lines()
        assertEquals(1, parseDiff(patch).size)
        assertEquals("-line 1", lines.first { it.startsWith("-") })
        assertEquals("+line 1000", lines.last { it.startsWith("+") })
        assertTrue(lines.indexOf("-line 1") < lines.indexOf("+line 501"), "the rewrite removes first")
    }

    @Test
    fun `the patch stops at the line cap with a marker`() {
        val original = (1..25_000).joinToString("\n") { "line $it" } + "\n"
        val modified = (1..25_000).joinToString("\n") { "other $it" } + "\n"

        val lines = buildPatch(original, modified).lines().filter { it.isNotEmpty() }

        assertTrue(lines.size <= 20_002, "the patch carries ${lines.size} lines")
        assertTrue(lines.last().contains("truncated"), "the patch ends with ${lines.last()}")
        // The marker is a notice, not a line of the diff: it stands after the hunks and carries no
        // count in their headers (R-2.5's review).
        assertEquals("@@ -1,20000 +0,0 @@", lines.first())
    }
}
