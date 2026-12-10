package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectPath

/** Small builders for object trees, so a test reads like the YAML it stands for. */
internal fun obj(vararg fields: Pair<String, FieldNode>): FieldNode.Fields = FieldNode.Fields(fields.map { Field(it.first, it.second) })

internal fun list(vararg items: FieldNode): FieldNode.Items = FieldNode.Items(items.toList())

internal fun text(value: String): FieldNode.Text = FieldNode.Text(value)

internal fun num(value: Int): FieldNode.Numeric = FieldNode.Numeric(value.toString())

internal fun masked(fingerprint: String?): FieldNode.Masked = FieldNode.Masked(8, fingerprint)

internal fun path(vararg keys: String): ObjectPath = ObjectPath.of(*keys)

internal fun ObjectPath.item(vararg keys: Pair<String, FieldNode>): ObjectPath =
    this + ObjectPath.Step.Item(keys.map { Field(it.first, it.second) })

internal fun ObjectPath.key(name: String): ObjectPath = this + ObjectPath.Step.Key(name)

/** A schema path with `[]` for a list item: `field("spec", "containers", "[]", "ports")`. */
internal fun field(vararg steps: String): FieldPath = FieldPath(steps.map { if (it == "[]") FieldStep.Item else FieldStep.Key(it) })

/** The keys of a Deployment's containers and their ports and environment, as the server's `managedFields` say. */
internal val deploymentKeys = ListKeys(
    mapOf(
        field("spec", "template", "spec", "containers") to listOf("name"),
        field("spec", "template", "spec", "containers", "[]", "env") to listOf("name"),
        field("spec", "template", "spec", "containers", "[]", "ports") to listOf("containerPort", "protocol"),
    ),
)

internal fun container(name: String, image: String, vararg more: Pair<String, FieldNode>): FieldNode.Fields =
    obj("name" to text(name), "image" to text(image), *more)

/** A Deployment as the server returns it, small enough to read. */
internal fun deployment(
    containers: List<FieldNode> = listOf(container("web", "nginx:1.25"), container("log", "fluent:2")),
    replicas: Int = 2,
    labels: FieldNode.Fields = obj("app" to text("web")),
    resourceVersion: String = "100",
    generation: Int = 4,
    status: FieldNode.Fields = obj("readyReplicas" to num(2)),
    tolerations: FieldNode.Items? = null,
): FieldNode.Fields = obj(
    "apiVersion" to text("apps/v1"),
    "kind" to text("Deployment"),
    "metadata" to obj(
        "name" to text("web"),
        "namespace" to text("shop"),
        "uid" to text("u-1"),
        "resourceVersion" to text(resourceVersion),
        "generation" to num(generation),
        "labels" to labels,
    ),
    "spec" to obj(
        "replicas" to num(replicas),
        "template" to obj(
            "spec" to obj(
                *listOfNotNull(
                    "containers" to FieldNode.Items(containers),
                    tolerations?.let { "tolerations" to it },
                ).toTypedArray(),
            ),
        ),
    ),
    "status" to status,
)

internal val containers: ObjectPath = path("spec", "template", "spec", "containers")
