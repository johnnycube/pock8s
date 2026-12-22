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
 * Identity, names and kinds come from the cluster. A cell whose first character other than white space (a no-break
 * space counts as white space) is `=`, `+`, `-` or `@`, or their fullwidth forms, and a cell that starts with a tab or
 * a line break, gets a leading apostrophe, so a spreadsheet shows it as text instead of running it as a formula (CSV
 * injection); cells with a comma, a quote or a line break are quoted.
 *
 * The `attempt` column ties the STARTED line of a sent write to its outcome line. The `origin` column, last so a sheet
 * made for the older columns still reads them, names a built-in pack's action (0.5 step A4b).
 */
object ActionLogCsv {
    val HEADER: List<String> = listOf(
        "time", "attempt", "cluster", "code", "environment", "identity", "verb", "group", "kind", "namespace", "objects",
        "subresource", "tier", "dry_run", "result", "detail", "origin",
    )

    fun format(entries: List<ActionLogEntry>): String = buildString {
        appendRow(HEADER)
        entries.forEach { entry ->
            appendRow(
                listOf(
                    entry.at.toString(),
                    entry.attempt,
                    entry.cluster.value,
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
                ),
            )
        }
    }

    private fun StringBuilder.appendRow(cells: List<String>) {
        cells.joinTo(this, ",") { cell(it) }
        append("\r\n")
    }

    internal fun cell(value: String): String {
        val first = value.firstOrNull { !it.isWhitespace() && it !in HIDDEN_SPACES }
        val formula = (value.isNotEmpty() && value[0] in CONTROL_STARTS) || (first != null && first in FORMULA_STARTS)
        val text = if (formula) "'$value" else value
        val quote = text.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (quote) "\"" + text.replace("\"", "\"\"") + "\"" else text
    }

    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\uFF1D', '\uFF0B', '\uFF0D', '\uFF20')
    private val CONTROL_STARTS = setOf('\t', '\r', '\n')

    /** Spaces a spreadsheet may skip that `isWhitespace` does not cover on every platform. */
    private val HIDDEN_SPACES = setOf('\u00A0', '\u2007', '\u202F', '\uFEFF', '\u200B')
}
