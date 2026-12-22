package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.DeleteOptions
import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.client.Preconditions
import io.github.johnnycube.kubekmp.client.PropagationPolicy
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * The requests of the standard actions (spec, "The standard actions"), written from the domain's [StandardChange]. Each
 * is the request kubectl sends for the same action, so the server and the cluster's controllers see what they see from
 * kubectl. Pure: no client here, [KubeWritePort] sends what this returns, and `WritesArchitectureTest` keeps it so.
 */
internal object StandardPatches {
    const val RESTARTED_AT = "kubectl.kubernetes.io/restartedAt"
    const val INSTANTIATE = "cronjob.kubernetes.io/instantiate"

    /** The patch of a change that is one, or null for the changes that are a create, an undo or a delete. */
    fun of(change: StandardChange): Patch? = when (change) {
        is StandardChange.Restart -> {
            val annotation = obj(RESTARTED_AT to JsonPrimitive(change.restartedAt))
            Patch.StrategicMerge(nested("spec", "template", "metadata", "annotations", leaf = annotation))
        }
        // kubectl sends `null` to resume and to uncordon: the field is dropped rather than set to false.
        is StandardChange.Paused -> Patch.StrategicMerge(nested("spec", leaf = obj("paused" to trueOrNull(change.paused))))
        is StandardChange.Unschedulable ->
            Patch.StrategicMerge(nested("spec", leaf = obj("unschedulable" to trueOrNull(change.unschedulable))))
        is StandardChange.Suspended -> Patch.Merge(nested("spec", leaf = obj("suspend" to JsonPrimitive(change.suspended))))
        is StandardChange.Metadata -> {
            val field = if (change.field == MetadataField.LABELS) "labels" else "annotations"
            val entries = change.set.map { (key, value) -> key to JsonPrimitive(value) } + change.remove.map { it to JsonNull }
            Patch.Merge(nested("metadata", field, leaf = JsonObject(entries.toMap())))
        }
        is StandardChange.UndoTo, is StandardChange.RunJob, is StandardChange.Delete -> null
    }

    /** kubectl's default is background; a delete without a policy leaves a Job's pods behind (kube-kmp's note). */
    fun deleteOptions(delete: StandardChange.Delete?, dryRun: Boolean, uid: String? = delete?.uid): DeleteOptions {
        val policy = when (delete?.propagation ?: Propagation.BACKGROUND) {
            Propagation.BACKGROUND -> PropagationPolicy.BACKGROUND
            Propagation.FOREGROUND -> PropagationPolicy.FOREGROUND
            Propagation.ORPHAN -> PropagationPolicy.ORPHAN
        }
        return DeleteOptions(propagationPolicy = policy, preconditions = uid?.let { Preconditions(uid = it) }, dryRun = dryRun)
    }

    /**
     * The `DeleteOptions` body [deleteOptions] stands for, as the API server reads it: what the write channel's check
     * requires a delete's attempt to carry (the uid precondition the domain read and the propagation the user chose; a
     * dry run in the body too). Written here from the domain's change, not by kube-kmp, so the comparison is not circular.
     */
    fun deleteBody(delete: StandardChange.Delete?, dryRun: Boolean, uid: String? = delete?.uid): JsonObject = buildJsonObject {
        put("kind", JsonPrimitive("DeleteOptions"))
        put("apiVersion", JsonPrimitive("v1"))
        val policy = when (delete?.propagation ?: Propagation.BACKGROUND) {
            Propagation.BACKGROUND -> "Background"
            Propagation.FOREGROUND -> "Foreground"
            Propagation.ORPHAN -> "Orphan"
        }
        put("propagationPolicy", JsonPrimitive(policy))
        uid?.let { put("preconditions", buildJsonObject { put("uid", JsonPrimitive(it)) }) }
        if (dryRun) put("dryRun", buildJsonArray { add(JsonPrimitive("All")) })
    }

    /**
     * Whether [current] is still the object a delete's tier was read from: the same uid, the same controlling owner's
     * kind, and finalizers only where there were some. Anything else may make the delete wider than what the user
     * confirmed (M4-2 review M2), so the adapter sends nothing.
     */
    fun stillAsRead(current: KubeObject, read: StandardChange.Delete): Boolean {
        val controller = current.controller?.let { GroupKind.fromApiVersion(it.apiVersion, it.kind) }
        return current.uid == read.uid && controller == read.controller && (read.hasFinalizers || current.finalizers.isEmpty())
    }

    /**
     * The Job of a run now, as `kubectl create job --from=cronjob/…` builds it: the CronJob's `spec.jobTemplate` with its
     * labels and annotations, the annotation `cronjob.kubernetes.io/instantiate: manual`, and the CronJob as controller
     * owner. Null when [cronJob] is not the one the user confirmed (another uid) or has no template.
     *
     * The owner reference has no `blockOwnerDeletion`, as kubectl's `create job` (M4-2 review M3): setting it needs the
     * `update` permission on `cronjobs/finalizers`, which a user who may create Jobs often lacks. Where the template
     * sets `cronjob.kubernetes.io/instantiate` itself, `manual` wins; kubectl copies the template's annotations over it.
     */
    fun job(cronJob: KubeObject, change: StandardChange.RunJob, namespace: String): KubeObject? {
        val uid = cronJob.uid ?: return null
        if (uid != change.cronJobUid) return null
        val template = cronJob.objectAt("spec", "jobTemplate") ?: return null
        val spec = template["spec"] as? JsonObject ?: return null
        val templateMeta = template["metadata"] as? JsonObject
        val labels = templateMeta?.get("labels") as? JsonObject ?: JsonObject(emptyMap())
        val templateAnnotations = templateMeta?.get("annotations") as? JsonObject ?: JsonObject(emptyMap())
        val annotations = templateAnnotations + (INSTANTIATE to JsonPrimitive("manual"))
        val raw = buildJsonObject {
            put("apiVersion", JsonPrimitive("batch/v1"))
            put("kind", JsonPrimitive("Job"))
            put(
                "metadata",
                buildJsonObject {
                    put("name", JsonPrimitive(change.jobName))
                    put("namespace", JsonPrimitive(namespace))
                    put("labels", labels)
                    put("annotations", JsonObject(annotations))
                    put(
                        "ownerReferences",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("apiVersion", JsonPrimitive(cronJob.apiVersion ?: "batch/v1"))
                                    put("kind", JsonPrimitive("CronJob"))
                                    put("name", JsonPrimitive(cronJob.name.orEmpty()))
                                    put("uid", JsonPrimitive(uid))
                                    put("controller", JsonPrimitive(true))
                                },
                            )
                        },
                    )
                },
            )
            put("spec", spec)
        }
        return KubeObject(raw)
    }

    private fun trueOrNull(on: Boolean): JsonElement = if (on) JsonPrimitive(true) else JsonNull

    private fun obj(vararg entries: Pair<String, JsonElement>): JsonObject = JsonObject(entries.toMap())

    /** `{"a":{"b":leaf}}` for the path a, b, written compactly as the server gets it. */
    private fun nested(vararg path: String, leaf: JsonObject): String =
        path.foldRight(leaf) { key, inner -> obj(key to inner) }.toString()
}
