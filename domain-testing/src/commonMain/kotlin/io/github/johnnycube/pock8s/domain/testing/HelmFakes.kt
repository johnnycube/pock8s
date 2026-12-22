package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.DecodedHelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRelease
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.HelmDecoder
import io.github.johnnycube.pock8s.domain.port.HelmStoragePort

/**
 * Stands in for Helm's storage on a cluster (M7-5). [entries] are the storage Secrets by their labels; [stored] what a
 * GET of one gives, by release and revision (by default not found). Records every call.
 */
class FakeHelmStoragePort : HelmStoragePort {
    val entries: MutableList<HelmRevisionEntry> = mutableListOf()
    var unreadable: Int = 0
    var more: Boolean = false

    /** The last Secret of the answer as the server would order it; by default that of the last entry listed. */
    var last: ObjectRef? = null
    var failure: KubeFailure? = null
    val stored: MutableMap<Pair<String, Int>, HelmStoredRead> = mutableMapOf()

    /** Every list asked for: namespace and release. */
    val lists: MutableList<Pair<String?, String?>> = mutableListOf()

    /** Every GET: namespace, release and revision. */
    val reads: MutableList<Triple<String, String, Int>> = mutableListOf()

    override suspend fun revisions(namespace: String?, release: String?, limit: Int): Outcome<HelmRevisionPage> {
        lists += namespace to release
        failure?.let { return Outcome.Failure(it) }
        val page = entries.filter { (namespace == null || it.namespace == namespace) && (release == null || it.release == release) }
        val taken = page.take(limit)
        return Outcome.Success(HelmRevisionPage(taken, unreadable, more || page.size > limit, last ?: taken.lastOrNull()?.secret))
    }

    override suspend fun read(namespace: String, release: String, revision: Int): HelmStoredRead {
        reads += Triple(namespace, release, revision)
        failure?.let { return HelmStoredRead.Failed(it) }
        if (freshPayloads) {
            originals[release to revision]?.let { (entry, uid, bytes) ->
                return HelmStoredRead.Stored(HelmStoredRelease(entry, uid, HelmPayload(bytes.copyOf())))
            }
        }
        return stored[release to revision] ?: HelmStoredRead.Failed(KubeFailure.NotFound(null))
    }

    /**
     * Every GET of a stored revision gives a payload of its own, as the server does, instead of the one [store] returned:
     * for a screen that reads a revision again after the first read wiped its payload.
     */
    var freshPayloads: Boolean = false
    private val originals: MutableMap<Pair<String, Int>, Triple<HelmRevisionEntry, String, ByteArray>> = mutableMapOf()

    /** Scripts a GET of [entry]'s Secret that gives [payload], under [uid]. */
    fun store(entry: HelmRevisionEntry, payload: ByteArray = byteArrayOf(1, 2, 3), uid: String = "uid-${entry.revision}"): HelmPayload {
        val held = HelmPayload(payload)
        originals[entry.release to entry.revision] = Triple(entry, uid, payload.copyOf())
        stored[entry.release to entry.revision] = HelmStoredRead.Stored(HelmStoredRelease(entry, uid, held))
        return held
    }
}

/**
 * Stands in for the decoder of `data-helm`. [decoding] answers [decode], [valuesDecoding] answers [values]; both see the
 * payload's bytes, which the test can compare. By default both refuse as not a release.
 */
class FakeHelmDecoder : HelmDecoder {
    var decoding: (ByteArray?) -> HelmDecoding = { HelmDecoding.Refused(HelmRefusal.NOT_A_RELEASE) }
    var valuesDecoding: (ByteArray?) -> HelmValuesDecoding = { HelmValuesDecoding.Refused(HelmRefusal.NOT_A_RELEASE) }

    /** The bytes of every payload decoded, copied before the caller wipes them. */
    val payloads: MutableList<ByteArray> = mutableListOf()

    override suspend fun decode(payload: HelmPayload): HelmDecoding {
        payloads += payload.bytes()?.copyOf() ?: ByteArray(0)
        return decoding(payload.bytes())
    }

    override suspend fun values(payload: HelmPayload): HelmValuesDecoding {
        payloads += payload.bytes()?.copyOf() ?: ByteArray(0)
        return valuesDecoding(payload.bytes())
    }

    /** Answers [owner]; by default none. Records the sealed texts it was asked about. */
    var owning: (String) -> HelmOwner? = { null }
    val ownerTexts: MutableList<String> = mutableListOf()

    override fun owner(sealed: HelmManifest.Sealed): HelmOwner? {
        ownerTexts += sealed.text
        return owning(sealed.text)
    }
}

/** Revisions and decoded releases for Helm tests. */
object HelmFixtures {
    fun entry(
        release: String = "web",
        revision: Int = 1,
        namespace: String = "team-a",
        status: HelmStatus = HelmStatus.DEPLOYED,
        modifiedAt: Long? = 1_797_917_364,
    ): HelmRevisionEntry = HelmRevisionEntry(namespace, release, revision, status, status.word, modifiedAt)

    fun decoded(
        release: String = "web",
        revision: Int = 1,
        namespace: String = "team-a",
        manifest: String = "---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: web\n",
        hasNotes: Boolean = true,
    ): DecodedHelmRelease = DecodedHelmRelease(
        name = release,
        namespace = namespace,
        revision = revision,
        status = HelmStatus.DEPLOYED,
        statusWord = "deployed",
        chart = HelmChart("web", "0.1.0", "1.0"),
        description = "Install complete",
        firstDeployed = "2026-12-22T06:29:24Z",
        lastDeployed = "2026-12-22T06:29:24Z",
        deleted = "",
        hasNotes = hasNotes,
        hooks = emptyList(),
        hasValues = true,
        applyMethod = null,
        manifest = manifest,
    )
}
