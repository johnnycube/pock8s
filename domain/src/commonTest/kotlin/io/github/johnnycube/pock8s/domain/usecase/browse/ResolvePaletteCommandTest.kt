package io.github.johnnycube.pock8s.domain.usecase.browse

import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SelectorPart
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ResolvePaletteCommandTest {
    private val lab = Fixtures.cluster(id = "lab", name = "homelab", code = "LAB")
    private val prod = Fixtures.cluster(id = "prod", name = "prod-eu", code = "PRD")
    private val context = PaletteContext(
        browse = BrowseContext(
            lab,
            NamespaceScope.Named("shop"),
            GroupKind.POD,
            previousCluster = prod.id,
            previousNamespace = NamespaceScope.All,
        ),
        catalog = Fixtures.catalog,
        clusters = listOf(lab, prod),
    )
    private val resolve = ResolvePaletteCommand(TestWriteAuthority(TestTime(), sha256 = FakeSha256).guard)

    @Test
    fun kindAliasesResolveThroughDiscovery() {
        assertEquals(PaletteResolution.ChangeContext(ContextChange(kind = GroupKind.DEPLOYMENT)), resolve("deploy", context))
        assertEquals(PaletteResolution.ChangeContext(ContextChange(kind = Fixtures.widgets.groupKind)), resolve("wd", context))
        assertEquals(
            PaletteResolution.ChangeContext(
                ContextChange(cluster = prod.id, namespace = NamespaceScope.All, kind = GroupKind.POD),
                ListFilter.Text("crash"),
            ),
            resolve("po -A @PRD /crash", context),
        )
    }

    @Test
    fun coreWinsAndOtherClashesAreAskedNotGuessed() {
        val withPotatoes = context.copy(catalog = KindCatalog(Fixtures.catalog.types + Fixtures.potatoes))
        assertEquals(PaletteResolution.ChangeContext(ContextChange(kind = GroupKind.POD)), resolve("po", withPotatoes))
        val gadgets = Fixtures.widgets.copy(gvk = Fixtures.gvk("other.example.org", "v1", "Widget"))
        val clash = context.copy(catalog = KindCatalog(Fixtures.catalog.types + gadgets))
        assertEquals(PaletteResolution.ChooseKind("wd", listOf("widgets.example.com", "widgets.other.example.org")), resolve("wd", clash))
    }

    @Test
    fun contextAndNamespaceSwitches() {
        assertEquals(PaletteResolution.OpenPicker(Picker.CLUSTER), resolve("ctx", context))
        assertEquals(PaletteResolution.ChangeContext(ContextChange(cluster = prod.id)), resolve("ctx -", context))
        assertEquals(PaletteResolution.ChangeContext(ContextChange(cluster = prod.id)), resolve("ctx prod-eu", context))
        assertIs<PaletteResolution.Invalid>(resolve("ctx nope", context))
        assertEquals(PaletteResolution.ChangeContext(ContextChange(namespace = NamespaceScope.All)), resolve("ns -", context))
        assertEquals(
            PaletteResolution.ChangeContext(ContextChange(namespace = NamespaceScope.Named("payments"))),
            resolve("ns payments", context),
        )
        assertEquals(PaletteResolution.OpenPicker(Picker.NAMESPACE), resolve("ns", context))
        assertEquals(PaletteResolution.ApplyFilter(labels = LabelSelector.of("app=api")), resolve("/-l app=api", context))
    }

    /** A typed selector goes with the kind as the list's label filter; an invalid one resolves to its reason. */
    @Test
    fun aSelectorBecomesTheListsLabelFilterOrItsReason() {
        assertEquals(
            PaletteResolution.ChangeContext(
                ContextChange(namespace = NamespaceScope.Named("shop"), kind = GroupKind.POD),
                ListFilter.Text("crash"),
                LabelSelector.of("app=api,env in (prod,staging)"),
            ),
            resolve("po shop -l app=api, env in (prod, staging) /crash", context),
        )
        assertEquals(
            PaletteResolution.InvalidSelector(SelectorProblem.Expected(SelectorPart.OPERATOR, "(")),
            resolve("po -l app (x)", context),
        )
        assertEquals(PaletteResolution.InvalidSelector(SelectorProblem.Empty), resolve("/-l", context))
    }

    @Test
    fun writesAndSessionsDoNotRunFromThePaletteAndViewsNeedASelection() {
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.DELETE, Unavailable.WRITE_NOT_IN_PALETTE), resolve("delete", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.SCALE, Unavailable.WRITE_NOT_IN_PALETTE), resolve("scale 3", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.SHELL, Unavailable.SESSION_NOT_IN_PALETTE), resolve("sh", context))
        // Flux objects have these on their detail and a CronJob has two of them: none may point at a row's actions alone.
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.RECONCILE, Unavailable.FLUX_ONLY), resolve("reconcile", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.SUSPEND, Unavailable.CRON_JOBS_AND_FLUX), resolve("suspend", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.RESUME, Unavailable.CRON_JOBS_AND_FLUX), resolve("resume", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.YAML, Unavailable.NEEDS_SELECTION), resolve("yaml", context))
        val selected = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(
            PaletteResolution.Navigate(NavTarget.Detail(lab.id, selected, DetailTab.YAML)),
            resolve("yaml", context.copy(selection = selected)),
        )
    }

    /**
     * Regression: `scale` alone said "Not a kind or command". A verb that never runs from the palette says where it
     * starts whatever its arguments, missing, wrong or extra; a read with a wrong argument stays invalid.
     */
    @Test
    fun aVerbThatNeverRunsFromThePaletteSaysSoWhateverItsArguments() {
        val write = Unavailable.WRITE_NOT_IN_PALETTE
        listOf(
            "scale" to PaletteVerb.SCALE,
            "scale x" to PaletteVerb.SCALE,
            "scale 1 2" to PaletteVerb.SCALE,
            "scale 99999" to PaletteVerb.SCALE,
            "delete web" to PaletteVerb.DELETE,
            "restart x" to PaletteVerb.RESTART,
            "cordon n" to PaletteVerb.CORDON,
            "uncordon n" to PaletteVerb.UNCORDON,
        ).forEach { (line, verb) -> assertEquals(PaletteResolution.NotAvailable(verb, write), resolve(line, context), line) }
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.SHELL, Unavailable.SESSION_NOT_IN_PALETTE), resolve("sh pod", context))
        assertEquals(
            PaletteResolution.NotAvailable(PaletteVerb.PORT_FORWARD, Unavailable.SESSION_NOT_IN_PALETTE),
            resolve("pf x", context),
        )
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.RECONCILE, Unavailable.FLUX_ONLY), resolve("reconcile x", context))
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.SUSPEND, Unavailable.CRON_JOBS_AND_FLUX), resolve("suspend x", context))
        assertIs<PaletteResolution.Invalid>(resolve("logs x", context))
        assertIs<PaletteResolution.Invalid>(resolve("yaml x", context))
    }

    /** `apply` opens the apply screen on the dock's cluster and namespace; all namespaces give it no default. */
    @Test
    fun applyOpensTheApplyScreenForTheActiveClusterAndNamespace() {
        assertEquals(PaletteResolution.Navigate(NavTarget.Apply(lab.id, "shop")), resolve("apply", context))
        val everywhere = context.copy(browse = context.browse!!.copy(namespace = NamespaceScope.All))
        assertEquals(PaletteResolution.Navigate(NavTarget.Apply(lab.id, null)), resolve(":apply", everywhere))
        assertIs<PaletteResolution.Invalid>(resolve("apply", context.copy(browse = null)))
        assertEquals(PaletteResolution.Search("apply shop"), resolve("apply shop", context))
    }

    @Test
    fun helmOpensTheReleasesOfTheActiveClusterAndNamespace() {
        assertEquals(PaletteResolution.Navigate(NavTarget.HelmReleases(lab.id, NamespaceScope.Named("shop"))), resolve("helm", context))
        val everywhere = context.copy(browse = context.browse!!.copy(namespace = NamespaceScope.All))
        assertEquals(PaletteResolution.Navigate(NavTarget.HelmReleases(lab.id, NamespaceScope.All)), resolve(":helm", everywhere))
        assertIs<PaletteResolution.Invalid>(resolve("helm", context.copy(browse = null)))
    }

    @Test
    fun accessOpensMyAccessForTheActiveClusterAndNamespace() {
        assertEquals(PaletteResolution.Navigate(NavTarget.Access(lab.id, "shop")), resolve("access", context))
        // A rules review describes one namespace: all namespaces fall back to the context's, as kubectl does.
        val everywhere = context.copy(browse = context.browse!!.copy(namespace = NamespaceScope.All))
        assertEquals(PaletteResolution.Navigate(NavTarget.Access(lab.id, "default")), resolve(":access", everywhere))
        assertIs<PaletteResolution.Invalid>(resolve("access", context.copy(browse = null)))
        // With an argument it is not the command: a kind or a search, like every other destination word.
        assertEquals(PaletteResolution.Search("access shop"), resolve("access shop", context))
    }

    @Test
    fun aVerbRbacDeniesIsNamedInsteadOfRun() {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val missing = MissingPermission(ActionPermissions.LOGS, "shop")
        val denied = context.copy(selection = pod, denied = mapOf(PaletteVerb.LOGS to missing))
        assertEquals(PaletteResolution.Denied(PaletteVerb.LOGS, missing), resolve("logs", denied))
        // Unknown is not denied: without an entry the verb runs and the server decides.
        assertEquals(PaletteResolution.Navigate(NavTarget.Logs(lab.id, LogTarget.Pod(pod))), resolve("logs", context.copy(selection = pod)))
    }

    @Test
    fun destinationsSearchAndEmptyInput() {
        assertEquals(PaletteResolution.Navigate(NavTarget.Home), resolve("home", context))
        assertEquals(PaletteResolution.Navigate(NavTarget.ImportCluster), resolve("import", context))
        // The port-forwards are in the activity tray; `pf` with ports does not start one from the palette yet.
        assertEquals(PaletteResolution.Navigate(NavTarget.Activity), resolve("pf", context))
        assertEquals(
            PaletteResolution.NotAvailable(PaletteVerb.PORT_FORWARD, Unavailable.SESSION_NOT_IN_PALETTE),
            resolve("pf 8080", context),
        )
        assertEquals(PaletteResolution.Empty, resolve("  ", context))
        assertEquals(PaletteResolution.Search("api-gateway"), resolve("api-gateway", context))
        // Without discovery no word is a kind, so it is a search rather than an error.
        assertEquals(PaletteResolution.Search("deploy"), resolve("deploy", context.copy(catalog = null)))
    }

    @Test
    fun logsActOnTheObjectOnScreenThroughTheGuard() {
        assertEquals(PaletteResolution.NotAvailable(PaletteVerb.LOGS, Unavailable.NEEDS_SELECTION), resolve("logs", context))
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(PaletteResolution.Navigate(NavTarget.Logs(lab.id, LogTarget.Pod(pod))), resolve("logs", context.copy(selection = pod)))
        val deployment = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        assertEquals(
            PaletteResolution.Navigate(NavTarget.Logs(lab.id, LogTarget.Workload(deployment))),
            resolve("log", context.copy(selection = deployment)),
        )
        // A read: production clusters without a write window still show logs.
        val live = Fixtures.cluster(id = "live", name = "live", code = "LIV", environment = Environment.PRODUCTION)
        val onProd = context.copy(browse = context.browse!!.copy(cluster = live), selection = deployment)
        assertEquals(PaletteResolution.Navigate(NavTarget.Logs(live.id, LogTarget.Workload(deployment))), resolve("logs", onProd))
        val configMap = ObjectRef(GroupKind("", "ConfigMap"), "shop", "web-config")
        assertEquals(
            PaletteResolution.NotAvailable(PaletteVerb.LOGS, Unavailable.NO_LOGS),
            resolve("logs", context.copy(selection = configMap)),
        )
    }

    /** The demo cluster applies no manifests: `apply` says so there, also with an object open, and works on every other cluster. */
    @Test
    fun applyIsNotOfferedOnTheDemoCluster() {
        val demo = Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO")
        val there = context.copy(browse = context.browse?.copy(cluster = demo), clusters = listOf(lab, demo))
        val resolved = assertIs<PaletteResolution.NotOffered>(resolve("apply", there))
        assertEquals(Unavailable.NOT_IN_DEMO, resolved.reason)
        assertIs<PaletteResolution.Navigate>(resolve("access", there))
        assertIs<PaletteResolution.Navigate>(resolve("apply", there.copy(browse = context.browse)))
    }
}
