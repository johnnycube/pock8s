package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Who applies a release, from its sealed manifest's labels (M7-5): a comfort, never a guess. */
class HelmOwnersTest {
    private val decoder = HelmReleaseDecoder(GzipInflate)

    private fun owner(text: String): HelmOwner? = decoder.owner(HelmManifest.Sealed(text, 0))

    @Test
    fun fluxLabelsNameTheHelmRelease() {
        val manifest = """
            ---
            # Source: web/templates/service.yaml
            apiVersion: v1
            kind: Service
            metadata:
              name: web
              labels:
                app.kubernetes.io/instance: web
                helm.toolkit.fluxcd.io/name: "web"
                helm.toolkit.fluxcd.io/namespace: flux-apps
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              labels:
                helm.toolkit.fluxcd.io/namespace: flux-apps
                helm.toolkit.fluxcd.io/name: web
        """.trimIndent()
        assertEquals(HelmOwner.Flux("flux-apps", "web"), owner(manifest))
        assertEquals(
            ObjectRef(GroupKind("helm.toolkit.fluxcd.io", "HelmRelease"), "flux-apps", "web"),
            HelmOwner.Flux("flux-apps", "web").ref,
        )
    }

    @Test
    fun argoCdTrackingAndInstanceNameTheApplication() {
        val tracking = "metadata:\n  annotations:\n    argocd.argoproj.io/tracking-id: shop:apps/Deployment:shop/web\n"
        assertEquals(HelmOwner.ArgoCd("shop", null), owner(tracking))
        assertEquals(HelmOwner.ArgoCd("web", "team-a"), owner("metadata:\n  labels:\n    argocd.argoproj.io/instance: team-a_web\n"))
    }

    /** A key outside labels or annotations, a bad name, two owners that disagree, or half of Flux's pair: none. */
    @Test
    fun anythingUncertainNamesNoOwner() {
        assertNull(owner("data:\n  helm.toolkit.fluxcd.io/name: web\n  helm.toolkit.fluxcd.io/namespace: a\n"))
        assertNull(owner("metadata:\n  labels:\n    helm.toolkit.fluxcd.io/name: web\n"))
        assertNull(owner("metadata:\n  labels:\n    helm.toolkit.fluxcd.io/name: Web!\n    helm.toolkit.fluxcd.io/namespace: a\n"))
        assertNull(
            owner(
                "metadata:\n  labels:\n    argocd.argoproj.io/instance: a\n---\nmetadata:\n  labels:\n    argocd.argoproj.io/instance: b\n",
            ),
        )
        // A label key after the labels block ended is no label.
        assertNull(owner("metadata:\n  labels:\n    x: y\n  helm.toolkit.fluxcd.io/name: web\n  helm.toolkit.fluxcd.io/namespace: a\n"))
        // A Secret's value is a token in the sealed text: nothing of it can be read as an owner.
        assertNull(owner("kind: Secret\nstringData:\n  x: ⟪masked:0123456789abcdef0123456789abcdef:0⟫\n"))
        assertNull(owner(""))
    }

    /** A manifest quoted in a ConfigMap's value, or labels of a nested object: no owner of this release. */
    @Test
    fun labelsInsideAValueOrANestedObjectNameNoOwner() {
        val embedded = """
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: web
            data:
              app.yaml: |
                metadata:
                  labels:
                    helm.toolkit.fluxcd.io/name: web
                    helm.toolkit.fluxcd.io/namespace: flux-system
              other.yaml: >-
                metadata:
                  annotations:
                    argocd.argoproj.io/tracking-id: shop:apps/Deployment:shop/web
        """.trimIndent()
        assertNull(owner(embedded))
        // The same text in the object's metadata, after the ConfigMap's value: the owner is named.
        assertEquals(
            HelmOwner.Flux("flux-system", "web"),
            owner(
                embedded + "\n---\nkind: Service\nmetadata:\n  labels:\n    helm.toolkit.fluxcd.io/name: web\n" +
                    "    helm.toolkit.fluxcd.io/namespace: flux-system\n",
            ),
        )
        // A Pod template's labels are the Pods', not the object's.
        val template = "kind: Deployment\nspec:\n  template:\n    metadata:\n      labels:\n" +
            "        helm.toolkit.fluxcd.io/name: web\n        helm.toolkit.fluxcd.io/namespace: a\n"
        assertNull(owner(template))
        // Nor do labels below a label: only the direct children of metadata count.
        assertNull(owner("metadata:\n  name: x\n  other:\n    labels:\n      argocd.argoproj.io/instance: a\n"))
    }
}
