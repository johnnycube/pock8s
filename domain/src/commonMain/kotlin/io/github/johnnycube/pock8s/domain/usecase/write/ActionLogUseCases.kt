package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import kotlinx.coroutines.flow.Flow

/** The action log as a CSV file (RFC 4180), oldest first, for the user to keep or hand on. */
@Inject
class ExportActionLog(private val log: ActionLogStore) {
    suspend operator fun invoke(): String = ActionLogCsv.format(log.all())
}

/** How many actions the log holds, for the settings row that exports it. */
@Inject
class ObserveActionLogSize(private val log: ActionLogStore) {
    operator fun invoke(): Flow<Long> = log.observeCount()
}

/**
 * CSV for the action log. Plain text in the domain, because the export is a file the user opens in a spreadsheet,
 * not a JSON document.
 *
 * Every cell is quoted, a quote inside it doubled. Identity, names and kinds come from the cluster, and the cluster's
 * name from a kubeconfig or the user, so a cell whose first character other than white space, control and format
 * characters and characters above U+FFFF is `=`, `+`, `-` or `@`, or their fullwidth forms, and a cell that starts
 * with a tab or a line break, gets a leading apostrophe: a spreadsheet then shows it as text instead of running it as
 * a formula (CSV injection). LibreOffice drops a NUL when it reads the file, so `=1` behind one is a formula there.
 * The log is a record: such characters are looked past, not taken out of the cell.
 *
 * Quotes alone may not keep a cell whole everywhere. In many languages a spreadsheet splits a line at `;`, some at a tab.
 * One that then lets only the line's first quote open a quoted text starts a new cell at a `;`, a tab or a line break
 * inside any later cell. LibreOffice does split at a line break, and at a separator right behind the opening quote; Excel
 * is untested. So the part after each of them gets its apostrophe by the same rule, with quotes skipped like white space.
 *
 * The `attempt` column ties the STARTED line of a sent write to its outcome line. The `origin` column names a built-in
 * pack's action. The `cluster` and `code` columns hold the name and code the entry was written with, so a rename or a
 * removal changes no older line. `cluster_id`, last because it says nothing to a reader, tells apart two clusters that had
 * the same name one after the other, and ties the lines of a renamed one together.
 */
object ActionLogCsv {
    val HEADER: List<String> = listOf(
        "time", "attempt", "cluster", "code", "environment", "identity", "verb", "group", "kind", "namespace", "objects",
        "subresource", "tier", "dry_run", "result", "detail", "origin", "cluster_id",
    )

    fun format(entries: List<ActionLogEntry>): String = buildString {
        appendRow(HEADER)
        entries.forEach { entry ->
            appendRow(
                listOf(
                    entry.at.toString(),
                    entry.attempt,
                    entry.clusterName,
                    entry.clusterCode,
                    entry.environment.name,
                    entry.identity.orEmpty(),
                    entry.verb.name,
                    entry.target.group,
                    entry.target.kind,
                    entry.namespace.orEmpty(),
                    entry.names.joinToString(" "),
                    entry.subresource.orEmpty(),
                    entry.tier.name,
                    entry.dryRun.toString(),
                    entry.outcome.name,
                    entry.detail.orEmpty(),
                    entry.origin.orEmpty(),
                    entry.cluster.value,
                ),
            )
        }
    }

    private fun StringBuilder.appendRow(cells: List<String>) {
        cells.joinTo(this, ",") { cell(it) }
        append("\r\n")
    }

    internal fun cell(value: String): String {
        val text = buildString {
            value.forEachIndexed { index, char ->
                val control = index == 0 && char in CONTROL_STARTS
                val partStart = index == 0 || value[index - 1] in SEPARATORS
                if (control || (partStart && value.startsFormula(index))) append('\'')
                append(char)
            }
        }
        return "\"" + text.replace("\"", "\"\"") + "\""
    }

    /** Whether the part from [start] up to the next separator begins like a formula, after quotes and characters that do not show. */
    private fun String.startsFormula(start: Int): Boolean {
        for (index in start..lastIndex) {
            val char = this[index]
            if (char in SEPARATORS) return false
            if (char != '"' && !char.isWhitespace() && char.category !in UNSEEN) return char in FORMULA_STARTS
        }
        return false
    }

    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\uFF1D', '\uFF0B', '\uFF0D', '\uFF20')
    private val CONTROL_STARTS = setOf('\t', '\r', '\n')

    /** Where a spreadsheet may begin a new cell inside a quoted one. */
    private val SEPARATORS = CONTROL_STARTS + ';'

    /**
     * What a spreadsheet may drop or skip: a NUL, a no-break space, a zero-width space, a direction mark. A character above
     * U+FFFF is two surrogates here; all of them are looked past, because some, such as the tag U+E0001, do not show.
     */
    private val UNSEEN = setOf(CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.SPACE_SEPARATOR, CharCategory.SURROGATE)
}
