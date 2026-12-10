package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.EditPort

/**
 * Stands in for the read gateway's edit port. [objects] holds the base each [open] returns, as the object is on the
 * cluster now; [prepared] turns an edited text into what the gateway would check and render, and [rendered] a merged
 * tree into text. By default [prepare] refuses and [render] gives a fixed text; tests script what they need, with the
 * bases and edits of [TestWriteAuthority.edits].
 */
class FakeEditPort : EditPort {
    val objects: MutableMap<ObjectRef, EditBase> = mutableMapOf()
    var failure: KubeFailure? = null
    var prepared: (EditBase, String) -> EditPreparation = { _, _ -> EditPreparation.Failed(KubeFailure.Unexpected("not scripted")) }
    var rendered: (EditBase, FieldNode.Fields) -> Outcome<String> = { _, _ -> Outcome.Success("rendered") }

    /** Every tree [render] was asked for, in order. */
    val renders: MutableList<Pair<EditBase, FieldNode.Fields>> = mutableListOf()

    override suspend fun open(ref: ObjectRef, factory: EditFactory): Outcome<EditBase> {
        failure?.let { return Outcome.Failure(it) }
        return objects[ref]?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.NotFound(ref))
    }

    override suspend fun prepare(base: EditBase, text: String, factory: EditFactory): EditPreparation = prepared(base, text)

    override suspend fun render(base: EditBase, content: FieldNode.Fields): Outcome<String> {
        renders += base to content
        return rendered(base, content)
    }
}
