package io.lakio.dorsal.domain

// The unified diff of a changed file (docs/SPEC.md, screen 9): the Changes screen reads it line by
// line, so the parsing lives in the domain, pure and tested, not in the composable. The live host
// answers no patch — git.diff carries the two file contents (R-2.5) — so buildPatch turns them
// into the text parseDiff reads: an LCS diff of the official mobile client's preview, with a
// coarse rewrite standing in past its cell cap, where the client runs an anchored Myers.

/** One line of a unified diff: its kind, its number on the new side when it has one, its text. */
data class DiffLine(val kind: Kind, val newNumber: Int?, val text: String) {
    enum class Kind { CONTEXT, ADDED, DELETED }
}

/** A hunk of a unified diff: its "@@" header and the lines under it. */
data class DiffHunk(val header: String, val lines: List<DiffLine>)

/** Parses a unified diff into its hunks; the "no newline at end of file" marker is dropped. */
fun parseDiff(patch: String): List<DiffHunk> {
    val hunks = mutableListOf<DiffHunk>()
    var header: String? = null
    var lines = mutableListOf<DiffLine>()
    var newNumber = 0
    for (raw in patch.lines()) {
        when {
            // A bare empty line is never a line of a unified diff — an empty context line carries
            // its space — and the patch text's final newline reads as one (R-2.5).
            raw.isEmpty() -> Unit
            raw.startsWith("@@") -> {
                if (header != null) hunks += DiffHunk(header, lines)
                header = raw
                lines = mutableListOf()
                newNumber = raw.substringAfter('+').substringBefore(' ').substringBefore(',').toIntOrNull() ?: 1
            }
            raw.startsWith("\\") -> Unit // the marker carries no line of its own
            raw.startsWith("+") -> {
                lines += DiffLine(DiffLine.Kind.ADDED, newNumber, raw.drop(1))
                newNumber += 1
            }
            raw.startsWith("-") -> lines += DiffLine(DiffLine.Kind.DELETED, null, raw.drop(1))
            else -> {
                lines += DiffLine(DiffLine.Kind.CONTEXT, newNumber, raw.removePrefix(" "))
                newNumber += 1
            }
        }
    }
    if (header != null) hunks += DiffHunk(header, lines)
    return hunks
}

// The patch builder (R-2.5): the two contents git.diff answers, as unified diff text. The lines
// split the way the official client splits them, identical prefix and suffix trim off before the
// diff, and an LCS sizes the middle under a cell cap; past the cap one coarse rewrite stands in,
// so a huge middle neither allocates a huge table nor hangs the screen. No file headers: the
// screen shows the path beside the patch, and parseDiff drops everything before the first "@@".

/** The cell cap of the LCS table, as the official client's: it bounds the shorter side. */
private const val MAX_DIFF_CELLS = 200_000L

/** The patch stops past this many lines, as the official client's preview does. */
private const val MAX_PATCH_LINES = 20_000

/** The context a hunk carries around its changes, as git's does. */
private const val CONTEXT_LINES = 3

private const val TRUNCATED_MARKER = "... diff truncated ..."

/** Builds the unified diff of two file contents: the text parseDiff reads. */
fun buildPatch(original: String, modified: String): String {
    val originalLines = splitContentLines(original)
    val modifiedLines = splitContentLines(modified)
    // Trim identical prefix and suffix (as the official client does) so the table sizes the middle only.
    val shorter = minOf(originalLines.size, modifiedLines.size)
    var prefix = 0
    while (prefix < shorter && originalLines[prefix] == modifiedLines[prefix]) prefix += 1
    var suffix = 0
    while (suffix < shorter - prefix &&
        originalLines[originalLines.size - 1 - suffix] == modifiedLines[modifiedLines.size - 1 - suffix]
    ) suffix += 1
    val runs = mutableListOf<Run>()
    if (prefix > 0) runs += Run(DiffLine.Kind.CONTEXT, prefix)
    runs += middleChanges(
        originalLines.subList(prefix, originalLines.size - suffix),
        modifiedLines.subList(prefix, modifiedLines.size - suffix),
    )
    if (suffix > 0) runs += Run(DiffLine.Kind.CONTEXT, suffix)
    return renderPatch(originalLines, modifiedLines, runs)
}

/** Splits a content the way the official client does: CRLF-aware, a trailing newline no line. */
private fun splitContentLines(content: String): List<String> {
    if (content.isEmpty()) return emptyList()
    val lines = content.split(Regex("\r?\n")).toMutableList()
    if (content.endsWith("\n")) lines.removeAt(lines.size - 1)
    return lines
}

private class Run(val kind: DiffLine.Kind, var count: Int)

/** The changes of one middle: an LCS under the cell cap, one coarse rewrite past it. */
private fun middleChanges(original: List<String>, modified: List<String>): List<Run> {
    if (original.isEmpty() && modified.isEmpty()) return emptyList()
    if ((original.size + 1).toLong() * (modified.size + 1) > MAX_DIFF_CELLS) {
        return buildList {
            if (original.isNotEmpty()) add(Run(DiffLine.Kind.DELETED, original.size))
            if (modified.isNotEmpty()) add(Run(DiffLine.Kind.ADDED, modified.size))
        }
    }
    // The table scores from the tail and the walk reads from the head, as the official client's.
    val width = modified.size + 1
    val table = IntArray((original.size + 1) * width)
    for (i in original.size - 1 downTo 0) {
        for (j in modified.size - 1 downTo 0) {
            table[i * width + j] = if (original[i] == modified[j]) {
                table[(i + 1) * width + j + 1] + 1
            } else {
                maxOf(table[(i + 1) * width + j], table[i * width + j + 1])
            }
        }
    }
    val runs = mutableListOf<Run>()
    fun push(kind: DiffLine.Kind) {
        if (runs.isNotEmpty() && runs.last().kind == kind) runs.last().count += 1
        else runs += Run(kind, 1)
    }
    var i = 0
    var j = 0
    while (i < original.size && j < modified.size) {
        when {
            original[i] == modified[j] -> {
                push(DiffLine.Kind.CONTEXT)
                i += 1
                j += 1
            }
            table[(i + 1) * width + j] >= table[i * width + j + 1] -> {
                push(DiffLine.Kind.DELETED)
                i += 1
            }
            else -> {
                push(DiffLine.Kind.ADDED)
                j += 1
            }
        }
    }
    while (i < original.size) {
        push(DiffLine.Kind.DELETED)
        i += 1
    }
    while (j < modified.size) {
        push(DiffLine.Kind.ADDED)
        j += 1
    }
    return runs
}

private data class PatchLine(val prefix: Char, val text: String, val oldNumber: Int?, val newNumber: Int?)

/** The runs as patch text: the lines, capped, then the hunks of each change with its context. */
private fun renderPatch(originalLines: List<String>, modifiedLines: List<String>, runs: List<Run>): String {
    val lines = mutableListOf<PatchLine>()
    var oldIndex = 0
    var newIndex = 0
    for (run in runs) {
        repeat(run.count) {
            when (run.kind) {
                DiffLine.Kind.CONTEXT -> {
                    lines += PatchLine(' ', modifiedLines[newIndex], oldIndex + 1, newIndex + 1)
                    oldIndex += 1
                    newIndex += 1
                }
                DiffLine.Kind.ADDED -> {
                    lines += PatchLine('+', modifiedLines[newIndex], null, newIndex + 1)
                    newIndex += 1
                }
                DiffLine.Kind.DELETED -> {
                    lines += PatchLine('-', originalLines[oldIndex], oldIndex + 1, null)
                    oldIndex += 1
                }
            }
        }
    }
    // The cap cuts the lines; the marker stands after the hunks — a notice, not a line of the
    // diff, so it carries no count in their headers (R-2.5's review).
    val truncated = lines.size > MAX_PATCH_LINES
    val body = if (truncated) lines.take(MAX_PATCH_LINES) else lines
    val changes = body.indices.filter { body[it].prefix != ' ' }
    if (changes.isEmpty()) return ""
    // One range per change with its context, merged when the ranges touch.
    val ranges = mutableListOf<IntRange>()
    var rangeStart = changes.first() - CONTEXT_LINES
    var rangeEnd = changes.first() + CONTEXT_LINES
    for (change in changes.drop(1)) {
        if (change - CONTEXT_LINES <= rangeEnd + 1) {
            rangeEnd = maxOf(rangeEnd, change + CONTEXT_LINES)
        } else {
            ranges += rangeStart.coerceAtLeast(0)..rangeEnd
            rangeStart = change - CONTEXT_LINES
            rangeEnd = change + CONTEXT_LINES
        }
    }
    ranges += rangeStart.coerceAtLeast(0)..rangeEnd
    val builder = StringBuilder()
    // The cursors carry the numbers a one-sided hunk starts at: the line the hunk follows.
    var oldCursor = 0
    var newCursor = 0
    for (range in ranges) {
        val hunk = body.subList(range.first.coerceAtLeast(0), minOf(range.last + 1, body.size))
        val oldCount = hunk.count { it.prefix != '+' }
        val newCount = hunk.count { it.prefix != '-' }
        val oldStart = hunk.firstNotNullOfOrNull { it.oldNumber } ?: oldCursor
        val newStart = hunk.firstNotNullOfOrNull { it.newNumber } ?: newCursor
        builder.append("@@ -").append(side(oldStart, oldCount)).append(" +").append(side(newStart, newCount)).append(" @@\n")
        for (line in hunk) builder.append(line.prefix).append(line.text).append('\n')
        oldCursor = hunk.lastOrNull { it.oldNumber != null }?.oldNumber ?: oldCursor
        newCursor = hunk.lastOrNull { it.newNumber != null }?.newNumber ?: newCursor
    }
    if (truncated) builder.append(' ').append(TRUNCATED_MARKER).append('\n')
    return builder.toString()
}

/** One side of a hunk header: the count drops when git drops it, and stands as ",0" when empty. */
private fun side(start: Int, count: Int): String = when (count) {
    0 -> "$start,0"
    1 -> "$start"
    else -> "$start,$count"
}
