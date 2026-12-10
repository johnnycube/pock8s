package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * The read side of the YAML edit (M4-1): a session port of the read gateway, which knows YAML and JSON and holds the
 * masked values the domain never sees. It sends no write; the edit's dry run and save go through `PreviewWrite` and
 * `WriteGate` like every write.
 */
interface EditPort {
    /**
     * Reads [ref] at the version discovery prefers and returns it as an [EditBase]: the text with a token for each masked
     * value, under a nonce of this opening, and the tree, the owners and the list keys. The base is made with [factory],
     * the domain's (review L1).
     */
    suspend fun open(ref: ObjectRef, factory: EditFactory): Outcome<EditBase>

    /**
     * Checks [text] as an edit of [base] (syntax, one object, identity, tokens), puts the masked values back from the
     * object as it is at the base's `resourceVersion`, and renders the canonical body. A newer object is a stale
     * conflict, before any dry run. The edit is made with [factory], from the same text as its tree (review L2).
     */
    suspend fun prepare(base: EditBase, text: String, factory: EditFactory): EditPreparation

    /**
     * The YAML text of [content] as an edit of [base], with [base]'s tokens for its masked values: what the editor shows
     * after a merge. Fails for a masked value [base] does not hold at that path.
     */
    suspend fun render(base: EditBase, content: FieldNode.Fields): Outcome<String>

    /** The port of a session that cannot edit yet; every call fails without a request. */
    object Unavailable : EditPort {
        private val failure = Outcome.Failure(KubeFailure.Unexpected("Editing is not available"))

        override suspend fun open(ref: ObjectRef, factory: EditFactory): Outcome<EditBase> = failure

        override suspend fun prepare(base: EditBase, text: String, factory: EditFactory): EditPreparation =
            EditPreparation.Failed(failure.failure)

        override suspend fun render(base: EditBase, content: FieldNode.Fields): Outcome<String> = failure
    }
}
