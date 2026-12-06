package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.HostLocality
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkAddresses
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess

/**
 * Whether the app may connect to [ServerOrigin] now, asked before the first byte goes out: by the session gate and by
 * the server trust probe. A blocked TCP connection on Android 17 does not fail fast, it times out (the platform's
 * documentation), so finding out by connecting would cost the user the whole connect timeout and still say "timeout".
 *
 * Loopback is never gated, so the OIDC redirect to the app's own loopback listener needs nothing, and with the
 * permission granted or on a platform without the gate this is one cheap read. Every other host goes to the platform
 * ([LocalNetworkAccess.isOnLocalNetwork]): it applies [LocalNetworkAddresses] to literals and to the addresses a name
 * resolves to (`k3s.home.arpa` at `192.168.10.100` is just as blocked), and it knows what the text cannot: Android
 * gates the broadcast interfaces only, so a LAN address that a VPN carries (a WireGuard or Tailscale subnet route) is
 * not local network.
 */
@Inject
class CheckLocalNetwork(private val access: LocalNetworkAccess) {
    /** Null when the connection may go ahead, else the failure that asks for access. */
    suspend operator fun invoke(origin: ServerOrigin): KubeFailure.LocalNetworkDenied? {
        val permission = access.permission()
        if (!permission.blocksLocalNetwork) return null
        if (LocalNetworkAddresses.classify(origin.host) == HostLocality.LOOPBACK) return null
        return if (access.isOnLocalNetwork(origin.host)) KubeFailure.LocalNetworkDenied(origin, permission) else null
    }
}

/**
 * A connection that failed with "unreachable" or "timeout" although [CheckLocalNetwork] let it go ahead, checked once
 * more: the name may have failed to resolve during the check and resolved to a LAN address for the connection, and a
 * blocked TCP connection on Android 17 looks exactly like a timeout. Every other failure passes unchanged.
 */
suspend fun Outcome.Failure.explainedBy(check: CheckLocalNetwork, origin: ServerOrigin): Outcome.Failure {
    if (!failure.isConnectivity) return this
    return check(origin)?.let { Outcome.Failure(it) } ?: this
}
