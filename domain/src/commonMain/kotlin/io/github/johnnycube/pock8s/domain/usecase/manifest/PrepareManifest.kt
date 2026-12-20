package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Checks one document of a manifest before its dry run (M4-8 design 4.1 to 4.5). The read gateway reads the object it
 * names, right before it renders the canonical body with the live `resourceVersion`, or without one for an object that
 * does not exist. The domain checks again what it can see without JSON, so a gateway that slipped cannot hand on another
 * object, a copied version or a server's field:
 *
 * - a document with a blocking problem goes nowhere: nothing is read for it;
 * - the prepared manifest belongs to this document, and its body is not empty;
 * - `apiVersion`, kind, name and namespace of the tree are the document's, the default namespace where it named none;
 * - an existing object: `metadata.resourceVersion` is the one of the live object the gateway read, so a change since
 *   is a stale conflict; a new one: there is none, and the channel creates or sends nothing (design 7.3);
 * - no uid, no `metadata.managedFields`, no `status`, no masked value's token, and a body the API server stores;
 * - a document whose tokens stand for sealed values the lock dropped goes nowhere (A6): the gateway puts the values back
 *   into the body only while the seal holds, so a token left in a body is refused above.
 */
@Inject
class PrepareManifest private constructor(private val sessions: ClusterSessions, private val seals: ManifestSeals) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(cluster: ClusterId, document: ManifestDocument): ManifestPreparation {
        // The values its tokens stand for were dropped at a lock: never typed back, never sent as tokens (A6).
        if (!document.sealedHolds) return ManifestPreparation.Invalid(listOf(ManifestProblem(Kind.SEALED_VALUES_DROPPED)))
        // Only the graph's authority's seal puts values into a body (A6 review, item 14).
        if (document.sealedValues.isNotEmpty() && document.sealed?.sealedBy(seals) != true) {
            return ManifestPreparation.Failed(KubeFailure.Unexpected(ReadManifest.OTHER_SEAL))
        }
        if (!document.ready) {
            return ManifestPreparation.Invalid(
                document.problems.filter {
                    it.kind.blocking
                }.ifEmpty { listOf(ManifestProblem(Kind.IDENTITY_MISSING)) },
            )
        }
        // Read on another cluster, or by no `ReadManifest`: its namespace and discovery are not this cluster's (review M2).
        if (document.cluster != cluster) return ManifestPreparation.Failed(KubeFailure.Unexpected(OTHER_CLUSTER))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return ManifestPreparation.Failed(opened.failure)
        }
        return when (val prepared = session.manifests.prepare(document, factory)) {
            is ManifestPreparation.Ready -> check(
                prepared.manifest,
                document,
                checkNotNull(document.target),
                checkNotNull(document.apiVersion),
            )
            else -> prepared
        }
    }

    private fun check(manifest: PreparedManifest, document: ManifestDocument, target: ObjectRef, apiVersion: String): ManifestPreparation {
        val content = manifest.content
        val live = manifest.live
        val version = content.at("metadata", "resourceVersion")
        val problems = buildList {
            if (manifest.document !== document || manifest.body.isBlank()) add(ManifestProblem(Kind.IDENTITY_CHANGED))
            if (manifest.ref != target || manifest.apiVersion != apiVersion || !names(content, apiVersion, target)) {
                add(ManifestProblem(Kind.IDENTITY_CHANGED))
            }
            when {
                live == null -> if (version != null) add(ManifestProblem(Kind.VERSION_CHANGED, path = RESOURCE_VERSION))
                live.ref != target -> add(ManifestProblem(Kind.IDENTITY_CHANGED))
                // A cut object cannot be diffed: the review would hide what the apply changes.
                live.truncated -> add(ManifestProblem(Kind.LIVE_OBJECT_CUT))
                version != FieldNode.Text(live.resourceVersion) -> add(ManifestProblem(Kind.VERSION_CHANGED, path = RESOURCE_VERSION))
            }
            if (content.at("metadata", "uid") != null) add(ManifestProblem(Kind.SERVER_FIELD, path = "metadata.uid"))
            if (content.at("metadata", "managedFields") != null) add(ManifestProblem(Kind.SERVER_FIELD, path = "metadata.managedFields"))
            if (content["status"] != null) add(ManifestProblem(Kind.SERVER_FIELD, path = "status"))
            if (TOKEN in manifest.body) add(ManifestProblem(Kind.MASKED_TOKEN))
            if (manifest.body.length > MAX_BODY_BYTES ||
                manifest.body.encodeToByteArray().size > MAX_BODY_BYTES
            ) {
                add(ManifestProblem(Kind.BODY_TOO_LARGE))
            }
        }
        return if (problems.isEmpty()) ManifestPreparation.Ready(manifest) else ManifestPreparation.Invalid(problems.distinct())
    }

    private fun names(content: FieldNode.Fields, apiVersion: String, target: ObjectRef): Boolean =
        content["apiVersion"] == FieldNode.Text(apiVersion) &&
            content["kind"] == FieldNode.Text(target.kind.kind) &&
            GroupKind.fromApiVersion(apiVersion, target.kind.kind) == target.kind &&
            content.at("metadata", "name") == FieldNode.Text(target.name) &&
            content.at("metadata", "namespace") == target.namespace?.let { FieldNode.Text(it) }

    companion object {
        private const val RESOURCE_VERSION = "metadata.resourceVersion"

        /** How a masked value's token starts; no body may carry one (S7). */
        private const val TOKEN = "⟪masked:"

        /** The largest body an apply sends (design 3.1): the API server stores about 1.5 MiB per object. */
        internal const val MAX_BODY_BYTES = 1024 * 1024

        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [EditFactory]; the app's graph builds the one instance.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, seals: ManifestSeals): PrepareManifest = PrepareManifest(sessions, seals)
    }
}
