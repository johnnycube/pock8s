package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealedOwner
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Reads a manifest's text into its documents (M4-8 design, section 3): the read gateway splits and checks it against the
 * cluster's discovery, with [defaultNamespace] where a document names none. Reads no object and sends nothing; the text
 * stays the screen's, in memory only.
 */
@Inject
class ReadManifest private constructor(private val sessions: ClusterSessions, private val seals: ManifestSeals) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(
        cluster: ClusterId,
        text: String,
        defaultNamespace: String?,
        sealed: SealedValues? = null,
    ): Outcome<ManifestReading> {
        // A seal of another authority puts nothing into a body; checked before the gateway sees it (A6 review, item 14).
        if (sealed != null && !sealed.sealedBy(seals)) return Outcome.Failure(KubeFailure.Unexpected(OTHER_SEAL))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val read = session.manifests.read(text, defaultNamespace, sealed, factory)
        val reading = (read as? Outcome.Success)?.value ?: return read
        // A reading of another text, or with another default, would put the review's lines and namespace beside text
        // the user does not see.
        val ours = reading.text == text && reading.defaultNamespace == defaultNamespace &&
            reading.documents.withIndex().all { (index, document) ->
                document.index == index && document.text == text && document.defaultNamespace == defaultNamespace
            }
        if (!ours) return Outcome.Failure(KubeFailure.Unexpected("The manifest was read from another text"))
        // Each token where its value was sealed, of this text's seal, once in the whole text (A6): a gateway that slipped
        // puts no value into another document's, another field's or another import's body.
        val tokens = reading.documents.flatMap { it.sealedValues }
        val sealedRight = reading.documents.all { document ->
            document.sealedValues.isEmpty() || (sealed != null && document.sealed === sealed)
        } && tokens.map { it.number }.toSet().size == tokens.size &&
            tokens.all { sealed != null && sealed.pathOf(it.number) == it.path } &&
            reading.documents.all { document -> document.sealedValues.all { sealed != null && owns(document, sealed.ownerOf(it.number)) } }
        if (!sealedRight) return Outcome.Failure(KubeFailure.Unexpected("The manifest's sealed values were read wrongly"))
        return Outcome.Success(reading.boundTo(cluster))
    }

    /**
     * Whether [document] is the Secret [owner] names (A6 review, item 7): its name, and its namespace where the text wrote
     * one. The gateway checks the kind as written and the occurrence; this is what the domain can see.
     */
    private fun owns(document: ManifestDocument, owner: SealedOwner?): Boolean {
        if (owner == null) return true
        val target = document.target ?: return false
        return target.kind == GroupKind.SECRET && owner.name == target.name &&
            (owner.namespace == null || owner.namespace == target.namespace)
    }

    companion object {
        internal const val OTHER_SEAL = "The manifest's sealed values are not this app's"

        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [EditFactory]; the app's graph builds the one instance.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, seals: ManifestSeals): ReadManifest = ReadManifest(sessions, seals)
    }
}
