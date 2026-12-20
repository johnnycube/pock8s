package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.RevealPaths
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.SecretValuePort
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive

/**
 * The one read of a Secret's values that is not masked (backlog M4-12, M4-8 design 6.3): the session's [SecretValuePort].
 *
 * Before any request it checks the grant: issued by the app's one reveal authority, [reveals], which the graph hands the
 * gateway (by identity, as the write channel checks a ticket's guard); handed in with that authority's own factory, which
 * only the reveal's use case holds, so no value leaves here without the security log's line; still holding; for this
 * session's [cluster]; and for the server and trust this session's client was built for ([endpoint]: address, TLS server
 * name and how TLS is verified, as the write channel compares a ticket's). A [reveals] or [endpoint] of null (a session
 * built without them, in a test) refuses every grant. The path must be one a reveal covers ([RevealPaths]).
 * Then one GET of the Secret, whose uid must be the grant's, and the value at the path, as stored, with its fingerprint
 * under the process's key, so a screen can tell it from the mask it shows.
 *
 * No value goes into a failure, an exception or a log: a failed read maps through [KubeFailures] like every other, which
 * keeps nothing of a response body but the server's status message, and the API server's answer to a GET of a Secret
 * holds no value in its status.
 */
internal class KubeSecretValuePort(
    private val cluster: ClusterId,
    private val holder: ClientHolder,
    private val discovery: DiscoveryPort,
    private val fingerprints: MaskFingerprints,
    private val auth: AuthContext,
    private val reveals: SecretReveals?,
    private val endpoint: Endpoint?,
) : SecretValuePort {
    override suspend fun read(grant: RevealGrant, path: ObjectPath, factory: RevealFactory): SecretValueRead {
        val authority = reveals ?: return SecretValueRead.Refused
        // A manifest's sealed values come from its seal, never from the cluster (M4-8 A6): nothing is read under such a grant.
        if (!grant.grantedBy(authority) || !authority.owns(factory) || grant.ofManifest) return SecretValueRead.Refused
        if (!grant.holds()) return SecretValueRead.Ended
        if (grant.cluster != cluster || endpoint?.let(grant::reaches) != true) return SecretValueRead.Refused
        if (grant.ref.kind != GroupKind.SECRET || RevealPaths.encodingAt(grant.ref.kind, path) == null) return SecretValueRead.NotCovered
        val type = when (val ready = discovery.catalog().first { it !is DiscoveryState.Loading }) {
            is DiscoveryState.Ready -> ready.catalog.find(GroupKind.SECRET)
                ?: return SecretValueRead.Failed(KubeFailure.UnknownKind("Secret"))
            is DiscoveryState.Failed -> return SecretValueRead.Failed(ready.failure)
            DiscoveryState.Loading -> return SecretValueRead.Failed(KubeFailure.UnknownKind("Secret"))
        }
        val ref = grant.ref
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, ref = ref)
        // Asked again right before the request: a lock, the background or Hide while discovery answered sends nothing.
        if (!grant.holds()) return SecretValueRead.Ended
        val obj = when (
            val read = outcomeOf(subject, auth) {
                holder.get().get(KubeResourcePort.resourceRef(type).obj(ref.name, ref.namespace))
            }
        ) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> return SecretValueRead.Failed(read.failure)
        }
        if (obj.truncated) return SecretValueRead.Failed(TRUNCATED)
        if (obj.uid != grant.uid) return SecretValueRead.Replaced
        val value = EditTexts.at(obj.raw, path) as? JsonPrimitive
        if (value == null || !value.isString) return SecretValueRead.Missing
        val stored = value.content
        val made = factory.value(grant, path, stored, fingerprints.of(EditTexts.fingerprintOf(value))) ?: return SecretValueRead.NotCovered
        return SecretValueRead.Shown(made)
    }

    override fun toString(): String = "KubeSecretValuePort(${cluster.value})"

    private companion object {
        val TRUNCATED: KubeFailure = KubeFailure.Unexpected("The Secret was cut when it was read, so its values are not shown")
    }
}
