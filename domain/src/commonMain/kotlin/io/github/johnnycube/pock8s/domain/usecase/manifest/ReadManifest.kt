package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Reads a manifest's text into its documents (M4-8 design, section 3): the read gateway splits and checks it against the
 * cluster's discovery, with [defaultNamespace] where a document names none. Reads no object and sends nothing; the text
 * stays the screen's, in memory only.
 */
@Inject
class ReadManifest private constructor(private val sessions: ClusterSessions) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(cluster: ClusterId, text: String, defaultNamespace: String?): Outcome<ManifestReading> {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val read = session.manifests.read(text, defaultNamespace, factory)
        val reading = (read as? Outcome.Success)?.value ?: return read
        // A reading of another text, or with another default, would put the review's lines and namespace beside text
        // the user does not see.
        val ours = reading.text == text && reading.defaultNamespace == defaultNamespace &&
            reading.documents.withIndex().all { (index, document) ->
                document.index == index && document.text == text && document.defaultNamespace == defaultNamespace
            }
        return if (ours) Outcome.Success(reading.boundTo(cluster)) else Outcome.Failure(KubeFailure.Unexpected("The manifest was read from another text"))
    }

    companion object {
        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [EditFactory]; the app's graph builds the one instance.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions): ReadManifest = ReadManifest(sessions)
    }
}
