package io.github.johnnycube.pock8s.domain.usecase.helm

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.RevealedHelmValues
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.port.HelmDecoder
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue

/**
 * Shows the user's values, the notes and the chart's defaults of one revision of a release (M7-5): behind the reveal of a Secret
 * (M4-12), never without it. The grant is one for the revision's storage Secret, opened like any Secret's reveal (a fresh
 * verification for that Secret and its uid); the value `data.release` is read through [RevealSecretValue], which checks
 * the grant, reads the Secret again and writes the security log's line, and only then decoded for its values, its notes
 * and its chart's defaults, each rendered within [io.github.johnnycube.pock8s.domain.model.HelmLimits.MAX_REVEALED_CHARS].
 *
 * The values are held by the grant: they show nothing once it ends and their characters are overwritten then. The
 * Secret's own value is wiped at once. A release that is not the grant's Secret's is refused.
 */
@Inject
class RevealHelmValues(private val revealSecretValue: RevealSecretValue, private val decoder: HelmDecoder) {
    suspend operator fun invoke(grant: RevealGrant): HelmValuesRead {
        val (release, revision) = HelmLimits.parseSecretName(grant.ref.name)
            ?.takeIf { grant.ref.kind == GroupKind.SECRET && grant.ref.namespace?.let(HelmLimits::isNamespace) == true }
            ?: return HelmValuesRead.Refused(HelmRefusal.NOT_STORAGE)
        val read = revealSecretValue(grant, HelmLimits.RELEASE_PATH)
        val stored = (read as? SecretValueRead.Shown)?.value ?: return HelmValuesRead.NotRead(read)
        val bytes = stored.bytes()
        stored.wipe()
        if (bytes == null) return HelmValuesRead.NotRead(SecretValueRead.Ended)
        val payload = HelmPayload(bytes)
        val decoded = try {
            decoder.values(payload)
        } finally {
            payload.wipe()
        }
        val values = when (decoded) {
            is HelmValuesDecoding.Refused -> return HelmValuesRead.Refused(decoded.refusal)
            is HelmValuesDecoding.Decoded -> decoded
        }
        if (values.name != release || values.revision != revision || values.namespace != grant.ref.namespace) {
            return HelmValuesRead.Refused(HelmRefusal.MISMATCH)
        }
        val shown = RevealedHelmValues.of(grant, values.text, values.notes, values.defaults)
        // A lock, the background, Hide or the end of the two minutes while it was decoded: nothing shown.
        if (!grant.holds()) return HelmValuesRead.NotRead(SecretValueRead.Ended)
        return HelmValuesRead.Shown(shown)
    }
}
