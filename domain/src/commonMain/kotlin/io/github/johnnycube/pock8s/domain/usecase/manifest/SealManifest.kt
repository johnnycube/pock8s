package io.github.johnnycube.pock8s.domain.usecase.manifest

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * Seals a manifest's Secret values the moment its text enters the app (M4-8 design 6.1, step A6): a paste or an
 * opened file goes through here before the editor shows it. The read gateway takes every value of a `v1` Secret's `data`
 * and `stringData` out of the text and puts a token in its place; the values stay in the domain's [ManifestSeals],
 * dropped at the next lock. A text the gateway cannot seal is refused whole.
 *
 * The domain checks what it can see without YAML: the seal is the graph's authority's and holds, each of its tokens stands
 * exactly once in the text, the nonce is fresh (not in the text that came in), and a text without a seal comes back as it
 * came. Reads nothing from the cluster; the text stays the screen's, in memory only.
 */
@Inject
class SealManifest private constructor(private val sessions: ClusterSessions, private val seals: ManifestSeals) {
    suspend operator fun invoke(cluster: ClusterId, text: String): Outcome<ManifestSealing> = sealed(cluster, text, null, inEditor = false)

    /**
     * Seals a change of the editor's text (A6 review, item 5): [text] is the editor's text with the change in, [screens]
     * the seal its tokens belong to, or null when it holds none. The values the change brought in are added to a new seal
     * under the same nonce; every token of [screens] stays where it is. The screen takes the new seal and drops [screens].
     */
    suspend fun inEditor(cluster: ClusterId, text: String, screens: SealedValues?): Outcome<ManifestSealing> {
        if (screens != null && (!screens.sealedBy(seals) || !screens.holds())) {
            return Outcome.Success(ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.SEALED_VALUES_DROPPED)))
        }
        return sealed(cluster, text, screens, inEditor = true)
    }

    private suspend fun sealed(cluster: ClusterId, text: String, base: SealedValues?, inEditor: Boolean): Outcome<ManifestSealing> {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val sealing = session.manifests.seal(text, seals.sealFactory, base, inEditor)
        if (sealing !is ManifestSealing.Sealed) return Outcome.Success(sealing)
        val sealed = sealing.sealed
        val right = when {
            sealed == null -> sealing.text == text
            !(sealed.sealedBy(seals) && sealed.holds() && sealed.size > 0 && NONCE.matches(sealed.nonce)) -> false
            base == null ->
                "$MARKER${sealed.nonce}" !in text &&
                    (0 until sealed.size).all { count(sealing.text, "$MARKER${sealed.nonce}:$it$END") == 1 } &&
                    count(sealing.text, "$MARKER${sealed.nonce}:") == sealed.size
            // An extension: the same nonce, the base's tokens as they stood, each new one exactly once.
            else ->
                sealed !== base && sealed.nonce == base.nonce && sealed.size > base.size &&
                    (0 until base.size).all {
                        count(sealing.text, "$MARKER${sealed.nonce}:$it$END") ==
                            count(text, "$MARKER${sealed.nonce}:$it$END")
                    } &&
                    (base.size until sealed.size).all { count(sealing.text, "$MARKER${sealed.nonce}:$it$END") == 1 } &&
                    count(sealing.text, "$MARKER${sealed.nonce}:") == count(text, "$MARKER${sealed.nonce}:") + sealed.size - base.size
        }
        if (!right) {
            if (sealed !== base) sealed?.drop()
            return Outcome.Failure(KubeFailure.Unexpected("The manifest's values were sealed wrongly"))
        }
        return Outcome.Success(sealing)
    }

    private fun count(text: String, token: String): Int {
        var found = 0
        var at = text.indexOf(token)
        while (at >= 0) {
            found++
            at = text.indexOf(token, at + token.length)
        }
        return found
    }

    companion object {
        private const val MARKER = "⟪masked:"
        private const val END = "⟫"
        private val NONCE = Regex("[0-9a-f]{32}")

        /** For `domain-testing`'s `TestWriteAuthority` only: the constructor is private, so no feature captures the factory. */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, seals: ManifestSeals): SealManifest = SealManifest(sessions, seals)
    }
}
