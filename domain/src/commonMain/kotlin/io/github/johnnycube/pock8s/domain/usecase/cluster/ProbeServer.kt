package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerCheck
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustVerdict
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe

/**
 * Asks a stored cluster's server, without credentials, which CA it presents and which version it runs, for the server
 * trust screen. It saves nothing: pinning needs the user's confirmation ([PinServerCa]), a changed CA needs
 * re-authentication ([AcceptCaChange]).
 *
 * The probe runs without the stored pin, so the adapter verifies the chain against the cluster's trust roots and reports
 * what the server presents; the comparison with the pin happens here. An adapter that reports the mismatch itself as
 * [KubeFailure.CaChanged] gives the same verdict.
 *
 * This is the first connection to a cluster that was just added, so a cluster on the local network fails here with
 * [KubeFailure.LocalNetworkDenied] while Android 17 blocks it, before anything connects.
 *
 * The demo cluster has no server, so nothing is asked and no name is looked up.
 */
@Inject
class ProbeServer(
    private val clusters: ClusterRepository,
    private val probe: ConnectionProbe,
    private val checkLocalNetwork: CheckLocalNetwork,
) {
    suspend operator fun invoke(id: ClusterId): Outcome<ServerCheck> = caught(saving = false) {
        if (id.isDemo) return Outcome.Failure(KubeFailure.Unexpected("The demo cluster has no server to check"))
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val endpoint = config.endpoint
        val pinned = endpoint.pin
        val result = beyondStorage(StepSentences.PROBE) {
            checkLocalNetwork(endpoint.origin)?.let { return Outcome.Failure(it) }
            when (val probed = probe.probe(endpoint.withPin(null))) {
                is Outcome.Success -> probed.value
                is Outcome.Failure -> {
                    val changed = probed.failure as? KubeFailure.CaChanged ?: return probed.explainedBy(checkLocalNetwork, endpoint.origin)
                    return Outcome.Success(ServerCheck(endpoint.origin, changed.presented, changed.pinned, null, TrustVerdict.CA_CHANGED))
                }
            }
        }
        val presented = result.caFingerprint
        val verdict = when {
            endpoint.tls !is TlsMode.Verified || presented == null -> TrustVerdict.NOT_PINNABLE
            pinned == null -> TrustVerdict.FIRST_USE
            pinned == presented -> TrustVerdict.MATCHES_PIN
            else -> TrustVerdict.CA_CHANGED
        }
        return Outcome.Success(ServerCheck(endpoint.origin, presented, pinned, result.serverVersion, verdict))
    }
}
