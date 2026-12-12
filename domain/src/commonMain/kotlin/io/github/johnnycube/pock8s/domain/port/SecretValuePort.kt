package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.SecretValueRead

/**
 * The one read of a Secret's values that the gateway does not mask (backlog M4-12, M4-8 design 6.3): a session port, which
 * only `RevealSecretValue` reaches (`WriteGateArchitectureTest`). Every other read (the detail, the YAML view, the edit
 * port, the write channel's answers) keeps masking as before.
 */
interface SecretValuePort {
    /**
     * Reads the Secret [grant] names again (one GET) and returns its value at [path], made with [factory], the domain's.
     *
     * Contract: nothing is sent unless the app's reveal authority issued [grant] (by identity), it holds, it binds this
     * session's cluster, its server admits the session's server, and a reveal covers [path]; the object read must have the
     * grant's uid ([SecretValueRead.Replaced] otherwise). No part of a value goes into a failure, an exception or a log.
     */
    suspend fun read(grant: RevealGrant, path: ObjectPath, factory: RevealFactory): SecretValueRead

    /** The port of a session that cannot show values; every call fails without a request. */
    object Unavailable : SecretValuePort {
        override suspend fun read(grant: RevealGrant, path: ObjectPath, factory: RevealFactory): SecretValueRead =
            SecretValueRead.Failed(KubeFailure.Unexpected("Showing a Secret's values is not available"))
    }
}
