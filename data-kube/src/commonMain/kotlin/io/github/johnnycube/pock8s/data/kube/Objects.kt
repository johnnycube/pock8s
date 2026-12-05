package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.OwnerRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.ContainerFacts
import io.github.johnnycube.pock8s.domain.status.ContainerState
import io.github.johnnycube.pock8s.domain.status.HealthInput
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.status.KindFacts
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.booleanOrNull
import kotlin.time.Instant

/**
 * Converts the library's JSON objects into the domain's neutral types (decision 0001: no JSON in the domain). The
 * library has already applied its depth and size limits; `managedFields` is dropped here because people never read it
 * and it doubles the size of every object.
 */
internal object Objects {
    fun ref(kind: GroupKind, obj: KubeObject): ObjectRef = ObjectRef(kind, obj.namespace, obj.name.orEmpty())

    fun createdAt(obj: KubeObject): Instant? = obj.creationTimestamp?.let(::instant)

    fun owners(obj: KubeObject): List<OwnerRef> = obj.ownerReferences.map { owner ->
        OwnerRef(ObjectRef(GroupKind.fromApiVersion(owner.apiVersion, owner.kind), obj.namespace, owner.name), owner.uid, owner.controller)
    }

    fun conditions(obj: KubeObject): List<ConditionView> = obj.conditions.map { ConditionView(it.type, it.status, it.reason, it.message) }

    fun health(kind: GroupKind, obj: KubeObject): HealthVerdict = HealthRules.evaluate(HealthProjection.of(kind, obj))

    /** The detail view of [obj], masked with [SecretMasking] before it leaves the adapter. */
    fun detail(kind: GroupKind, obj: KubeObject): ObjectDetail = SecretMasking.mask(
        ObjectDetail(
            ref = ref(kind, obj),
            uid = obj.uid.orEmpty(),
            resourceVersion = obj.resourceVersion,
            generation = obj.generation,
            createdAt = createdAt(obj),
            deletionRequestedAt = obj.deletionTimestamp?.let(::instant),
            labels = obj.labels,
            annotations = obj.annotations,
            owners = owners(obj),
            finalizers = obj.finalizers,
            conditions = conditions(obj),
            health = health(kind, obj),
            content = withoutManagedFields(fields(obj.raw)),
        ),
    )

    fun fields(json: JsonObject): FieldNode.Fields = FieldNode.Fields(json.entries.map { (name, value) -> Field(name, node(value)) })

    fun node(json: JsonElement): FieldNode = when (json) {
        is JsonObject -> fields(json)
        is JsonArray -> FieldNode.Items(json.map(::node))
        JsonNull -> FieldNode.Null
        is JsonPrimitive -> when {
            json.isString -> FieldNode.Text(json.content)
            json.booleanOrNull != null -> FieldNode.Bool(json.booleanOrNull == true)
            else -> FieldNode.Numeric(json.content)
        }
    }

    /**
     * Back to JSON for the YAML viewer. A masked value becomes the fixed text [SecretMasking.MASK], never its length,
     * so the YAML does not tell how long a password is.
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun json(node: FieldNode): JsonElement = when (node) {
        is FieldNode.Fields -> JsonObject(node.entries.associate { it.name to json(it.value) })
        is FieldNode.Items -> JsonArray(node.values.map(::json))
        is FieldNode.Text -> JsonPrimitive(node.value)
        is FieldNode.Numeric -> JsonUnquotedLiteral(node.literal)
        is FieldNode.Bool -> JsonPrimitive(node.value)
        FieldNode.Null -> JsonNull
        is FieldNode.Masked -> JsonPrimitive(SecretMasking.MASK)
    }

    private fun withoutManagedFields(content: FieldNode.Fields): FieldNode.Fields = FieldNode.Fields(
        content.entries.map { field ->
            val metadata = field.value
            if (field.name == "metadata" && metadata is FieldNode.Fields) {
                Field(field.name, FieldNode.Fields(metadata.entries.filterNot { it.name == "managedFields" }))
            } else {
                field
            }
        },
    )

    fun instant(text: String): Instant? = try {
        Instant.parse(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * Projects the few fields the domain's health strategies need (`HealthInput`). The adapter never decides health
 * itself; it only reads. Kubernetes omits zero counters from status, so a missing count is zero, not unknown.
 */
internal object HealthProjection {
    fun of(kind: GroupKind, obj: KubeObject): HealthInput = HealthInput(
        kind = kind,
        conditions = Objects.conditions(obj),
        generation = obj.generation,
        observedGeneration = obj.observedGeneration,
        suspended = obj.boolean("spec", "suspend") == true || obj.boolean("spec", "paused") == true,
        deleting = obj.isTerminating,
        facts = facts(kind, obj),
    )

    private fun facts(kind: GroupKind, obj: KubeObject): KindFacts? {
        val status = obj.status
        return when (kind) {
            GroupKind.POD -> KindFacts.Pod(
                phase = status?.string("phase"),
                reason = status?.string("reason"),
                containers = containers(obj, "containerStatuses"),
                initContainers = containers(obj, "initContainerStatuses"),
            )
            GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET -> KindFacts.Replicas(
                desired = obj.long("spec", "replicas")?.toInt() ?: 1,
                ready = status?.int("readyReplicas") ?: 0,
                updated = status?.int("updatedReplicas") ?: 0,
                available = status?.int("availableReplicas") ?: 0,
            )
            GroupKind.REPLICA_SET -> KindFacts.Replicas(
                desired = obj.long("spec", "replicas")?.toInt() ?: 1,
                ready = status?.int("readyReplicas") ?: 0,
                available = status?.int("availableReplicas") ?: 0,
            )
            GroupKind.DAEMON_SET -> KindFacts.Replicas(
                desired = status?.int("desiredNumberScheduled") ?: 0,
                ready = status?.int("numberReady") ?: 0,
                updated = status?.int("updatedNumberScheduled") ?: 0,
                available = status?.int("numberAvailable") ?: 0,
            )
            GroupKind.JOB -> KindFacts.Job(
                active = status?.int("active") ?: 0,
                succeeded = status?.int("succeeded") ?: 0,
                failed = status?.int("failed") ?: 0,
            )
            GroupKind.NODE -> KindFacts.Node(unschedulable = obj.boolean("spec", "unschedulable") == true)
            else -> null
        }
    }

    private fun containers(obj: KubeObject, field: String): List<ContainerFacts> =
        obj.arrayAt("status", field)?.mapNotNull { element ->
            val container = element.asObjectOrNull() ?: return@mapNotNull null
            ContainerFacts(
                name = container.string("name").orEmpty(),
                ready = container.boolean("ready") == true,
                restartCount = container.int("restartCount") ?: 0,
                state = state(container.obj("state")),
            )
        }.orEmpty()

    private fun state(state: JsonObject?): ContainerState {
        state?.obj("running")?.let { return ContainerState.Running }
        state?.obj("terminated")?.let { return ContainerState.Terminated(it.string("reason"), it.int("exitCode") ?: 0) }
        return ContainerState.Waiting(state?.obj("waiting")?.string("reason"))
    }
}
