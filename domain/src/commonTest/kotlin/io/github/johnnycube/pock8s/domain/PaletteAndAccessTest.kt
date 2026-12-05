package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.ListFilter
import io.github.johnnycube.pock8s.domain.palette.NamespaceScope
import io.github.johnnycube.pock8s.domain.palette.PaletteCommand
import io.github.johnnycube.pock8s.domain.palette.PaletteParser
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.palette.SwitchTarget
import io.github.johnnycube.pock8s.domain.port.AccessReviewPort
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.CheckAccess
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PaletteParserTest {
    private val kinds = setOf("po", "pods", "deploy", "hr", "ks", "ev", "events")
    private val parser = PaletteParser { it in kinds }

    @Test
    fun emptyInput() {
        assertEquals(PaletteCommand.Empty, parser.parse(""))
        assertEquals(PaletteCommand.Empty, parser.parse("  :  "))
        assertEquals(PaletteCommand.Empty, parser.parse("/"))
    }

    @Test
    fun kindAlone() {
        assertEquals(PaletteCommand.GoToKind("po"), parser.parse("po"))
        assertEquals(PaletteCommand.GoToKind("po"), parser.parse(":po"))
        assertEquals(PaletteCommand.GoToKind("deploy"), parser.parse("  Deploy "))
    }

    @Test
    fun kindWithNamespace() {
        assertEquals(
            PaletteCommand.GoToKind("deploy", NamespaceScope.Named("kube-system")),
            parser.parse("deploy kube-system"),
        )
        assertEquals(PaletteCommand.GoToKind("hr", NamespaceScope.All), parser.parse("hr -A"))
    }

    @Test
    fun kindWithContext() {
        assertEquals(PaletteCommand.GoToKind("ks", context = "homelab"), parser.parse("ks @homelab"))
        assertEquals(
            PaletteCommand.GoToKind("po", NamespaceScope.Named("kube-system"), "homelab"),
            parser.parse("po kube-system @homelab"),
        )
    }

    @Test
    fun kindWithFilters() {
        assertEquals(PaletteCommand.GoToKind("po", filter = ListFilter.Text("crash")), parser.parse("po /crash"))
        assertEquals(PaletteCommand.GoToKind("po", filter = ListFilter.Text("crash", inverse = true)), parser.parse("po /!crash"))
        assertEquals(PaletteCommand.GoToKind("po", filter = ListFilter.Label("app=api")), parser.parse("po -l app=api"))
        assertEquals(PaletteCommand.GoToKind("po", filter = ListFilter.Label("app=api")), parser.parse("po /-l app=api"))
        // A regex filter may contain spaces and takes the rest of the line.
        assertEquals(
            PaletteCommand.GoToKind("po", NamespaceScope.All, filter = ListFilter.Text("back off")),
            parser.parse("po -A /back off"),
        )
    }

    @Test
    fun filterOnTheCurrentList() {
        assertEquals(PaletteCommand.FilterCurrent(ListFilter.Text("crash")), parser.parse("/crash"))
        assertEquals(PaletteCommand.FilterCurrent(ListFilter.Label("tier=db")), parser.parse("/-l tier=db"))
    }

    @Test
    fun contextAndNamespaceSwitches() {
        assertEquals(PaletteCommand.SwitchContext(SwitchTarget.Pick), parser.parse("ctx"))
        assertEquals(PaletteCommand.SwitchContext(SwitchTarget.Named("prod-eu")), parser.parse("ctx prod-eu"))
        assertEquals(PaletteCommand.SwitchContext(SwitchTarget.Named("prod-eu")), parser.parse("ctx @prod-eu"))
        assertEquals(PaletteCommand.SwitchContext(SwitchTarget.Previous), parser.parse("ctx -"))
        assertEquals(PaletteCommand.SwitchNamespace(SwitchTarget.Named("payments")), parser.parse("ns payments"))
        assertEquals(PaletteCommand.SwitchNamespace(SwitchTarget.Previous), parser.parse("ns -"))
        assertEquals(PaletteCommand.SwitchNamespace(target = null, all = true), parser.parse("ns -A"))
    }

    @Test
    fun navigationAndVerbs() {
        assertEquals(PaletteCommand.Navigate(Destination.HOME), parser.parse("home"))
        assertEquals(PaletteCommand.Navigate(Destination.PORT_FORWARDS), parser.parse("pf"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.PORT_FORWARD, "8080"), parser.parse("pf 8080"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.SCALE, "3"), parser.parse("scale 3"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.LOGS), parser.parse("logs"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.SHELL), parser.parse("sh"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.RECONCILE), parser.parse("reconcile"))
    }

    @Test
    fun plainTextSearches() {
        assertEquals(PaletteCommand.Search("api-gateway"), parser.parse("api-gateway"))
        assertEquals(PaletteCommand.Search("ingress nginx"), parser.parse("ingress nginx"))
    }

    @Test
    fun invalidInputIsReportedNotGuessed() {
        assertTrue(parser.parse("po a b") is PaletteCommand.Invalid)
        assertTrue(parser.parse("po -l") is PaletteCommand.Invalid)
        assertTrue(parser.parse("po --wat") is PaletteCommand.Invalid)
        assertTrue(parser.parse("po @a @b") is PaletteCommand.Invalid)
        assertTrue(parser.parse("scale") is PaletteCommand.Invalid)
        assertTrue(parser.parse("logs now") is PaletteCommand.Invalid)
        assertTrue(parser.parse("ctx a b") is PaletteCommand.Invalid)
    }
}

class AccessRulesTest {
    private val rules = AccessRules(
        listOf(
            ResourceRule(setOf("get", "list", "watch"), setOf(""), setOf("pods", "pods/log")),
            ResourceRule(setOf("patch"), setOf("apps"), setOf("deployments/scale")),
            ResourceRule(setOf("get"), setOf(""), setOf("secrets"), resourceNames = setOf("tls-cert")),
            ResourceRule(setOf("*"), setOf("helm.toolkit.fluxcd.io"), setOf("*")),
            ResourceRule(setOf("get"), setOf("*"), setOf("*/status")),
        ),
    )

    @Test
    fun matchesVerbsGroupsAndResources() {
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("list", "", "pods")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("delete", "", "pods")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("list", "apps", "pods")))
    }

    @Test
    fun subresourcesAreSeparatePermissions() {
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("get", "", "pods", subresource = "log")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("create", "", "pods", subresource = "exec")))
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("patch", "apps", "deployments", subresource = "scale")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("patch", "apps", "deployments")))
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("get", "batch", "jobs", subresource = "status")))
    }

    @Test
    fun wildcardsCoverResourcesButNotSubresources() {
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("delete", "helm.toolkit.fluxcd.io", "helmreleases")))
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("patch", "helm.toolkit.fluxcd.io", "helmreleases", "status")))
    }

    @Test
    fun resourceNamesNeverGrantTheCollection() {
        assertEquals(AccessAnswer.ALLOWED, rules.check(AccessQuery("get", "", "secrets", name = "tls-cert")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("get", "", "secrets", name = "db-password")))
        assertEquals(AccessAnswer.DENIED, rules.check(AccessQuery("get", "", "secrets")))
    }

    @Test
    fun incompleteRulesMeanUnknown() {
        val incomplete = rules.copy(incomplete = true)
        assertEquals(AccessAnswer.UNKNOWN, incomplete.check(AccessQuery("delete", "", "pods")))
        assertEquals(AccessAnswer.ALLOWED, incomplete.check(AccessQuery("list", "", "pods")))
    }

    @Test
    fun rendersTheMatchingKubectlCommand() {
        val query = AccessQuery("patch", "apps", "deployments", subresource = "scale")
        assertEquals("kubectl auth can-i patch deployments.apps --subresource=scale -n shop", query.asKubectl("shop"))
        assertEquals("patch on deployments/scale.apps", query.describe())
        assertEquals("kubectl auth can-i list nodes", AccessQuery("list", "", "nodes").asKubectl(null))
    }
}

private class FakeReviews(private var rules: AccessRules) : AccessReviewPort {
    var rulesCalls = 0
    val preciseCalls = mutableListOf<AccessQuery>()
    var preciseAnswer = true
    var preciseFails = false

    override suspend fun rules(cluster: ClusterId, namespace: String): AccessRules {
        rulesCalls++
        return rules
    }

    override suspend fun canI(cluster: ClusterId, namespace: String?, query: AccessQuery): Boolean {
        preciseCalls += query
        if (preciseFails) throw IllegalStateException("network down")
        return preciseAnswer
    }
}

class CheckAccessTest {
    private val cluster = ClusterId("lab")
    private val listPods = AccessQuery("list", "", "pods")
    private val deletePods = AccessQuery("delete", "", "pods")
    private val podRules = AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods"))))
    private var now = 0L

    @Test
    fun answersFromOneCachedRulesReview() = runTest {
        val reviews = FakeReviews(podRules)
        val check = CheckAccess(reviews, clock = { now })
        assertTrue(check(cluster, "shop", listPods))
        assertFalse(check(cluster, "shop", deletePods))
        assertEquals(1, reviews.rulesCalls)
        assertTrue(reviews.preciseCalls.isEmpty())
    }

    @Test
    fun cacheExpiresAfterFiveMinutesAndIsPerNamespace() = runTest {
        val reviews = FakeReviews(podRules)
        val check = CheckAccess(reviews, clock = { now })
        check(cluster, "shop", listPods)
        check(cluster, "other", listPods)
        assertEquals(2, reviews.rulesCalls)
        now += 299
        check(cluster, "shop", listPods)
        assertEquals(2, reviews.rulesCalls)
        now += 1
        check(cluster, "shop", listPods)
        assertEquals(3, reviews.rulesCalls)
    }

    @Test
    fun incompleteRulesFallBackToOnePreciseReview() = runTest {
        val reviews = FakeReviews(podRules.copy(incomplete = true)).apply { preciseAnswer = false }
        val check = CheckAccess(reviews, clock = { now })
        assertFalse(check(cluster, "shop", deletePods))
        assertFalse(check(cluster, "shop", deletePods))
        assertEquals(listOf(deletePods), reviews.preciseCalls)
    }

    @Test
    fun clusterScopeSkipsTheRulesReview() = runTest {
        val reviews = FakeReviews(podRules)
        val check = CheckAccess(reviews, clock = { now })
        assertTrue(check(cluster, null, AccessQuery("list", "", "nodes")))
        assertEquals(0, reviews.rulesCalls)
        assertEquals(1, reviews.preciseCalls.size)
    }

    @Test
    fun aFailingReviewMeansAllowedUntilTheServerDeniesAndIsNotCached() = runTest {
        val reviews = FakeReviews(podRules.copy(incomplete = true)).apply { preciseFails = true }
        val check = CheckAccess(reviews, clock = { now })
        assertTrue(check(cluster, "shop", deletePods))
        assertTrue(check(cluster, "shop", deletePods))
        assertEquals(2, reviews.preciseCalls.size)
    }

    @Test
    fun invalidateAfterA403AsksTheServerAgain() = runTest {
        val reviews = FakeReviews(podRules)
        val check = CheckAccess(reviews, clock = { now })
        check(cluster, "shop", listPods)
        check.invalidate(cluster, "shop")
        check(cluster, "shop", listPods)
        assertEquals(2, reviews.rulesCalls)
        check.invalidateCluster(cluster)
        check(cluster, "shop", listPods)
        assertEquals(3, reviews.rulesCalls)
    }
}
