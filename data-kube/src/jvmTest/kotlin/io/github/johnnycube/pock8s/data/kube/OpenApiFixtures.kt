package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import java.util.zip.GZIPInputStream

/**
 * OpenAPI v3 documents as an API server sent them: recorded on 7 December 2026 from the k3d cluster `pock8s-test`
 * (k3s v1.37.3) with `kubectl get --raw /openapi/v3/<group version>`, whole and unedited, gzipped to keep the
 * repository small. The gadget documents are what that server published for `gadget-crd.json`, the CRD the live test
 * installs. To record again, apply the CRD, run the command for each file, and `gzip -9 -n` the answers.
 */
internal object OpenApiFixtures {
    const val GADGET_GROUP = "p02-fields.pock8s.example"

    val POD = GroupVersionKind(GroupKind("", "Pod"), "v1")
    val SECRET = GroupVersionKind(GroupKind("", "Secret"), "v1")
    val DEPLOYMENT = GroupVersionKind(GroupKind("apps", "Deployment"), "v1")
    val CRD = GroupVersionKind(GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"), "v1")
    val GADGET = GroupVersionKind(GroupKind(GADGET_GROUP, "P02FieldsGadget"), "v1")
    val GADGET_ALPHA = GroupVersionKind(GroupKind(GADGET_GROUP, "P02FieldsGadget"), "v1alpha1")
    val POD_METRICS = GroupVersionKind(GroupKind("metrics.k8s.io", "PodMetrics"), "v1beta1")

    /** The bytes of `/openapi/v3/<name>` with dashes for slashes, for example `api-v1` or `apps-v1`. */
    fun bytes(name: String): ByteArray {
        val stream = requireNotNull(javaClass.getResourceAsStream("/openapi/$name.json.gz")) { "no fixture $name" }
        return GZIPInputStream(stream).use { it.readBytes() }
    }

    fun text(name: String): String = requireNotNull(javaClass.getResourceAsStream("/openapi/$name")) { "no fixture $name" }
        .use { it.readBytes().decodeToString() }

    fun document(name: String): OpenApiDocument = OpenApiDocument.parse(bytes(name), hash = name)

    /** `spec.containers[].image` from `"spec.containers[].image"`: dots separate keys, `[]` is an item. */
    fun path(text: String): FieldPath = FieldPath(
        text.split('.').filter { it.isNotEmpty() }.flatMap { part ->
            val key = part.removeSuffix("[]")
            listOfNotNull(FieldStep.Key(key), FieldStep.Item.takeIf { part.endsWith("[]") })
        },
    )
}
