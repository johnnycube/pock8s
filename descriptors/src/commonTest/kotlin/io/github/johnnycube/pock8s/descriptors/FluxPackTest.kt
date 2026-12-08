package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * `packs/flux.yaml` as the data layer hands it over: one JSON document per YAML document. The module has no
 * YAML parser, so this mirror is kept by hand until task M6-3 loads the pack itself in contract tests.
 * Change both together.
 */
private val fluxPack = listOf(
    """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "flux-kustomization"},
     "spec": {
       "match": {"group": "kustomize.toolkit.fluxcd.io", "kind": "Kustomization"},
       "aliases": ["ks"],
       "drill": {"inventory": ".status.inventory.entries"},
       "columns": [
         {"name": "Ready", "path": ".status.conditions[?(@.type==\"Ready\")].status", "as": "status"},
         {"name": "Revision", "path": ".status.lastAppliedRevision"},
         {"name": "Suspended", "path": ".spec.suspend", "as": "flag"}],
       "health": {
         "paused": {"path": ".spec.suspend", "equals": true},
         "failed": {"anyOf": [
           {"path": ".status.conditions[?(@.type==\"Stalled\")].status", "equals": "True"},
           {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "False"}]},
         "progressing": {"path": ".status.conditions[?(@.type==\"Reconciling\")].status", "equals": "True"},
         "healthy": {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "True"}},
       "relations": [{"name": "Source", "ref": ".spec.sourceRef"}, {"name": "Inventory", "list": ".status.inventory.entries"}],
       "actions": [
         {"id": "reconcile", "label": "Reconcile", "call": {"verb": "patch", "type": "merge"},
          "body": {"metadata": {"annotations": {"reconcile.fluxcd.io/requestedAt": "{{ now }}"}}}},
         {"id": "suspend", "label": "Suspend", "when": {"path": ".spec.suspend", "notEquals": true},
          "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"suspend": true}}},
         {"id": "resume", "label": "Resume", "when": {"path": ".spec.suspend", "equals": true},
          "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"suspend": false}}}]}}
    """,
    """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "flux-helmrelease"},
     "spec": {
       "match": {"group": "helm.toolkit.fluxcd.io", "kind": "HelmRelease"},
       "aliases": ["hr"],
       "drill": "managedObjects",
       "columns": [
         {"name": "Ready", "path": ".status.conditions[?(@.type==\"Ready\")].status", "as": "status"},
         {"name": "Chart", "path": ".spec.chart.spec.chart"},
         {"name": "Version", "path": ".spec.chart.spec.version"},
         {"name": "Suspended", "path": ".spec.suspend", "as": "flag"}],
       "health": {
         "paused": {"path": ".spec.suspend", "equals": true},
         "failed": {"anyOf": [
           {"path": ".status.conditions[?(@.type==\"Stalled\")].status", "equals": "True"},
           {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "False"}]},
         "progressing": {"path": ".status.conditions[?(@.type==\"Reconciling\")].status", "equals": "True"},
         "healthy": {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "True"}},
       "relations": [{"name": "Source", "ref": ".spec.chart.spec.sourceRef"}],
       "actions": [
         {"id": "reconcile", "label": "Reconcile", "call": {"verb": "patch", "type": "merge"},
          "body": {"metadata": {"annotations": {"reconcile.fluxcd.io/requestedAt": "{{ now }}"}}}},
         {"id": "suspend", "label": "Suspend", "when": {"path": ".spec.suspend", "notEquals": true},
          "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"suspend": true}}},
         {"id": "resume", "label": "Resume", "when": {"path": ".spec.suspend", "equals": true},
          "call": {"verb": "patch", "type": "merge"}, "body": {"spec": {"suspend": false}}}]}}
    """,
    """
    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
     "metadata": {"name": "flux-gitrepository"},
     "spec": {
       "match": {"group": "source.toolkit.fluxcd.io", "kind": "GitRepository"},
       "aliases": ["gitrepo"],
       "columns": [
         {"name": "Ready", "path": ".status.conditions[?(@.type==\"Ready\")].status", "as": "status"},
         {"name": "URL", "path": ".spec.url"},
         {"name": "Revision", "path": ".status.artifact.revision"},
         {"name": "Suspended", "path": ".spec.suspend", "as": "flag"}],
       "health": {
         "paused": {"path": ".spec.suspend", "equals": true},
         "failed": {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "False"},
         "healthy": {"path": ".status.conditions[?(@.type==\"Ready\")].status", "equals": "True"}},
       "actions": [
         {"id": "reconcile", "label": "Reconcile", "call": {"verb": "patch", "type": "merge"},
          "body": {"metadata": {"annotations": {"reconcile.fluxcd.io/requestedAt": "{{ now }}"}}}}]}}
    """,
).map { it.trimIndent() }

class FluxPackTest {
    private val descriptors = fluxPack.map { text ->
        assertIs<DescriptorLoadResult.Loaded>(DescriptorLoader.load(text, DescriptorOrigin.BUILT_IN)).descriptor
    }

    @Test
    fun everyDocumentLoadsAsABuiltIn() {
        assertEquals(listOf("flux-kustomization", "flux-helmrelease", "flux-gitrepository"), descriptors.map { it.name })
    }

    @Test
    fun everyActionIsOnePatchOfTheObjectItself() {
        for (descriptor in descriptors) {
            val apiVersion = "${descriptor.match.group}/v1"
            val kind = descriptor.match.kind
            val obj = ObjectDocument(json("""{"apiVersion": "$apiVersion", "kind": "$kind", "metadata": {"name": "a", "namespace": "flux"}}"""))
            for (action in descriptor.actions) {
                assertEquals(ApiCallSpec.Verb.PATCH, action.call.verb)
                assertNull(action.call.subresource)
                assertNull(action.target)
                val call = assertIs<PlanResult.Planned>(DescriptorEngine.plan(descriptor, action, obj, "2026-12-05T10:00:00Z")).call
                assertEquals(ActionVerb.PATCH, call.request.verb)
                assertEquals(descriptor.match, call.request.target)
                val tier = RiskClassifier.classify(call.request, production = true)
                // Flux kinds are custom kinds: their patches are wide until the pack's actions get a reviewed tier.
                assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier, "${descriptor.name}/${action.id}")
            }
        }
    }
}
