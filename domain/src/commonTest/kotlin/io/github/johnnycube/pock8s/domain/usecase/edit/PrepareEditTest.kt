package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.list
import io.github.johnnycube.pock8s.domain.edit.num
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PrepareEditTest {
    private val h = EditHarness()
    private val base = base()

    private suspend fun prepare() = h.prepare(h.lab.id, base, "edited text")

    private fun FieldNode.Fields.set(vararg path: String, value: FieldNode): FieldNode.Fields {
        if (path.size == 1) return FieldNode.Fields(entries.filter { it.name != path[0] } + Field(path[0], value))
        return FieldNode.Fields(
            entries.map {
                if (it.name ==
                    path[0]
                ) {
                    Field(it.name, (it.value as FieldNode.Fields).set(*path.drop(1).toTypedArray(), value = value))
                } else {
                    it
                }
            },
        )
    }

    @Test
    fun anEditTheGatewayAcceptedIsReady() = runTest {
        h.preparesAs(deployment(replicas = 3))
        assertIs<EditPreparation.Ready>(prepare())
    }

    @Test
    fun anEditThatChangesNothingIsUnchanged() = runTest {
        h.preparesAs(deployment())
        assertEquals(EditPreparation.Unchanged, prepare())
        // What the server keeps for itself is no change either.
        h.preparesAs(deployment(generation = 9, status = obj("readyReplicas" to num(0))))
        assertEquals(EditPreparation.Unchanged, prepare())
    }

    @Test
    fun anEditOfAnotherObjectIsRefused() = runTest {
        for (other in listOf(
            deployment(replicas = 3).set("metadata", "name", value = text("api")),
            deployment(replicas = 3).set("metadata", "namespace", value = text("kube-system")),
            deployment(replicas = 3).set("kind", value = text("StatefulSet")),
            deployment(replicas = 3).set("apiVersion", value = text("apps/v1beta1")),
        )) {
            h.preparesAs(other)
            assertEquals(EditPreparation.Invalid(listOf(EditProblem(EditProblem.Kind.IDENTITY_CHANGED))), prepare())
        }
    }

    /**
     * The version and the uid make the update conditional: a pasted manifest without them, or with others, would
     * overwrite a concurrent change or a recreated object without a conflict (review M1).
     */
    @Test
    fun anEditKeepsTheVersionAndTheUidItWasOpenedAt() = runTest {
        fun FieldNode.Fields.without(vararg path: String): FieldNode.Fields =
            FieldNode.Fields(
                entries.map {
                    if (it.name ==
                        path[0]
                    ) {
                        Field(it.name, FieldNode.Fields((it.value as FieldNode.Fields).entries.filter { f -> f.name != path[1] }))
                    } else {
                        it
                    }
                },
            )
        val version = EditProblem(EditProblem.Kind.VERSION_CHANGED, path = "metadata.resourceVersion")
        val uid = EditProblem(EditProblem.Kind.VERSION_CHANGED, path = "metadata.uid")
        val cases = mapOf(
            deployment(replicas = 3).without("metadata", "resourceVersion") to listOf(version),
            deployment(replicas = 3, resourceVersion = "999") to listOf(version),
            deployment(replicas = 3).set("metadata", "resourceVersion", value = num(100)) to listOf(version),
            deployment(replicas = 3).without("metadata", "uid") to listOf(uid),
            deployment(replicas = 3).set("metadata", "uid", value = text("u-2")) to listOf(uid),
            deployment(replicas = 3).without("metadata", "uid").without("metadata", "resourceVersion") to listOf(version, uid),
            // A change of the version alone is no change that could be saved: it is refused, not Unchanged.
            deployment(resourceVersion = "101") to listOf(version),
        )
        for ((content, problems) in cases) {
            h.preparesAs(content)
            assertEquals(EditPreparation.Invalid(problems), prepare(), "$content")
        }
    }

    @Test
    fun managedFieldsAndTokensNeverReachTheBody() = runTest {
        h.preparesAs(deployment(replicas = 3).set("metadata", "managedFields", value = list()))
        assertEquals(EditProblem.Kind.MANAGED_FIELDS, assertIs<EditPreparation.Invalid>(prepare()).problems.single().kind)
        h.preparesAs(deployment(replicas = 3), body = """{"data":{"a":"⟪masked:n0nce:1⟫"}}""")
        assertEquals(EditPreparation.Invalid(listOf(EditProblem(EditProblem.Kind.TOKEN_MISPLACED))), prepare())
    }

    @Test
    fun anEditPreparedForAnotherBaseIsRefused() = runTest {
        val other = base(resourceVersion = "99")
        h.edits().prepared = { _, _ -> EditPreparation.Ready(h.prepared(other, deployment(replicas = 3))) }
        assertIs<EditPreparation.Invalid>(prepare())
    }

    @Test
    fun whatTheGatewayRefusesPassesThrough() = runTest {
        val invalid = EditPreparation.Invalid(listOf(EditProblem(EditProblem.Kind.SYNTAX, line = 3, column = 7)))
        h.edits().prepared = { _, _ -> invalid }
        assertEquals(invalid, prepare())
        val stale = EditPreparation.Failed(KubeFailure.Conflict(ConflictReason.Stale))
        h.edits().prepared = { _, _ -> stale }
        assertEquals(stale, prepare())
    }
}
