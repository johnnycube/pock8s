package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.edit.LineDiff
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmHook
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmReleaseSummary
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealRequest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal val compactLight = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
internal val mediumLight = ScreenshotVariant(ScreenshotSize.MEDIUM, ScreenshotTheme.LIGHT)
internal val expandedLight = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)

/** A UI test in a window of [variant]'s size; `RecreationTester` owns `setContent`, so no `ScreenshotMatrix.render`. */
@OptIn(ExperimentalTestApi::class)
internal fun uiTest(variant: ScreenshotVariant, block: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(
    width = variant.size.width,
    height = variant.size.height,
    testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    block = block,
)

/** Screen states of the Helm screens, as the ViewModels make them; the values only through a real reveal. */
internal object HelmScreens {
    /** 22 December 2026, 08:00 UTC; the fixtures' revisions are minutes to days before. */
    val now: Instant = Instant.fromEpochSeconds(1_797_926_400)

    private fun ago(seconds: Long): Long = now.epochSeconds - seconds

    /** The list as it opens: from labels only, no chart read until Show charts. */
    fun labelsOnlyList(): HelmListState = list().copy(chartsAsked = false, charts = emptyMap())

    /** The list after Show charts: each row's chart read, failed or on its way. */
    fun list(): HelmListState = HelmListState(
        clusterLabel = "homelab",
        scope = NamespaceScope.All,
        phase = HelmListPhase.Ready,
        releases = listOf(
            HelmReleaseSummary(HelmFixtures.entry("cert-manager", 4, "cert-manager", modifiedAt = ago(3 * 86_400)), 4),
            HelmReleaseSummary(
                HelmFixtures.entry("ingress-nginx", 12, "ingress", HelmStatus.FAILED, ago(1_800)),
                10,
                mayBeIncomplete = true,
            ),
            HelmReleaseSummary(HelmFixtures.entry("grafana", 7, "monitoring", HelmStatus.PENDING_UPGRADE, ago(45)), 7),
            HelmReleaseSummary(HelmFixtures.entry("loki", 2, "monitoring", modifiedAt = ago(7_200)), 2),
            HelmReleaseSummary(
                HelmFixtures.entry("a-release-name-of-fifty-three-characters-long-the-max", 1, "team-a", modifiedAt = null),
                1,
            ),
        ),
        unreadable = 1,
        more = true,
        listed = true,
        answeredAt = now - 12.minutes,
        now = now,
        chartsAsked = true,
        charts = mapOf(
            HelmRowKey("cert-manager", "cert-manager", 4) to HelmChartCell.Read(HelmChart("cert-manager", "v1.16.2", "v1.16.2")),
            HelmRowKey("ingress", "ingress-nginx", 12) to HelmChartCell.NotRead,
            HelmRowKey("monitoring", "grafana", 7) to HelmChartCell.Read(HelmChart("grafana", "8.5.2", "11.3.0")),
            HelmRowKey("monitoring", "loki", 2) to HelmChartCell.Reading,
            HelmRowKey("team-a", "a-release-name-of-fifty-three-characters-long-the-max", 1) to
                HelmChartCell.Read(HelmChart("a-chart-with-a-long-name", "1.0.0-rc.1+build.20261222", null)),
        ),
    )

    /** The list denied: no `list` on Secrets in the namespace. */
    fun forbiddenList(): HelmListState = HelmListState(
        "homelab",
        NamespaceScope.Named("team-a"),
        HelmListPhase.Failed(KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "team-a", Fixtures.ada)),
        now = now,
    )

    fun emptyList(): HelmListState = HelmListState("homelab", NamespaceScope.Named("team-a"), HelmListPhase.Ready, listed = true, now = now)

    val history = listOf(
        HelmFixtures.entry("grafana", 7, "monitoring", HelmStatus.DEPLOYED, ago(45)),
        HelmFixtures.entry("grafana", 6, "monitoring", HelmStatus.FAILED, ago(3_600)),
        HelmFixtures.entry("grafana", 5, "monitoring", HelmStatus.SUPERSEDED, ago(86_400)),
        HelmFixtures.entry("grafana", 4, "monitoring", HelmStatus.SUPERSEDED, ago(5 * 86_400)),
    )

    const val MANIFEST = "---\n# Source: grafana/templates/secret.yaml\napiVersion: v1\nkind: Secret\nmetadata:\n  name: grafana\n" +
        "  labels:\n    app.kubernetes.io/managed-by: Helm\ntype: Opaque\ndata:\n" +
        "  admin-user: ⟪masked:0123456789abcdef0123456789abcdef:0⟫\n  admin-password: ⟪masked:0123456789abcdef0123456789abcdef:1⟫\n" +
        "---\n# Source: grafana/templates/service.yaml\napiVersion: v1\nkind: Service\nmetadata:\n  name: grafana\nspec:\n" +
        "  type: ClusterIP\n  ports:\n    - name: service\n      port: 80\n      targetPort: 3000\n"

    fun release(manifest: HelmManifest = HelmManifest.Sealed(MANIFEST, 2), owner: HelmOwner? = HelmOwner.Flux("flux-system", "grafana")) =
        HelmRelease(
            entry = history.first(),
            uid = "uid-grafana-7",
            chart = HelmChart("grafana", "8.5.2", "11.3.0"),
            description = "Upgrade complete",
            firstDeployed = "2026-12-17T08:00:00Z",
            lastDeployed = "2026-12-22T07:59:15Z",
            deleted = "",
            hasNotes = true,
            hooks = listOf(HelmHook("grafana-test", "Pod", "grafana/templates/tests/test.yaml", listOf("test"))),
            hasValues = true,
            applyMethod = "client-side apply",
            manifest = manifest,
            owner = owner,
        )

    fun state(tab: HelmTab, release: HelmRelease = release()): HelmReleaseState = HelmReleaseState(
        clusterLabel = "homelab",
        namespace = "monitoring",
        release = "grafana",
        tab = tab,
        history = HelmHistoryState.Ready(history, unreadable = 0, more = false),
        revision = 7,
        read = HelmReadState.Read(release),
        now = now,
        historyAt = now - 12.minutes,
        readAt = now - 12.minutes,
    )

    /** The revision before the newest one, with the command that rolls back to it. */
    fun earlier(): HelmReleaseState = state(HelmTab.OVERVIEW, release().copy(entry = history[1], uid = "uid-grafana-6")).copy(revision = 6)

    fun withheld(): HelmReleaseState = state(HelmTab.MANIFEST, release(HelmManifest.Withheld(ManifestProblem.Kind.TOO_LARGE), owner = null))

    fun diff(): HelmReleaseState {
        val before = MANIFEST.replace("port: 80", "port: 8080").replace("ClusterIP", "NodePort")
        val after = MANIFEST.replace("  type: ClusterIP\n", "  type: ClusterIP\n  sessionAffinity: None\n")
        val alike = { text: String -> DiffHelmRevisions.alike(text).lines() }
        val lines = LineDiff.folded(LineDiff.of(alike(before), alike(after)))
        return state(HelmTab.DIFF).copy(diff = HelmDiffState.Shown.of(HelmRevisionDiff.Shown(6, 7, lines, 0, 2)), diffTo = 7, diffFrom = 6)
    }

    fun diffWithheld(): HelmReleaseState {
        val withheld = HelmRevisionDiff.Withheld(6, ManifestProblem.Kind.TOO_MANY_DOCUMENTS)
        return state(HelmTab.DIFF).copy(diff = HelmDiffState.NotCompared(withheld), diffTo = 7, diffFrom = 6)
    }

    const val VALUES = "adminPassword: FAKE-test-password\ningress:\n  enabled: true\n  hosts:\n  - grafana.example.test\n" +
        "persistence:\n  enabled: true\n  size: 10Gi\n"
    const val NOTES = "1. Get your 'admin' user password by running:\n\n" +
        "   kubectl get secret --namespace monitoring grafana -o jsonpath=\"{.data.admin-password}\""
    const val DEFAULTS = "adminUser: admin\nreplicas: 1\nservice:\n  port: 80\n  type: ClusterIP\n"

    /** The values tab with the reveal open, its values read through a real grant of a test authority. */
    fun revealed(notesOpen: Boolean = true): HelmReleaseState {
        val harness = HelmHarness()
        harness.release(1)
        harness.decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 1, VALUES, NOTES, DEFAULTS) }
        val values = runBlocking {
            val secret = HelmFixtures.entry("web", 1).secret
            val opened = harness.useCases.requestSecretReveal(harness.cluster, secret, HelmHarness.STORAGE_UID) as RevealRequest.Opened
            (harness.useCases.revealHelmValues(opened.grant) as HelmValuesRead.Shown).values
        }
        return state(HelmTab.VALUES).copy(
            reveal = HelmRevealModel(HelmRevealPhase.Open, values, secondsLeft = 95, notesOpen = notesOpen),
        )
    }

    fun valuesClosed(): HelmReleaseState = state(HelmTab.VALUES).copy(
        reveal = HelmRevealModel(notice = HelmRevealNotice.Ended(RevealEnd.LOCKED_OR_BACKGROUND)),
    )
}
