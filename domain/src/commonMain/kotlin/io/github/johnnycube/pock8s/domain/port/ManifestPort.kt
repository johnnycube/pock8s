package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved

/**
 * The read side of applying a manifest (M4-8): a session port of the read gateway, which knows YAML, JSON and discovery.
 * It sends no write; the dry run and the apply go through `PreviewWrite` and `WriteGate` like every write.
 */
interface ManifestPort {
    /**
     * Splits [text] into its documents and checks each (M4-8 design, section 3): the bounds, one object per document,
     * `kind: List` opened, the kind and its scope from discovery, the namespace ([defaultNamespace] where the manifest
     * names none), the server's fields and masked values refused at their lines. Reads no object. Problems of the text
     * stand in the reading; a failure is one of the cluster (discovery unreachable). Documents and the reading are made
     * with [factory], the domain's.
     */
    suspend fun read(text: String, defaultNamespace: String?, factory: EditFactory): Outcome<ManifestReading>

    /**
     * Checks [document] again on its text, reads its object (at the manifest's version) right before it renders the body,
     * and renders the canonical body: with the live `resourceVersion` when the object exists, without when it does not.
     * The live object becomes the diff's base, masked with fingerprints. A 403 on the read fails with the missing
     * permission: an apply the app cannot diff is not offered. Made with [factory], from the same text as its tree.
     */
    suspend fun prepare(document: ManifestDocument, factory: EditFactory): ManifestPreparation

    /**
     * The text of [document] without the values at [fields], the server's paths of a field-manager conflict mapped to the
     * values of the decoded tree and only then to lines; a field it cannot place is listed, not guessed.
     */
    suspend fun leave(document: ManifestDocument, fields: List<FieldManagerConflict>): Outcome<FieldsLeft>

    /**
     * [text] without the fields only the server writes (design 3.6), in every document at once: `status`,
     * `metadata.managedFields`, `uid`, `resourceVersion` and the other fields [ManifestProblem.Kind.SERVER_FIELD] names,
     * and the annotation `kubectl.kubernetes.io/last-applied-configuration`. Whole lines go; a field the gateway cannot
     * take out as lines is listed, not guessed. Reads nothing from the cluster.
     */
    suspend fun withoutServerFields(text: String): Outcome<ServerFieldsRemoved>

    /**
     * The CustomResourceDefinition [name] (`widgets.example.com`) was applied in this session, or may have been: its kind
     * may be served soon, once the server established it. For a while, reads of a text whose unknown kind that CRD
     * defines may refresh the cluster's discovery again, now and then, until the kind is served. Without it a read
     * refreshes at most once per CRD name in a session, so a text that keeps its CRD unapplied does not cost a discovery on
     * every read. `ApplyManifest` calls it; it sends nothing.
     */
    suspend fun definitionApplied(name: String)

    /** The port of a session that cannot apply manifests yet (until M4-8 step A2); every call fails without a request. */
    object Unavailable : ManifestPort {
        private val failure = Outcome.Failure(KubeFailure.Unexpected("Applying a manifest is not available"))

        override suspend fun read(text: String, defaultNamespace: String?, factory: EditFactory): Outcome<ManifestReading> = failure

        override suspend fun prepare(document: ManifestDocument, factory: EditFactory): ManifestPreparation =
            ManifestPreparation.Failed(failure.failure)

        override suspend fun leave(document: ManifestDocument, fields: List<FieldManagerConflict>): Outcome<FieldsLeft> = failure

        override suspend fun withoutServerFields(text: String): Outcome<ServerFieldsRemoved> = failure

        override suspend fun definitionApplied(name: String) = Unit
    }
}
