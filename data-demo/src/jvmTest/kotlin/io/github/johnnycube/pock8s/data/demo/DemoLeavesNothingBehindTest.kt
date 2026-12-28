package io.github.johnnycube.pock8s.data.demo

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.johnnycube.pock8s.data.db.JvmDatabases
import io.github.johnnycube.pock8s.data.db.Pock8sDatabase
import io.github.johnnycube.pock8s.data.db.SqlActionLog
import io.github.johnnycube.pock8s.data.db.SqlClusterRepository
import io.github.johnnycube.pock8s.data.db.SqlClusterSettingsStore
import io.github.johnnycube.pock8s.data.db.SqlClusterSummaryStore
import io.github.johnnycube.pock8s.data.db.SqlIdentityConsentStore
import io.github.johnnycube.pock8s.data.db.SqlIdentityRepository
import io.github.johnnycube.pock8s.data.db.SqlNavigationStateStore
import io.github.johnnycube.pock8s.data.db.SqlSecurityLog
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.SettingsDecision
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.ClusterTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.KindTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.NamespaceTarget
import io.github.johnnycube.pock8s.domain.usecase.browse.RecordPaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.SafetyChange
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.write.ChangeHoldAnswer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The demo is added, used and removed through the app's own steps, on the app's own database. Afterwards every table is as it was,
 * but for the security log, whose lines no removal deletes: it keeps the kinds of [ALLOWED] and no other. That the app writes no file
 * or preference for the demo is `DemoWiringTest`'s, in the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoLeavesNothingBehindTest {
    /** The app's stores on one database, and the demo's kit on them. */
    private class Rig(private val test: TestScope) {
        private val context = StandardTestDispatcher(test.testScheduler)
        private val driver: SqlDriver = JvmDatabases.inMemory()
        private val database = Pock8sDatabase(driver)
        val clusters = SqlClusterRepository(database, context)
        val navigation = SqlNavigationStateStore(database, context)
        val summaries = SqlClusterSummaryStore(database, context)
        val settings = SqlClusterSettingsStore(database, context)
        val kit = DemoKit(test, clusters, SqlActionLog(database, context))
        val security = SqlSecurityLog(database, context, kit.clock)
        val oidc = FakeOidcLogin()
        private val store =
            ClusterStore(clusters, SqlIdentityRepository(database, context), SqlIdentityConsentStore(database, context), kit.vault)
        val add = AddDemoCluster(clusters, DemoClusterRow(), kit.clock)
        val remove =
            RemoveCluster(clusters, store, kit.sessions, navigation, oidc, kit.clock, security, kit.forwards, kit.authority.window)
        private val safety =
            ChangeClusterSafety(clusters, AuthorizeSecuritySettings(kit.verifier, security), FakeSha256, kit.sessions)

        /** A setting changed as the settings screen does it: asked, confirmed with what the answer names, saved. */
        suspend fun lower(change: SafetyChange) {
            val asked = assertIs<SettingsDecision.RequiresReauth>(safety(ClusterId.DEMO, change).value(), "$change")
            val proof = kit.verifier.issue(asked.purpose)
            assertIs<SettingsDecision.Allowed>(safety(ClusterId.DEMO, change, proof).value(), "$change")
        }

        /** Every table of the database with every row, each as its columns' texts. A new table is read without being named here. */
        fun tables(): Map<String, List<String>> =
            rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").associate { (table) ->
                val columns = rows("SELECT name FROM pragma_table_info('$table')").map { it.single() }
                val every = columns.joinToString(" || '|' || ") { "coalesce(CAST($it AS TEXT), '-')" }
                "$table" to rows("SELECT $every FROM $table ORDER BY 1").map { "${it.single()}" }
            }

        private fun rows(sql: String): List<List<String?>> = driver.executeQuery(
            identifier = null,
            sql = sql,
            mapper = { cursor -> QueryResult.Value(buildList { while (cursor.next().value) add(listOf(cursor.getString(0))) }) },
            parameters = 0,
        ).value
    }

    @Test
    fun addedUsedAndRemovedTheDemoLeavesOnlyLinesOfTheSecurityLog() = runTest {
        val rig = Rig(this)
        // A cluster of the user's own, which stays as it is.
        val own = Fixtures.cluster("own")
        rig.clusters.save(own)
        SwitchCluster(rig.clusters, rig.navigation)(ClusterTarget.To(own.id)).value()
        val before = rig.tables()
        assertTrue(before.keys.containsAll(TABLES_OF_THE_DEMO + "action_log" + "identity" + "http_cache"), "${before.keys}")
        assertEquals(emptyList(), before.getValue("security_log"))

        rig.add().value()
        browse(rig)
        change(rig)
        val forward = assertIs<PortForwardStart.Active>(rig.kit.forward(PortForwardTarget(HEALTHY_API_POD, 9000)))
        lower(rig)

        // Else the comparison below would hold for a demo that was never used.
        val used = rig.tables()
        for (table in TABLES_OF_THE_DEMO) assertTrue(used.getValue(table).any { ClusterId.DEMO.value in it }, table)
        assertEquals(before.getValue("action_log"), used.getValue("action_log"))

        assertTrue(rig.kit.vault.entries.isEmpty() && rig.kit.vault.deleted.isEmpty())

        rig.remove(ClusterId.DEMO).value()
        testScheduler.runCurrent()

        val after = rig.tables()
        assertEquals(before - "security_log", after - "security_log")
        val lines = rig.security.newest(100).first()
        assertEquals(ALLOWED, lines.map { it.kind }.toSet())
        assertTrue(lines.all { it.cluster == ClusterId.DEMO })
        assertEquals(1, lines.count { it.kind == "CLUSTER_REMOVED" })

        // And nothing of it is left running.
        val stopped = PortForwardState.Stopped(PortForwardStopReason.CLUSTER_REMOVED, forward.localPort)
        assertEquals(stopped, rig.kit.forwards.entries.value.single().state)
        assertTrue(rig.kit.listeners.opened.all { it.isClosed })
        assertEquals(KubeFailure.UnknownCluster(ClusterId.DEMO), rig.kit.sessions.open(ClusterId.DEMO).failureOrNull())

        // None of it stored a credential, logged in or asked the gateway. The removal clears the names a cluster's entries have, as
        // for every cluster; there is nothing under the demo's.
        assertTrue(rig.kit.vault.entries.isEmpty())
        assertEquals(VaultRef.allOf(ClusterId.DEMO).toSet(), rig.kit.vault.deleted.toSet())
        assertTrue(rig.oidc.logins.isEmpty() && rig.oidc.logouts.isEmpty())
        assertTrue(rig.kit.gateway.configs.isEmpty())

        // Added again it has its own settings: none that was lowered comes back.
        rig.add().value()
        assertEquals(DemoClusterRow().addedAt(rig.kit.clock.now()), rig.clusters.find(ClusterId.DEMO))
    }

    /** What the lists, the pickers, Home and the cluster's own settings store as somebody looks around. */
    private suspend fun TestScope.browse(rig: Rig) {
        val navigation = rig.navigation
        SwitchCluster(rig.clusters, navigation)(ClusterTarget.To(ClusterId.DEMO)).value()
        SwitchNamespace(navigation)(ClusterId.DEMO, NamespaceTarget.To(SHOP)).value()
        SwitchKind(navigation)(ClusterId.DEMO, KindTarget.To(GroupKind.DEPLOYMENT)).value()
        SaveListPrefs(navigation)(ClusterId.DEMO, GroupKind.POD, ListPrefs(SortOrder(SortKey.Age, descending = true)))
        RecordPaletteCommand(navigation)(ClusterId.DEMO, "deploy shop")
        SetFavourite(navigation)(ClusterId.DEMO, HistoryType.NAMESPACE, "shop", favourite = true).value()
        ChangeHoldAnswer(rig.settings)(ClusterId.DEMO, HoldAnswer.TYPE).value()
        rig.settings.update(ClusterId.DEMO) { it.copy(prometheus = PrometheusSetting(dismissed = PrometheusWarning.NOT_INSTALLED)) }
        val summaries = RefreshClusterSummaries(rig.kit.sessions, rig.clusters, navigation, rig.summaries, rig.kit.clock, rig.kit.time)
        summaries(listOf(ClusterId.DEMO)).toList().single().outcome.value()
        val session = rig.kit.session()
        for (type in KINDS) session.table(type.groupKind)
        session.logs.stream(LogSource("shop", CRASHING_POD.name, "api"), LogRequest(follow = false, previous = true)).toList()
        DemoUsageRig(rig.kit, backgroundScope).of(UsageTarget.Pods(null))
    }

    /** What asks for the write window or a prompt. */
    private suspend fun TestScope.change(rig: Rig) {
        val kit = rig.kit
        kit.openWindow()
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(3))
        val terminal = OpenExecSession(kit.gate)(
            ClusterId.DEMO,
            ExecTarget(HEALTHY_API_POD, "api"),
            TerminalSize(80, 24),
            Confirmation.Typed("api"),
            backgroundScope,
        ).last()
        val shell = assertIs<ExecProgress.Running>(terminal).connection
        shell.write("hostname\rexit\r".encodeToByteArray())
        assertTrue(shell.output.toList().isNotEmpty())
        val helm = DemoHelmRig(kit, rig.security)
        assertIs<HelmValuesRead.Shown>(helm.values(helm.release(3)))
    }

    /** The three settings that protect less than the row does at first. The environment goes first: production asks for the others. */
    private suspend fun lower(rig: Rig) {
        rig.lower(SafetyChange(environment = Environment.LAB))
        rig.lower(SafetyChange(writePolicy = WritePolicy.OPEN))
        rig.lower(SafetyChange(execCountsAsWrite = false))
    }

    private companion object {
        /** What the security log may keep of a removed demo, by kind. No removal deletes its lines, for the demo as for any cluster. */
        val ALLOWED = setOf(
            // The values of a Helm release were shown, after a prompt.
            "SECRET_VALUES_SHOWN",
            // A setting that protects was lowered, after a prompt.
            "ENVIRONMENT",
            "WRITE_POLICY",
            "EXEC_POLICY",
            // The removal itself.
            "CLUSTER_REMOVED",
        )

        /** Where a visit to the demo writes, all of it gone with the cluster's row. */
        val TABLES_OF_THE_DEMO = setOf(
            "cluster",
            "selection",
            "cluster_nav_state",
            "recent",
            "favourite",
            "list_prefs",
            "cluster_summary",
            "cluster_settings",
        )
    }
}
