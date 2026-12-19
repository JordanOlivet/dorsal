package io.lakio.dorsal.domain

// The unified diff of a changed file, parsed (docs/SPEC.md, screen 9): the Changes screen reads it
// line by line, so the parsing lives in the domain, pure and tested, not in the composable.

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
