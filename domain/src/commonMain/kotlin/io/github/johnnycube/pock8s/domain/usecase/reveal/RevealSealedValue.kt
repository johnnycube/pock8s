package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.RevealPaths
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.time.Clock

/**
 * Shows one sealed value of a manifest's Secret (M4-8 design 6.3, step A6): the tap on one value's Show, under a grant
 * [RequestSealedReveal] opened for this document after a fresh verification. The value comes from the seal the text
 * entered with; nothing is read from the cluster. Everything else is the reveal of a Secret's value: the grant must be
 * the app's authority's and hold, one value per tap, the security log's one line per grant before the value, the same
 * ends (lock, background, Hide all, two minutes, the screen left) and the lock that drops the seal.
 *
 * Its answers are a Secret's reveal's ([SecretValueRead]), so the screen shows them with the same parts; the fingerprint
 * of a cluster's mask is none here, as there is no stored value to compare with.
 */
@Inject
class RevealSealedValue private constructor(
    private val log: SecurityLog,
    private val clock: Clock,
    private val reveals: SecretReveals,
) {
    suspend operator fun invoke(grant: RevealGrant, path: ObjectPath): SecretValueRead {
        val sealed = grant.sealed
        if (!grant.grantedBy(reveals) || sealed == null) return SecretValueRead.Refused
        if (!grant.holds()) return SecretValueRead.Ended
        if (RevealPaths.encodingAt(grant.ref.kind, path) == null) return SecretValueRead.NotCovered
        val number = grant.sealedNumbers[path] ?: return SecretValueRead.Missing
        val unsealed = sealed.value(number) ?: return SecretValueRead.Ended
        if (sealed.pathOf(number) != path) return SecretValueRead.Refused
        val value = reveals.valueFactory.value(grant, path, unsealed.text, fingerprint = "") ?: return SecretValueRead.NotCovered
        if (!grant.holds()) {
            value.wipe()
            return SecretValueRead.Ended
        }
        if (!recordReveal(grant, log, clock)) {
            value.wipe()
            return SecretValueRead.NotRecorded
        }
        if (!grant.holds()) {
            value.wipe()
            return SecretValueRead.Ended
        }
        return SecretValueRead.Shown(value)
    }

    companion object {
        /** For `domain-testing`'s `TestWriteAuthority` only: the constructor is private, as [RevealSecretValue]'s. */
        @SecondWriteAuthority
        fun forTests(log: SecurityLog, clock: Clock, reveals: SecretReveals): RevealSealedValue = RevealSealedValue(log, clock, reveals)
    }
}
