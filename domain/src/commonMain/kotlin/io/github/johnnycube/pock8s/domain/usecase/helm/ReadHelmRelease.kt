package io.github.johnnycube.pock8s.domain.usecase.helm

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DecodedHelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmChartRead
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRelease
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.HelmDecoder
import io.github.johnnycube.pock8s.domain.usecase.manifest.SealManifest

/**
 * One revision of a release (M7-5): one GET of its storage Secret, decoded within [HelmLimits], its
 * manifest sealed, its values left out.
 *
 * - The decoder hands out neither the user's values nor the notes, which may hold secrets: both are shown only through a
 *   reveal of the storage Secret (`RevealHelmValues`).
 * - The manifest goes through [SealManifest] the moment it is decoded, as a pasted manifest does: every value of a `v1`
 *   Secret becomes a token, and the seal is dropped at once, so no sealed value can be shown. A manifest the seal refuses
 *   is withheld whole. Hooks come without their manifests.
 * - Who applies the release (Flux, Argo CD) is read from the sealed manifest's labels only ([HelmDecoder.owner]); a
 *   withheld manifest names no owner.
 * - A release whose JSON names another release, namespace or revision than its Secret is refused ([HelmRefusal.MISMATCH]).
 * - [chart] reads the same Secret for the release list's row and keeps only the chart's name and versions.
 * - The payload is zeroed once decoded. The decoded strings are not; they go when the garbage collector frees them.
 */
@Inject
class ReadHelmRelease(
    private val sessions: ClusterSessions,
    private val decoder: HelmDecoder,
    private val sealManifest: SealManifest,
) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String, release: String, revision: Int): HelmReleaseRead {
        val (stored, decoded) = when (val read = decoded(cluster, namespace, release, revision)) {
            is Decoded.Read -> read.stored to read.release
            is Decoded.Refused -> return HelmReleaseRead.Refused(read.refusal)
            is Decoded.Failed -> return HelmReleaseRead.Failed(read.failure)
        }
        val manifest = sealed(cluster, decoded.manifest)
        return HelmReleaseRead.Read(released(stored, decoded, manifest, (manifest as? HelmManifest.Sealed)?.let(decoder::owner)))
    }

    /**
     * Only the chart of one revision, for a row of the release list: the same GET and decoding as a release read, the checks
     * included, and nothing else kept. The manifest is not sealed but dropped, as are the hooks and the description.
     */
    suspend fun chart(cluster: ClusterId, namespace: String, release: String, revision: Int): HelmChartRead =
        when (val read = decoded(cluster, namespace, release, revision)) {
            is Decoded.Read -> HelmChartRead.Read(read.release.chart)
            is Decoded.Refused -> HelmChartRead.Refused(read.refusal)
            is Decoded.Failed -> HelmChartRead.Failed(read.failure)
        }

    private sealed interface Decoded {
        class Read(val stored: HelmStoredRelease, val release: DecodedHelmRelease) : Decoded

        class Refused(val refusal: HelmRefusal) : Decoded

        class Failed(val failure: KubeFailure) : Decoded
    }

    /** One GET of the storage Secret, checked against the names asked for, decoded, the payload zeroed. */
    private suspend fun decoded(cluster: ClusterId, namespace: String, release: String, revision: Int): Decoded {
        if (!HelmLimits.isNamespace(namespace)) return Decoded.Failed(KubeFailure.InvalidName(namespace))
        if (!HelmLimits.isReleaseName(release) || revision < 1) return Decoded.Failed(KubeFailure.InvalidName(release))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return Decoded.Failed(opened.failure)
        }
        val stored = when (val read = session.helm.read(namespace, release, revision)) {
            is HelmStoredRead.Stored -> read.release
            is HelmStoredRead.Refused -> return Decoded.Refused(read.refusal)
            is HelmStoredRead.Failed -> {
                (read.failure as? KubeFailure.Forbidden)?.let { session.accessCache.invalidate(it.namespace) }
                return Decoded.Failed(read.failure)
            }
        }
        val entry = stored.entry
        if (entry.namespace != namespace || entry.release != release || entry.revision != revision) {
            stored.payload.wipe()
            return Decoded.Refused(HelmRefusal.MISMATCH)
        }
        val decoded = try {
            when (val decoding = decoder.decode(stored.payload)) {
                is HelmDecoding.Decoded -> decoding.release
                is HelmDecoding.Refused -> return Decoded.Refused(decoding.refusal)
            }
        } finally {
            stored.payload.wipe()
        }
        if (decoded.name != release || decoded.namespace != namespace || decoded.revision != revision) {
            return Decoded.Refused(HelmRefusal.MISMATCH)
        }
        return Decoded.Read(stored, decoded)
    }

    private suspend fun sealed(cluster: ClusterId, manifest: String): HelmManifest {
        if (manifest.isBlank()) return HelmManifest.Sealed(manifest, 0)
        return when (val sealing = sealManifest(cluster, manifest)) {
            is Outcome.Failure -> HelmManifest.Withheld(null)
            is Outcome.Success -> when (val result = sealing.value) {
                is ManifestSealing.Refused -> HelmManifest.Withheld(result.problem.kind)
                is ManifestSealing.Sealed -> {
                    // No reveal of a release's manifest: its tokens stay locked.
                    val count = result.sealed?.size ?: 0
                    result.sealed?.drop()
                    HelmManifest.Sealed(result.text, count)
                }
            }
        }
    }

    private fun released(stored: HelmStoredRelease, decoded: DecodedHelmRelease, manifest: HelmManifest, owner: HelmOwner?) = HelmRelease(
        entry = stored.entry.copy(status = decoded.status, statusWord = decoded.statusWord),
        uid = stored.uid,
        chart = decoded.chart,
        description = decoded.description,
        firstDeployed = decoded.firstDeployed,
        lastDeployed = decoded.lastDeployed,
        deleted = decoded.deleted,
        hasNotes = decoded.hasNotes,
        hooks = decoded.hooks,
        hasValues = decoded.hasValues,
        applyMethod = decoded.applyMethod,
        manifest = manifest,
        owner = owner,
    )
}
