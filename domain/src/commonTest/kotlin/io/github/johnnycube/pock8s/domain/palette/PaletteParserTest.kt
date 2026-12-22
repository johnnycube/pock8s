package io.github.johnnycube.pock8s.domain.palette

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.ConfirmOutcome
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.confirm
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeyProblem
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SelectorPart
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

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
        assertEquals(PaletteCommand.GoToKind("po", labels = LabelSelector.of("app=api")), parser.parse("po -l app=api"))
        assertEquals(PaletteCommand.GoToKind("po", labels = LabelSelector.of("app=api")), parser.parse("po /-l app=api"))
        // A regex filter may contain spaces and takes the rest of the line.
        assertEquals(
            PaletteCommand.GoToKind("po", NamespaceScope.All, filter = ListFilter.Text("back off")),
            parser.parse("po -A /back off"),
        )
    }

    @Test
    fun filterOnTheCurrentList() {
        assertEquals(PaletteCommand.FilterCurrent(ListFilter.Text("crash")), parser.parse("/crash"))
        assertEquals(PaletteCommand.FilterCurrent(labels = LabelSelector.of("tier=db")), parser.parse("/-l tier=db"))
        assertEquals(
            PaletteCommand.FilterCurrent(ListFilter.Text("crash"), LabelSelector.of("tier in (db,cache)")),
            parser.parse("/-l tier in (db, cache) crash"),
        )
    }

    /** What `kubectl -l` takes, with spaces where a quoted argument would have them, and with a text filter. */
    @Test
    fun selectorsOfEveryKind() {
        val selector = LabelSelector.of("env in (prod,staging),tier!=cache,!canary,app")
        assertEquals(
            PaletteCommand.GoToKind("po", NamespaceScope.Named("shop"), "homelab", labels = selector),
            parser.parse("po -l env in (prod, staging), tier != cache, !canary,app shop @homelab"),
        )
        assertEquals(
            PaletteCommand.GoToKind("po", NamespaceScope.Named("shop"), labels = LabelSelector.of("env notin (dev)")),
            parser.parse("po shop -l env notin (dev)"),
        )
        assertEquals(
            PaletteCommand.GoToKind("deploy", filter = ListFilter.Text("api"), labels = LabelSelector.of("tier=web")),
            parser.parse("deploy -l tier=web /api"),
        )
    }

    /** An invalid selector is refused with its reason, and nothing of the line runs. */
    @Test
    fun anInvalidSelectorSaysWhy() {
        assertEquals(PaletteCommand.InvalidSelector("po -l", SelectorProblem.Empty), parser.parse("po -l"))
        assertEquals(
            PaletteCommand.InvalidSelector("po -l app=-x", SelectorProblem.InvalidValue("-x", ValueProblem.CHARACTERS)),
            parser.parse("po -l app=-x"),
        )
        assertEquals(
            PaletteCommand.InvalidSelector("po -l env in (a", SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, null)),
            parser.parse("po -l env in (a"),
        )
        assertEquals(
            PaletteCommand.InvalidSelector("po -l a=b -l c=d", SelectorProblem.MoreThanOne),
            parser.parse("po -l a=b -l c=d"),
        )
        assertEquals(PaletteCommand.InvalidSelector("po -l a=b /-l c=d", SelectorProblem.MoreThanOne), parser.parse("po -l a=b /-l c=d"))
        assertEquals(
            PaletteCommand.InvalidSelector("/-l Tier/x", SelectorProblem.InvalidKey("Tier/x", KeyProblem.PREFIX_CHARACTERS)),
            parser.parse("/-l Tier/x"),
        )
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
        assertEquals(PaletteCommand.Verb(PaletteVerb.PORT_FORWARD, VerbArgument.Ports(8080, 8080)), parser.parse("pf 8080"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.SCALE, VerbArgument.Replicas(3)), parser.parse("scale 3"))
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
        assertTrue(parser.parse("po -l") is PaletteCommand.InvalidSelector)
        assertTrue(parser.parse("po --wat") is PaletteCommand.Invalid)
        assertTrue(parser.parse("po @a @b") is PaletteCommand.Invalid)
        assertTrue(parser.parse("scale") is PaletteCommand.Invalid)
        assertTrue(parser.parse("logs now") is PaletteCommand.Invalid)
        assertTrue(parser.parse("ctx a b") is PaletteCommand.Invalid)
    }
}

class PaletteArgumentTest {
    private val parser = PaletteParser { false }

    @Test
    fun scaleTakesABoundedReplicaCount() {
        assertEquals(PaletteCommand.Verb(PaletteVerb.SCALE, VerbArgument.Replicas(0)), parser.parse("scale 0"))
        assertEquals(PaletteCommand.Verb(PaletteVerb.SCALE, VerbArgument.Replicas(999)), parser.parse("scale 999"))
        for (bad in listOf("-1", "+3", "03", "1e3", "3.0", "1000", "99999999999", "three", "0x10", "\u0663", "\uFF13")) {
            assertTrue(parser.parse("scale $bad") is PaletteCommand.Invalid, "scale $bad")
        }
    }

    @Test
    fun portForwardTakesValidPorts() {
        assertEquals(PaletteCommand.Verb(PaletteVerb.PORT_FORWARD, VerbArgument.Ports(8080, 80)), parser.parse("pf 8080:80"))
        for (bad in listOf("0", "65536", "8080:", ":80", "80:80:80", "http", "-1")) {
            assertTrue(parser.parse("pf $bad") is PaletteCommand.Invalid, "pf $bad")
        }
    }
}

class ReservedWordsTest {
    @Test
    fun reservedWordsWinOverKindsAndAreDocumented() {
        val parser = PaletteParser { true }
        assertEquals(PaletteCommand.Verb(PaletteVerb.LOGS), parser.parse("logs"))
        assertEquals(PaletteCommand.Navigate(Destination.SETTINGS), parser.parse("settings"))
        assertEquals(PaletteCommand.Navigate(Destination.ADD_CLUSTER), parser.parse("import"))
        assertEquals(PaletteCommand.Navigate(Destination.ACCESS), parser.parse("access"))
        assertEquals(PaletteCommand.Navigate(Destination.APPLY), parser.parse("apply"))
        assertEquals(PaletteCommand.Navigate(Destination.HELM), parser.parse("helm"))
        val words = listOf(
            "ctx", "context", "ns", "namespace", "home", "activity", "settings", "access", "apply", "helm", "pf", "delete", "logs", "scale",
        )
        for (word in words) {
            assertTrue(word in PaletteParser.RESERVED_WORDS, word)
        }
    }
}

class KindIndexTest {
    private val pods = KindEntry(GroupKind.POD, "pods", shortNames = setOf("po"))
    private val podMonitors = KindEntry(GroupKind("example.com", "PodMonitor"), "podmonitors", shortNames = setOf("po", "pm"))
    private val certificates = KindEntry(GroupKind("cert-manager.io", "Certificate"), "certificates", shortNames = setOf("cert"))
    private val otherCerts = KindEntry(GroupKind("example.org", "Cert"), "certs", shortNames = setOf("cert"))
    private val events = KindEntry(GroupKind("", "Event"), "events", shortNames = setOf("ev"))
    private val newEvents = KindEntry(GroupKind("events.k8s.io", "Event"), "events")

    @Test
    fun theCoreGroupWinsANameClash() {
        val index = KindIndex(listOf(podMonitors, pods))
        assertEquals(KindResolution.Resolved(pods, shadowed = listOf(podMonitors)), index.resolve("po"))
        assertEquals(KindResolution.Resolved(pods), index.resolve("Pods"))
        assertEquals(KindResolution.Resolved(podMonitors), index.resolve("pm"))
        assertEquals(KindResolution.Resolved(events, shadowed = listOf(newEvents)), KindIndex(listOf(newEvents, events)).resolve("events"))
    }

    @Test
    fun anAliasCannotTakeACoreName() {
        val hijack = podMonitors.copy(aliases = setOf("pods"))
        assertEquals(KindResolution.Resolved(pods, shadowed = listOf(hijack)), KindIndex(listOf(hijack, pods)).resolve("pods"))
    }

    @Test
    fun ambiguousNamesAreFlaggedNotGuessed() {
        val index = KindIndex(listOf(certificates, otherCerts))
        assertEquals(KindResolution.Ambiguous(listOf(certificates, otherCerts)), index.resolve("cert"))
        val choices = (index.resolve("cert") as KindResolution.Ambiguous).choices
        assertEquals(listOf("certificates.cert-manager.io", "certs.example.org"), choices)
        assertEquals(KindResolution.Resolved(certificates), index.resolve("certificates.cert-manager.io"))
        assertEquals(KindResolution.Resolved(certificates), index.resolve("cert.cert-manager.io"))
        assertEquals(KindResolution.Resolved(newEvents), KindIndex(listOf(events, newEvents)).resolve("events.events.k8s.io"))
        assertEquals(KindResolution.Unknown, index.resolve("nope"))
    }

    @Test
    fun aliasesThatAreReservedWordsAreRejectedVisibly() {
        val sneaky = certificates.copy(aliases = setOf("delete", "crt"))
        val index = KindIndex(listOf(sneaky))
        assertEquals(KindResolution.Unknown, index.resolve("delete"))
        assertEquals(KindResolution.Resolved(sneaky), index.resolve("crt"))
        assertEquals(listOf("delete" to sneaky), index.rejectedAliases)
        assertTrue(PaletteParser(index).parse("delete") is PaletteCommand.Verb)
    }

    @Test
    fun theParserAcceptsTheIndex() {
        val parser = PaletteParser(KindIndex(listOf(pods, certificates)))
        assertEquals(PaletteCommand.GoToKind("po", NamespaceScope.All), parser.parse("po -A"))
        assertEquals(PaletteCommand.GoToKind("certificates.cert-manager.io"), parser.parse("certificates.cert-manager.io"))
    }
}

class PinnedCommandTest {
    private val time = TestTimeSource()
    private val guard = TestWriteAuthority(time, sha256 = { it.copyOf() }).guard
    private val lab = ClusterProfile(ClusterId("lab"), "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    @Test
    fun aPinnedDeleteStillGoesThroughTheGuard() = runTest {
        val pinned = PinnedCommand(name = "Kill api", text = "delete", hotkey = "Ctrl+Shift+D")
        val command = assertIs<PaletteCommand.Verb>(pinned.parse(PaletteParser { false }))
        val verb = assertNotNull(command.verb.actionVerb)
        val request = ActionRequest(verb, GroupKind("apps", "Deployment"), "shop", listOf("api"))

        assertIs<GuardDecision.Proceed>(guard.decide(request, lab)).also {
            assertIs<Friction.TypedConfirmation>(it.friction)
        }
        // A hotkey is not a confirmation.
        assertIs<ConfirmOutcome.Rejected>(guard.confirm(request, lab, Confirmation.Implicit()))
    }

    @Test
    fun readVerbsMapToReadsAndWritesToWrites() {
        assertEquals(ActionVerb.LOGS, PaletteVerb.LOGS.actionVerb)
        assertEquals(ActionVerb.EXEC, PaletteVerb.SHELL.actionVerb)
        assertEquals(ActionVerb.SCALE, PaletteVerb.SCALE.actionVerb)
        assertEquals(null, PaletteVerb.YAML.actionVerb)
    }
}
