package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SuggestionRequest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/**
 * The palette in the matrix, with rows built by the real resolver and the domain's suggestions over the fixture catalog,
 * three clusters and a namespace listing.
 */
class PaletteScreenshotTest {
    private val history = PickerHistory(
        favourites = listOf("deploy kube-system", "po -l app=api"),
        recents = listOf("wd -A", "ns payments", "svc"),
    )
    private val pods = listOf(
        Fixtures.podRow("api-7d9f8-x2k4q", namespace = "payments"),
        Fixtures.podRow("api-7d9f8-9mzt1", namespace = "payments", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
        Fixtures.podRow("api-gateway-6b5d-pq2rs", namespace = "payments", state = HealthState.PROGRESSING, reason = "ContainerCreating"),
    )
    private val lab = Fixtures.cluster(writePolicy = WritePolicy.OPEN, defaultNamespace = "apps")
    private val clusters = listOf(
        lab,
        Fixtures.cluster(id = "prod", name = "prod-eu-1", code = "PRD", environment = Environment.PRODUCTION),
        Fixtures.cluster(id = "stage", name = "staging", code = "STG", environment = Environment.STAGING, writePolicy = WritePolicy.OPEN),
    )
    private val browse = BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT)

    /** The listing as `ObserveNamespaces` gives it: `shop` is current, `kube-system` and `payments` were used lately. */
    private fun namespaces(source: NamespaceSource, names: List<String>, failure: KubeFailure? = null) = NamespaceChoices(
        names = names,
        source = source,
        current = NamespaceScope.Named("shop"),
        previous = NamespaceScope.Named("payments"),
        favourites = emptyList(),
        recents = listOf("kube-system", "payments"),
        manualEntry = source != NamespaceSource.LISTED,
        failure = failure,
    )

    private val listed = namespaces(
        NamespaceSource.LISTED,
        listOf("apps", "cert-manager", "default", "flux-system", "kube-node-lease", "kube-public", "kube-system", "payments", "shop"),
    )

    /** What `ObserveNamespaces` falls back to: the kubeconfig namespace, the current, previous and recent ones. */
    private val remembered = listOf("apps", "shop", "payments", "kube-system")

    private fun state(
        line: String,
        catalog: KindCatalog = Fixtures.catalog,
        objects: List<ResourceRow> = emptyList(),
        namespaces: NamespaceChoices? = null,
        notice: PaletteNotice? = null,
        role: AccessRole? = null,
        selection: ObjectRef? = null,
    ): PaletteState {
        // What `CheckPaletteVerb` and `ObserveKinds` make of the role's rules review in the namespace in view.
        val denied = if (role != null && selection != null && line == "logs") {
            (role.rules.check(ActionPermissions.LOGS, "shop") as? AccessAnswer.Denied)
                // The permission cache fills in whom it was denied to; with that the row offers Copy check.
                ?.let { mapOf(PaletteVerb.LOGS to it.missing.copy(subject = role.subject)) }
        } else {
            null
        }
        val restricted = PaletteRows.Restricted(
            role?.let { acting ->
                catalog.preferred
                    .filter { acting.rules.check(AccessQuery("list", it.group, it.plural), "shop") is AccessAnswer.Denied }
                    .map { it.groupKind }
                    .toSet()
            }.orEmpty(),
            browse.namespace,
        )
        val context = PaletteContext(browse, catalog, clusters, selection = selection, denied = denied.orEmpty())
        val suggestions = PaletteSuggestions.of(SuggestionRequest(line, line.length, context), namespaces)
        val command = suggestions.topHit ?: line
        val resolution = ResolvePaletteCommand(TestWriteAuthority(sha256 = FakeSha256).guard)(command, context)
        return PaletteState(
            input = line,
            caret = line.length,
            rows = PaletteRows.build(line, command, resolution, suggestions, catalog, clusters, history, objects, restricted),
            kindsKnown = true,
            accept = suggestions.accept,
            ghost = suggestions.ghost,
            notice = notice,
        )
    }

    private fun palette(name: String, state: PaletteState) =
        ScreenshotMatrix.capture("palette-$name") { PaletteScreen(state, onIntent = {}) }

    @Test fun `empty with pins and recents`() = palette("empty", state(""))

    @Test fun `kinds completing a word`() = palette("kinds", state("de"))

    @Test fun `a resolved line`() = palette("resolved", state("deploy kube-system /api"))

    /** A selector of several requirements and a text filter go with the kind. */
    @Test fun `a line with a label selector`() = palette("selector", state("po shop -l env in (prod, staging),tier=web /api"))

    /** A selector the server would refuse: the reason in place of what the line would do, nothing runs. */
    @Test fun `a refused label selector`() = palette("selector-refused", state("po -l env in (prod, staging"))

    @Test fun `ambiguous kind`() = palette(
        "ambiguous",
        state("wd", KindCatalog(Fixtures.catalog.types + Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget")))),
    )

    @Test fun `write verb not available`() = palette("not-available", state("restart"))

    @Test fun `object search`() = palette("objects", state("api", objects = pods))

    @Test fun `namespaces matching the word with the best match as top hit and ghost`() =
        palette("namespaces", state("deploy kub", namespaces = listed))

    @Test fun `clusters for a context with their environment`() = palette("contexts", state("po kube-system @"))

    @Test fun `the parts that may follow a complete namespace`() = palette("next", state("deploy kube-system "))

    @Test fun `namespaces not listable fall back to remembered ones and say so`() = palette(
        "namespaces-forbidden",
        state(
            "deploy ",
            namespaces = namespaces(
                NamespaceSource.FALLBACK,
                remembered,
                KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null),
            ),
            notice = PaletteNotice.FORBIDDEN,
        ),
    )

    /** Backlog M4-3: the palette finds the kinds each of the three roles may not list and labels them restricted. */
    @Test fun `kinds of the three roles with the restricted ones labelled`() = AccessRoles.all.forEach { role ->
        palette("kinds-${roleName(role)}", state("s", role = role))
    }

    @Test fun `a restricted kind still resolves and says what to expect`() =
        palette("restricted-kind", state("secrets", role = AccessRoles.namespaceViewer))

    /** Backlog M4-3: `logs` for the three roles on a pod; the narrow role lacks `get pods/log` and is told ahead of time. */
    @Test fun `logs of the three roles with the denied one named`() = AccessRoles.all.forEach { role ->
        palette("logs-${roleName(role)}", state("logs", role = role, selection = ObjectRef(GroupKind.POD, "shop", "api-7d9f8-x2k4q")))
    }

    @Test fun `access opens My Access`() = palette("access", state("access"))

    private fun roleName(role: AccessRole) = when (role) {
        AccessRoles.clusterAdmin -> "cluster-admin"
        AccessRoles.namespaceViewer -> "namespace-viewer"
        else -> "narrow-role"
    }

    @Test fun `namespaces still loading offer remembered ones and a quiet notice`() = palette(
        "namespaces-loading",
        state("deploy ", namespaces = namespaces(NamespaceSource.FALLBACK, remembered), notice = PaletteNotice.LOADING),
    )
}
