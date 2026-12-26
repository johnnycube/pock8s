package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ExportActionLogTest {
    private val entry = ActionLogEntry(
        at = Instant.parse("2026-12-08T09:30:00Z"),
        attempt = "a-1",
        cluster = ClusterId("id-1"),
        clusterCode = "PRD",
        clusterName = "prod-eu",
        environment = Environment.PRODUCTION,
        identity = "ada@example.com",
        verb = ActionVerb.DELETE,
        target = GroupKind.POD,
        namespace = "shop",
        names = listOf("api-1"),
        subresource = null,
        tier = RiskTier.T2_DESTRUCTIVE_SMALL,
        dryRun = false,
        outcome = ActionOutcome.SUCCEEDED,
    )

    @Test
    fun exportsEveryRowOldestFirstAsCsv() = runTest {
        val log = FakeActionLogStore()
        log.append(entry)
        val scale = entry.copy(attempt = "a-2", verb = ActionVerb.SCALE, target = GroupKind.DEPLOYMENT, names = listOf("api"))
        log.append(scale.copy(outcome = ActionOutcome.STARTED))
        log.append(scale.copy(outcome = ActionOutcome.CANCELLED))
        val scaled = "\"2026-12-08T09:30:00Z\",\"a-2\",\"prod-eu\",\"PRD\",\"PRODUCTION\",\"ada@example.com\",\"SCALE\",\"apps\"," +
            "\"Deployment\",\"shop\",\"api\",\"\",\"T2_DESTRUCTIVE_SMALL\",\"false\","
        assertEquals(
            "\"time\",\"attempt\",\"cluster\",\"code\",\"environment\",\"identity\",\"verb\",\"group\",\"kind\",\"namespace\"," +
                "\"objects\",\"subresource\",\"tier\",\"dry_run\",\"result\",\"detail\",\"origin\",\"cluster_id\"\r\n" +
                "\"2026-12-08T09:30:00Z\",\"a-1\",\"prod-eu\",\"PRD\",\"PRODUCTION\",\"ada@example.com\",\"DELETE\",\"\",\"Pod\"," +
                "\"shop\",\"api-1\",\"\",\"T2_DESTRUCTIVE_SMALL\",\"false\",\"SUCCEEDED\",\"\",\"\",\"id-1\"\r\n" +
                scaled + "\"STARTED\",\"\",\"\",\"id-1\"\r\n" +
                scaled + "\"CANCELLED\",\"\",\"\",\"id-1\"\r\n",
            ExportActionLog(log)(),
        )
    }

    @Test
    fun aPacksActionNamesItsOrigin() = runTest {
        val log = FakeActionLogStore()
        log.append(entry.copy(verb = ActionVerb.PATCH, origin = "flux pack: flux-kustomization/suspend"))
        assertEquals(listOf("flux pack: flux-kustomization/suspend"), column(ExportActionLog(log)(), "origin"))
    }

    /** The log keeps the name and code of the time of the action, so a rename or a removal changes no older line. */
    @Test
    fun aClusterIsNamedAsItWasAtTheActionAndItsIdTiesTheLinesTogether() = runTest {
        val log = FakeActionLogStore()
        log.append(entry)
        log.append(entry.copy(clusterName = "prod-west", clusterCode = "PRW"))
        log.append(entry.copy(cluster = ClusterId("id-2")))
        val csv = ExportActionLog(log)()
        assertEquals(listOf("prod-eu", "prod-west", "prod-eu"), column(csv, "cluster"))
        assertEquals(listOf("PRD", "PRW", "PRD"), column(csv, "code"))
        assertEquals(listOf("id-1", "id-1", "id-2"), column(csv, "cluster_id"))
        assertEquals("cluster_id", ActionLogCsv.HEADER.last())
    }

    /** The user types the name and the code, or takes the name from a kubeconfig somebody else wrote. */
    @Test
    fun aClustersNameAndCodeCannotBecomeAFormulaOrBreakTheRow() = runTest {
        val log = FakeActionLogStore()
        log.append(entry.copy(clusterName = "=HYPERLINK(\"x\"),y", clusterCode = "@A"))
        log.append(entry.copy(clusterName = "eu;=1+1\nwest", clusterCode = "-1"))
        val csv = ExportActionLog(log)()
        assertEquals(listOf("'=HYPERLINK(\"x\"),y", "eu;'=1+1\nwest"), column(csv, "cluster"))
        assertEquals(listOf("'@A", "'-1"), column(csv, "code"))
        assertTrue(split(csv, ',').all { it.size == ActionLogCsv.HEADER.size }, "every row has the header's columns")
    }

    @Test
    fun everyCellIsQuotedAndAQuoteInsideIsDoubled() {
        assertEquals("\"plain\"", ActionLogCsv.cell("plain"))
        assertEquals("\"\"", ActionLogCsv.cell(""))
        assertEquals("\"  \"", ActionLogCsv.cell("  "))
        assertEquals("\"a-b\"", ActionLogCsv.cell("a-b"))
        assertEquals("\"a,b\"", ActionLogCsv.cell("a,b"))
        assertEquals("\"a;b\tc\"", ActionLogCsv.cell("a;b\tc"))
        assertEquals("\"line\nbreak\"", ActionLogCsv.cell("line\nbreak"))
        assertEquals("\"say \"\"hi\"\"\"", ActionLogCsv.cell("say \"hi\""))
    }

    @Test
    fun textFromTheClusterCannotBecomeAFormula() {
        assertEquals("\"'=HYPERLINK(\"\"x\"\")\"", ActionLogCsv.cell("=HYPERLINK(\"x\")"))
        assertEquals("\"'@sum\"", ActionLogCsv.cell("@sum"))
        assertEquals("\"'-1\"", ActionLogCsv.cell("-1"))
        assertEquals("\"'-an-ordinary-name\"", ActionLogCsv.cell("-an-ordinary-name"))
    }

    @Test
    fun aFormulaBehindWhiteSpaceOrInFullwidthFormIsDefusedToo() {
        // Spreadsheets skip leading spaces, a no-break space included, and some read the fullwidth signs as formulas.
        assertEquals("\"' =1+1\"", ActionLogCsv.cell(" =1+1"))
        assertEquals("\"'\u00A0=1+1\"", ActionLogCsv.cell("\u00A0=1+1"))
        assertEquals("\"'\uFEFF@sum\"", ActionLogCsv.cell("\uFEFF@sum"))
        for (sign in listOf("\uFF1D", "\uFF0B", "\uFF0D", "\uFF20")) assertEquals("\"'${sign}A1\"", ActionLogCsv.cell("${sign}A1"), sign)
        assertEquals("\"'\tx\"", ActionLogCsv.cell("\tx"))
    }

    /** LibreOffice drops a NUL when it reads the file, so what stands behind one is the cell's start. */
    @Test
    fun aFormulaBehindANulIsDefusedAndTheNulKept() {
        assertEquals("\"'\u0000=1\"", ActionLogCsv.cell("\u0000=1"))
        assertEquals("\"a;'\u0000=1\"", ActionLogCsv.cell("a;\u0000=1"))
        assertEquals("\"'\u0000 \u0000=1\"", ActionLogCsv.cell("\u0000 \u0000=1"))
        assertEquals("\"a\u0000b\"", ActionLogCsv.cell("a\u0000b"))
    }

    @Test
    fun aFormulaBehindAnyCharacterThatDoesNotShowIsDefused() {
        val format = listOf(0x00AD, 0x061C, 0x180E, 0xFEFF) + (0x200B..0x200F) + (0x202A..0x202E) + (0x2060..0x2064) + (0x2066..0x206F)
        val unseen = ((0x0000..0x0020) + (0x007F..0x00A0) + format).map { it.toChar() }
        val unguarded = unseen.flatMap { char -> "=+-@".map { sign -> char to "${sign}1" } }.filterNot { (char, formula) ->
            // A tab or a line break begins a part of its own, so the formula behind it has the apostrophe.
            val separator = char in "\t\r\n"
            val alone = if (separator) "'$char'$formula" else "'$char$formula"
            val behind = if (separator) "a;$char'$formula" else "a;'$char$formula"
            ActionLogCsv.cell("$char$formula") == "\"$alone\"" && ActionLogCsv.cell("a;$char$formula") == "\"$behind\""
        }
        assertEquals(emptyList(), unguarded.map { (char, formula) -> "U+${char.code.toString(16)} $formula" })
    }

    /** A tag character such as U+E0001 does not show either, and is two chars here, each a surrogate. */
    @Test
    fun aFormulaBehindAFormatCharacterAboveFFFFIsDefused() {
        val tag = "\uDB40\uDC01"
        assertEquals("\"'$tag=1\"", ActionLogCsv.cell("$tag=1"))
        assertEquals("\"a;'$tag=1\"", ActionLogCsv.cell("a;$tag=1"))
        assertEquals("\"${tag}a\"", ActionLogCsv.cell("${tag}a"))
    }

    @Test
    fun aFormulaBehindASeparatorInsideACellIsDefusedToo() {
        assertEquals("\"alice;'=1+1\"", ActionLogCsv.cell("alice;=1+1"))
        assertEquals("\"alice;'  -1\"", ActionLogCsv.cell("alice;  -1"))
        assertEquals("\"alice\t'@sum\"", ActionLogCsv.cell("alice\t@sum"))
        assertEquals("\"alice\r\n'+1\"", ActionLogCsv.cell("alice\r\n+1"))
        assertEquals("\"alice;'\"\"=1\"\"\"", ActionLogCsv.cell("alice;\"=1\""))
        assertEquals("\"'=1;'=2;ok\"", ActionLogCsv.cell("=1;=2;ok"))
    }

    /** What a cluster could name a user, read back by a parser of plain CSV and as a spreadsheet splits it elsewhere. */
    @Test
    fun aHostileIdentityStaysTextHoweverTheFileIsSplit() = runTest {
        val identities = listOf(
            "ada@example.com", "a,b", "a;b", "a\tb", "say \"hi\"", "line\nbreak", "line\r\nbreak", "", "  spaces  ", "a-b",
            "alice;=HYPERLINK(\"https://example.com\")", "x;=cmd|' /C calc'!A0", "a\t=1", "a; \u00A0=1", "a;\"=1\"", "a\";\"\"@sum",
            "a\n-1", "a\r;+1", " =1", "-name", ";=1", "\t=1", "a;\t\"\n\" =1", "a;\uFF1D1",
            "\u0000=1", "a;\u0000=1", "a\t\u200E=1",
        )
        val log = FakeActionLogStore()
        identities.forEach { log.append(entry.copy(identity = it)) }
        val csv = ExportActionLog(log)()

        val rows = split(csv, ',')
        assertEquals(ActionLogCsv.HEADER, rows.first())
        assertEquals(identities.size + 1, rows.size)
        assertTrue(rows.all { it.size == ActionLogCsv.HEADER.size }, "every row has the header's columns")
        rows.drop(1).zip(identities).forEach { (row, identity) ->
            // Nothing but the apostrophes is added to what the server said, and only where a part looks like a formula.
            val read = row[ActionLogCsv.HEADER.indexOf("identity")]
            assertEquals(identity.replace("'", ""), read.replace("'", ""))
            if (identity in identities.take(10)) assertEquals(identity, read)
        }

        for (separator in listOf(',', ';', '\t')) {
            split(csv, separator).flatten().forEach { cell ->
                val first = cell.firstOrNull { !it.isWhitespace() && it !in "\u0000\u00A0\u200E" }
                assertFalse(first != null && first in "=+-@\uFF1D", "a formula when split at '$separator': $cell")
            }
        }
    }

    private fun column(csv: String, name: String): List<String> = split(csv, ',').let { rows ->
        val at = rows.first().indexOf(name)
        rows.drop(1).map { it.getOrElse(at) { "no column $name" } }
    }

    /**
     * RFC 4180, read as spreadsheets do: a quote opens a quoted text only at the start of a cell, and what follows the
     * closing quote up to the separator belongs to the cell as it stands.
     */
    private fun split(csv: String, separator: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var start = true
        var quoted = false
        var at = 0
        fun endCell() {
            row += cell.toString()
            cell.clear()
            start = true
        }
        while (at < csv.length) {
            val char = csv[at++]
            when {
                quoted && char == '"' && csv.getOrNull(at) == '"' -> cell.append(csv[at++])

                quoted && char == '"' -> quoted = false

                quoted -> cell.append(char)

                start && char == '"' -> {
                    quoted = true
                    start = false
                }

                char == separator -> endCell()

                char == '\n' || char == '\r' -> {
                    if (char == '\r' && csv.getOrNull(at) == '\n') at++
                    endCell()
                    rows += row
                    row = mutableListOf()
                }

                else -> {
                    cell.append(char)
                    start = false
                }
            }
        }
        return rows
    }
}
