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
import kotlin.time.Instant

class ExportActionLogTest {
    private val entry = ActionLogEntry(
        at = Instant.parse("2026-12-08T09:30:00Z"),
        attempt = "a-1",
        cluster = ClusterId("prod"),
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
        assertEquals(
            "time,attempt,cluster,code,environment,identity,verb,group,kind,namespace,objects,subresource,tier,dry_run,result,detail," +
                "origin\r\n" +
                "2026-12-08T09:30:00Z,a-1,prod,PRD,PRODUCTION,ada@example.com,DELETE,,Pod,shop,api-1,,T2_DESTRUCTIVE_SMALL,false," +
                "SUCCEEDED,,\r\n" +
                "2026-12-08T09:30:00Z,a-2,prod,PRD,PRODUCTION,ada@example.com,SCALE,apps,Deployment,shop,api,,T2_DESTRUCTIVE_SMALL,false," +
                "STARTED,,\r\n" +
                "2026-12-08T09:30:00Z,a-2,prod,PRD,PRODUCTION,ada@example.com,SCALE,apps,Deployment,shop,api,,T2_DESTRUCTIVE_SMALL,false," +
                "CANCELLED,,\r\n",
            ExportActionLog(log)(),
        )
    }

    @Test
    fun aPacksActionNamesItsOriginInTheLastColumn() = runTest {
        val log = FakeActionLogStore()
        log.append(entry.copy(verb = ActionVerb.PATCH, origin = "flux pack: flux-kustomization/suspend"))
        val row = ExportActionLog(log)().split("\r\n")[1]
        assertEquals("flux pack: flux-kustomization/suspend", row.substringAfterLast(","))
    }

    @Test
    fun textFromTheClusterCannotBecomeAFormulaOrBreakTheRow() {
        assertEquals("'=HYPERLINK(\"x\")".let { "\"" + it.replace("\"", "\"\"") + "\"" }, ActionLogCsv.cell("=HYPERLINK(\"x\")"))
        assertEquals("'@sum", ActionLogCsv.cell("@sum"))
        assertEquals("'-1", ActionLogCsv.cell("-1"))
        assertEquals("\"a,b\"", ActionLogCsv.cell("a,b"))
        assertEquals("\"line\nbreak\"", ActionLogCsv.cell("line\nbreak"))
        assertEquals("plain", ActionLogCsv.cell("plain"))
    }

    @Test
    fun aFormulaBehindWhiteSpaceOrInFullwidthFormIsDefusedToo() {
        // Spreadsheets skip leading spaces, a no-break space included, and some read the fullwidth signs as formulas.
        assertEquals("' =1+1", ActionLogCsv.cell(" =1+1"))
        assertEquals("'\u00A0=1+1", ActionLogCsv.cell("\u00A0=1+1"))
        assertEquals("'\uFEFF@sum", ActionLogCsv.cell("\uFEFF@sum"))
        for (sign in listOf("\uFF1D", "\uFF0B", "\uFF0D", "\uFF20")) assertEquals("'${sign}A1", ActionLogCsv.cell("${sign}A1"), sign)
        assertEquals("'\tx", ActionLogCsv.cell("\tx"))
        assertEquals("a-b", ActionLogCsv.cell("a-b"))
        assertEquals("  ", ActionLogCsv.cell("  "))
    }
}
