package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.SecretValuePort

/**
 * The gateway's [SecretValuePort] for use case and screen tests (M4-12): it checks a grant as the gateway does, without
 * the network. [reveals] is the authority whose grants it takes (the app's graph gives the gateway its one); null takes
 * any authority's, and with it only its own factory's values are made. [values] are the Secret's values as stored, by
 * path, and [uid] its uid; [result] overrides the answer. [reads] records each read the checks let through, as the
 * gateway's GET would be sent, and [duringRead] runs then, before the answer: a test locks the app there.
 */
class FakeSecretValuePort(private val cluster: ClusterId) : SecretValuePort {
    var reveals: SecretReveals? = null
    var uid: String = "uid-secret"
    val values: MutableMap<ObjectPath, String> = mutableMapOf()
    var result: SecretValueRead? = null
    val reads: MutableList<ObjectPath> = mutableListOf()
    var duringRead: (suspend () -> Unit)? = null

    override suspend fun read(grant: RevealGrant, path: ObjectPath, factory: RevealFactory): SecretValueRead {
        if (reveals?.let(grant::grantedBy) == false) return SecretValueRead.Refused
        if (reveals?.owns(factory) == false) return SecretValueRead.Refused
        if (!grant.holds()) return SecretValueRead.Ended
        if (grant.cluster != cluster) return SecretValueRead.Refused
        reads += path
        duringRead?.invoke()
        result?.let { return it }
        if (grant.uid != uid) return SecretValueRead.Replaced
        val stored = values[path] ?: return SecretValueRead.Missing
        val value = factory.value(grant, path, stored, fingerprint = "fp:$stored") ?: return SecretValueRead.NotCovered
        return SecretValueRead.Shown(value)
    }
}
