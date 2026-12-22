package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.TestTimeSource

/**
 * The reviewed patches of the built-in packs (step A5b): Flux's reconcile, suspend and resume are T2
 * exactly in the bytes the pack renders, bound to the object's uid; every other shape of them stays a patch of a custom
 * kind, T3. `FluxPackContractTest` (app-android) ties these rows to what the pack renders on real Flux objects.
 */
class PackPatchesTest {
    private val time = TestTimeSource()
    private val authority = TestWriteAuthority(time, sha256 = fakeSha256)
    private val guard = authority.guard
    private val kustomization = GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization")
    private val uid = "4cf8d82a-d2a0-44de-9719-e96cc7dd7c3c"

    private val reconcile = """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"2026-12-22T09:30:00Z"},"uid":"$uid"}}"""
    private val suspend = """{"spec":{"suspend":true},"metadata":{"uid":"$uid"}}"""
    private val resume = """{"spec":{"suspend":false},"metadata":{"uid":"$uid"}}"""

    private fun patch(
        body: String,
        kind: GroupKind = kustomization,
        boundTo: String? = uid,
        patchType: PatchType = PatchType.MERGE,
        subresource: String? = null,
        namespace: String? = "flux-system",
        names: List<String> = listOf("apps"),
    ): ActionRequest {
        val request = ActionRequest(ActionVerb.PATCH, kind, namespace, names, subresource, patchType, body)
        return if (boundTo == null) request else request.onObject(boundTo)
    }

    private fun tier(request: ActionRequest, production: Boolean = false) = RiskClassifier.classify(request, production)

    @Test
    fun fluxReconcileSuspendAndResumeAreTheirRowsOnEveryFluxKind() {
        for (kind in StandardActions.FLUX_KINDS) {
            for ((action, body) in listOf("reconcile" to reconcile, "suspend" to suspend, "resume" to resume)) {
                val request = patch(body, kind)
                assertEquals(action, StandardActions.packPatch(request)?.action, "$kind $action")
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request), "$kind $action")
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request, production = true), "$kind $action on production")
            }
        }
    }

    @Test
    fun theGuardAsksForTheSheetAndHoldsItOnProduction() {
        val request = patch(suspend)
        assertEquals(
            GuardDecision.Proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.ConfirmSheet(holdToConfirm = false), Duration.ZERO),
            guard.decide(request, labCluster),
        )
        authority.window.openNow(prodCluster.id)
        assertEquals(
            GuardDecision.Proceed(RiskTier.T2_DESTRUCTIVE_SMALL, Friction.ConfirmSheet(holdToConfirm = true), Duration.ZERO),
            guard.decide(request, prodCluster),
        )
    }

    /** A descriptor's `risk` floor still raises a reviewed patch: the row lowers the tier of the bytes, never the floor. */
    @Test
    fun aFloorStillRaisesIt() {
        val raised = patch(suspend).revised(minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(raised))
    }

    @Test
    fun anythingButTheExactBytesStaysWide() {
        val other = "0b9d5c1e-1111-4222-8333-944455556666"
        val shapes = mapOf(
            "not bound to a uid" to patch(suspend, boundTo = null),
            "bound to another uid than the body names" to patch(suspend, boundTo = other),
            "a uid that is no uid" to patch(suspend.replace(uid, "a\"b"), boundTo = "a\"b"),
            "a body without the uid" to patch("""{"spec":{"suspend":true}}"""),
            "a second field" to patch("""{"spec":{"suspend":true,"interval":"1s"},"metadata":{"uid":"$uid"}}"""),
            "another order" to patch("""{"metadata":{"uid":"$uid"},"spec":{"suspend":true}}"""),
            "a space" to patch("""{"spec": {"suspend":true},"metadata":{"uid":"$uid"}}"""),
            "a trailing newline" to patch(suspend + "\n"),
            "a string for the flag" to patch("""{"spec":{"suspend":"true"},"metadata":{"uid":"$uid"}}"""),
            "null for the flag" to patch("""{"spec":{"suspend":null},"metadata":{"uid":"$uid"}}"""),
            "another annotation" to patch(reconcile.replace("reconcile.fluxcd.io/requestedAt", "fluxcd.io/reconcileAt")),
            "a second annotation" to patch(
                reconcile.replace("\"},\"uid\"", "\",\"kustomize.toolkit.fluxcd.io/ssa\":\"Ignore\"},\"uid\""),
            ),
            "a time with a fraction" to patch(reconcile.replace("09:30:00Z", "09:30:00.5Z")),
            "a time with an offset" to patch(reconcile.replace("09:30:00Z", "09:30:00+01:00")),
            "no time" to patch(reconcile.replace("2026-12-22T09:30:00Z", "now")),
            "a time out of range" to patch(reconcile.replace("2026-12-22T09:30:00Z", "2026-13-40T25:61:00Z")),
            "a JSON patch" to patch(suspend, patchType = PatchType.JSON),
            "a strategic merge patch" to patch(suspend, patchType = PatchType.STRATEGIC),
            "the status subresource" to patch(suspend, subresource = RiskClassifier.STATUS_SUBRESOURCE),
            "the scale subresource" to patch(suspend, subresource = "scale"),
            "another kind of Flux" to patch(suspend, GroupKind("source.toolkit.fluxcd.io", "OCIRepository")),
            "a Kustomization of another group" to patch(suspend, GroupKind("example.com", "Kustomization")),
            "no namespace" to patch(suspend, namespace = null),
            "two objects" to patch(suspend, names = listOf("apps", "infra")),
        )
        for ((shape, request) in shapes) {
            assertNull(StandardActions.packPatch(request), shape)
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request), shape)
        }
    }

    /** The rows lower a patch only: the same bytes under another verb get nothing from them. */
    @Test
    fun theRowsAreForAPatchOnly() {
        for (verb in listOf(ActionVerb.APPLY, ActionVerb.UPDATE, ActionVerb.CREATE, ActionVerb.RECONCILE, ActionVerb.ANNOTATE)) {
            val request = ActionRequest(verb, kustomization, "flux-system", listOf("apps"), patchType = PatchType.MERGE, body = suspend)
            assertNull(StandardActions.packPatch(request), verb.name)
        }
        val reconcileVerb =
            ActionRequest(ActionVerb.RECONCILE, kustomization, "flux-system", listOf("apps"), patchType = PatchType.MERGE, body = reconcile)
        assertIs<GuardDecision.Refused>(guard.decide(reconcileVerb.onObject(uid), labCluster))
    }
}
