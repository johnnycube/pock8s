package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The reviewed table of the standard actions (spec, "The standard actions"; M4-4 security review): the only way to a
 * tier below a plain patch, accepted only in the shape of its row, and never reached by descriptor data.
 */
class StandardActionsTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val window = authority.window
    private val guard = authority.guard
    private val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")

    private fun reviewed(verb: ActionVerb): ActionRequest = assertNotNull(StandardFixtures.reviewed(verb), verb.name)

    private fun proceed(tier: RiskTier, friction: Friction) = GuardDecision.Proceed(tier, friction, Duration.ZERO)

    @Test
    fun everyRowHasAFixtureAndEveryFixtureFitsItsRow() {
        for (row in StandardActions.ROWS) {
            assertNull(StandardActions.violation(reviewed(row.verb)), row.verb.name)
            assertIs<GuardDecision.Proceed>(guard.decide(reviewed(row.verb), labCluster), row.verb.name)
        }
    }

    @Test
    fun theTiersAndConfirmationsOfTheStandardActions() {
        val holdOnProduction = Friction.ConfirmSheet(holdToConfirm = true)
        val t1 = listOf(
            ActionVerb.RESTART,
            ActionVerb.PAUSE_ROLLOUT,
            ActionVerb.RESUME_ROLLOUT,
            ActionVerb.CORDON,
            ActionVerb.UNCORDON,
            ActionVerb.SUSPEND,
            ActionVerb.RESUME,
        )
        val t2 = listOf(ActionVerb.UNDO_ROLLOUT, ActionVerb.RUN_NOW, ActionVerb.LABEL, ActionVerb.ANNOTATE)
        window.openNow(prodCluster.id)
        for (verb in t1) {
            assertEquals(proceed(RiskTier.T1_REVERSIBLE, Friction.UndoSnackbar), guard.decide(reviewed(verb), labCluster), verb.name)
            assertEquals(proceed(RiskTier.T1_REVERSIBLE, holdOnProduction), guard.decide(reviewed(verb), prodCluster), verb.name)
        }
        for (verb in t2) {
            val sheet = Friction.ConfirmSheet(holdToConfirm = false)
            assertEquals(proceed(RiskTier.T2_DESTRUCTIVE_SMALL, sheet), guard.decide(reviewed(verb), labCluster), verb.name)
            assertEquals(proceed(RiskTier.T2_DESTRUCTIVE_SMALL, holdOnProduction), guard.decide(reviewed(verb), prodCluster), verb.name)
        }
    }

    @Test
    fun aLabelEditOfACustomKindIsWide() {
        val label = reviewed(ActionVerb.LABEL).revised(target = kustomization, names = listOf("apps"))
        val decision = assertIs<GuardDecision.Proceed>(guard.decide(label, labCluster))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, decision.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "apps", false), decision.friction)
    }

    @Test
    fun aReconcileHasNoRowAndIsRefusedOnEveryKind() {
        // The descriptor engine's annotation patch, sent under the reconcile verb to get T1: refused.
        for (kind in listOf(kustomization, GroupKind.DEPLOYMENT)) {
            val reconcile = ActionRequest(
                ActionVerb.RECONCILE,
                kind,
                "flux-system",
                listOf("apps"),
                patchType = PatchType.MERGE,
                body = """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"now"}}}""",
            )
            assertIs<GuardDecision.Refused>(guard.decide(reconcile, labCluster), kind.toString())
        }
    }

    @Test
    fun fluxSuspendIsAPatchOfACustomKindAndSoWide() {
        val asSuspend =
            ActionRequest(ActionVerb.SUSPEND, kustomization, "flux-system", listOf("apps")).revised(change = StandardChange.Suspended(true))
        assertIs<GuardDecision.Refused>(guard.decide(asSuspend, labCluster), "the suspend row is for CronJobs only")
        val asPatch = ActionRequest(
            ActionVerb.PATCH,
            kustomization,
            "flux-system",
            listOf("apps"),
            patchType = PatchType.MERGE,
            body = """{"spec":{"suspend":true}}""",
        )
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, (guard.decide(asPatch, labCluster) as GuardDecision.Proceed).tier)
    }

    @Test
    fun aReviewedVerbOutOfItsShapeIsRefused() {
        val restart = reviewed(ActionVerb.RESTART)
        val shapes = mapOf(
            "no change" to restart.revised(change = null),
            "another change" to restart.revised(change = StandardChange.Paused(true)),
            "another kind" to restart.revised(target = GroupKind.CRON_JOB),
            "a custom kind" to restart.revised(target = kustomization),
            "a body" to restart.revised(body = """{"spec":{"replicas":0}}"""),
            "a patch type" to restart.revised(patchType = PatchType.JSON),
            "a subresource" to restart.revised(subresource = "status"),
            "two objects" to restart.revised(names = listOf("api", "web")),
            "cordon on uncordon" to reviewed(ActionVerb.UNCORDON).revised(change = StandardChange.Unschedulable(true)),
            "run now without a namespace" to reviewed(ActionVerb.RUN_NOW).revised(namespace = null),
            "run now with a bad name" to reviewed(ActionVerb.RUN_NOW).revised(change = StandardChange.RunJob("Bad_Name", "uid")),
        )
        for ((shape, request) in shapes) assertIs<GuardDecision.Refused>(guard.decide(request, labCluster), shape)
    }

    /** Every verb with the change of every other one: a cordon that says uncordon would be confirmed as what it is not. */
    @Test
    fun noVerbOfTheTableCarriesTheChangeOfAnother() {
        for (row in StandardActions.ROWS) {
            for (other in StandardActions.ROWS.filter { it.verb != row.verb }) {
                val request = reviewed(row.verb).revised(change = reviewed(other.verb).change)
                assertIs<GuardDecision.Refused>(guard.decide(request, labCluster), "${row.verb} with the change of ${other.verb}")
            }
        }
    }

    @Test
    fun onlyTheVerbsOfTheTableCarryAChange() {
        val change = StandardChange.Restart("2026-12-08T10:00:00Z")
        val patch =
            ActionRequest(ActionVerb.PATCH, GroupKind.DEPLOYMENT, "shop", listOf("api"), patchType = PatchType.MERGE, body = "{}")
                .revised(change = change)
        assertIs<GuardDecision.Refused>(guard.decide(patch, labCluster))
        val delete = ActionRequest(ActionVerb.DELETE, GroupKind.DEPLOYMENT, "shop", listOf("api")).revised(change = change)
        assertIs<GuardDecision.Refused>(guard.decide(delete, labCluster))
        val propagated = readDelete(GroupKind.DEPLOYMENT, "shop", "api", propagation = Propagation.FOREGROUND)
        assertIs<GuardDecision.Proceed>(guard.decide(propagated, labCluster))
        // A delete read for one object does not travel to another (M4-2 review M2).
        assertIs<GuardDecision.Refused>(guard.decide(propagated.revised(names = listOf("web")), labCluster))
        assertIs<GuardDecision.Refused>(guard.decide(propagated.revised(target = GroupKind.STATEFUL_SET), labCluster))
    }

    @Test
    fun aMetadataEditIsCheckedWhereverItComesFrom() {
        fun labels(set: Map<String, String> = emptyMap(), remove: Set<String> = emptySet()) =
            reviewed(ActionVerb.LABEL).revised(change = StandardChange.Metadata(MetadataField.LABELS, set, remove))
        fun annotations(set: Map<String, String>) =
            reviewed(ActionVerb.ANNOTATE).revised(change = StandardChange.Metadata(MetadataField.ANNOTATIONS, set, emptySet()))
        val refused = mapOf(
            "nothing" to labels(),
            "set and removed" to labels(mapOf("a" to "1"), setOf("a")),
            "bad key" to labels(mapOf("-a" to "1")),
            "bad label value" to labels(mapOf("a" to "has space")),
            "masked key" to annotations(mapOf(SecretMasking.LAST_APPLIED to "{}")),
            "two lines" to annotations(mapOf("note" to "one\ntwo")),
            "too long" to annotations(mapOf("note" to "x".repeat(StandardActions.MAX_ANNOTATION_EDIT_CHARS))),
        )
        for ((shape, request) in refused) assertIs<GuardDecision.Refused>(guard.decide(request, labCluster), shape)
        assertIs<GuardDecision.Proceed>(guard.decide(annotations(mapOf("note" to "free text, with = and spaces")), labCluster))
    }

    @Test
    fun aPermitBindsTheChange() = runTest(timeout = 10.seconds) {
        val cordon = reviewed(ActionVerb.CORDON)
        val permit = assertIs<ConfirmOutcome.Permitted>(guard.confirm(cordon, labCluster, Confirmation.Implicit())).permit
        val uncordonUnderTheSamePermit = cordon.revised(verb = ActionVerb.CORDON, change = StandardChange.Unschedulable(false))
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(permit, uncordonUnderTheSamePermit, labCluster))

        val label = reviewed(ActionVerb.LABEL)
        val labelled = assertIs<ConfirmOutcome.Permitted>(guard.confirm(label, labCluster, Confirmation.Sheet(held = false))).permit
        val other = label.revised(change = StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "db"), emptySet()))
        assertEquals(Redemption.Refused(Redemption.Reason.MISMATCH), guard.redeem(labelled, other, labCluster))
    }

    @Test
    fun theTableNamesNoCustomKind() {
        // A row for a pack's kind comes with its contract test (M6-2); until then every row is a built-in kind or all kinds.
        val builtIn = setOf("", "apps", "batch")
        for (row in StandardActions.ROWS) {
            row.kinds?.forEach { assertTrue(it.group in builtIn, "${row.verb}: $it") }
        }
        assertTrue(StandardActions.ROWS.none { it.verb == ActionVerb.RECONCILE })
    }
}
