package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Checks an edited text before its dry run (M4-1 design 3.5). The read gateway parses it, checks the tokens of the
 * masked values, puts their values back and renders the canonical body; the domain checks again what it can see without
 * JSON, so a gateway that slipped cannot hand on an edit of another object or a token as a value:
 *
 * - the edit belongs to this base, and its body is not empty;
 * - `apiVersion`, kind, name and namespace are the base's: changing them is no edit;
 * - `metadata.resourceVersion` and `metadata.uid` are the base's, present and unchanged: they make the update
 *   conditional, so a change since the object was read, or a new object under the same name, is a conflict instead of a
 *   silent overwrite. A pasted manifest without them, or with other values, is refused (review M1);
 * - no `metadata.managedFields`, and no token left in the body (S7);
 * - an edit that changes nothing is [EditPreparation.Unchanged], so there is nothing to review.
 */
@Inject
class PrepareEdit private constructor(private val sessions: ClusterSessions) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(cluster: ClusterId, base: EditBase, text: String): EditPreparation {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return EditPreparation.Failed(opened.failure)
        }
        return when (val prepared = session.edits.prepare(base, text, factory)) {
            is EditPreparation.Ready -> check(prepared.edit, base)
            else -> prepared
        }
    }

    private fun check(edit: PreparedEdit, base: EditBase): EditPreparation {
        val problems = buildList {
            if (edit.base !== base || edit.body.isBlank()) add(EditProblem(EditProblem.Kind.SYNTAX))
            if (!sameIdentity(edit.content, base)) add(EditProblem(EditProblem.Kind.IDENTITY_CHANGED))
            if (edit.content.at("metadata", "resourceVersion") != FieldNode.Text(base.resourceVersion)) {
                add(EditProblem(EditProblem.Kind.VERSION_CHANGED, path = "metadata.resourceVersion"))
            }
            if (edit.content.at("metadata", "uid") !=
                FieldNode.Text(base.uid)
            ) {
                add(EditProblem(EditProblem.Kind.VERSION_CHANGED, path = "metadata.uid"))
            }
            if (edit.content.at("metadata", "managedFields") !=
                null
            ) {
                add(EditProblem(EditProblem.Kind.MANAGED_FIELDS, path = "metadata.managedFields"))
            }
            if (TOKEN in edit.body) add(EditProblem(EditProblem.Kind.TOKEN_MISPLACED))
        }
        if (problems.isNotEmpty()) return EditPreparation.Invalid(problems)
        val changes = ObjectDiff.changes(base.content, edit.content, base.listKeys, Noise(base.statusSubresource))
        return if (changes.isEmpty()) EditPreparation.Unchanged else EditPreparation.Ready(edit)
    }

    private fun sameIdentity(content: FieldNode.Fields, base: EditBase): Boolean =
        content["apiVersion"] == FieldNode.Text(base.apiVersion) &&
            content["kind"] == FieldNode.Text(base.ref.kind.kind) &&
            content.at("metadata", "name") == FieldNode.Text(base.ref.name) &&
            content.at("metadata", "namespace") == base.ref.namespace?.let { FieldNode.Text(it) }

    companion object {
        /** How a masked value's token starts; the gateway puts the value back for every one, so none may reach the body. */
        private const val TOKEN = "⟪masked:"

        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [io.github.johnnycube.pock8s.domain.model.EditFactory]
         * (M4-1 re-review, N1); the app's graph builds the one instance on its sessions.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions): PrepareEdit = PrepareEdit(sessions)
    }
}
