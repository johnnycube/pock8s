package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.StatusCause
import io.github.johnnycube.kubekmp.testing.FakeWriteErrors
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD
import io.github.johnnycube.pock8s.data.kube.EditFixtures.PASSWORD_PLAIN
import io.github.johnnycube.pock8s.data.kube.EditFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRETS_RESOURCE
import io.github.johnnycube.pock8s.data.kube.EditFixtures.SECRET_REF
import io.github.johnnycube.pock8s.data.kube.EditFixtures.USER
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The read gateway and the write channel mask with one key and take a fingerprint of the same thing (M4-1 design 3.5
 * and 3.6): a Secret opened for an edit, then sent as an update through a session's write port, comes back with every
 * masked value at the same path with the same fingerprint, so the diff can say "unchanged" without holding a value. And
 * the channel refuses a body that still holds the gateway's own tokens (S7), whatever reached it. What the server says
 * about a Secret reaches the domain without its values (review M1).
 */
class EditAnswerFingerprintsTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    private class Sent(val rig: Rig, val base: EditBase, val authority: TestWriteAuthority)

    private suspend fun opened(): Sent {
        val rig = Rig().apply {
            client.server = lab.endpoint.server.url
            client.put(SECRETS_RESOURCE, EditFixtures.secret())
        }
        return Sent(rig, rig.open(SECRET_REF), TestWriteAuthority(clusters = FakeClusterRepository(listOf(lab))))
    }

    private suspend fun Sent.send(body: String, dryRun: Boolean = true): WriteResult {
        val writes = writeChannel(
            lab.id,
            ClientHolder { rig.client },
            authority.guard,
            FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)),
            fingerprints = rig.masking.fingerprints,
        ).writes
        val request = ActionRequest(ActionVerb.UPDATE, GroupKind.SECRET, "team-a", listOf("db"), body = body)
        return writes.send(authority.ticket(lab.id, request, dryRun))
    }

    @Test
    fun theChannelsAnswerCarriesTheFingerprintsTheEditWasOpenedWith() = runTest {
        val sent = opened()
        val body = sent.rig.ready(sent.base, sent.base.text.replace("team: payments", "team: billing")).body
        for (dryRun in listOf(true, false)) {
            val answer = answer(sent.send(body.withVersionOf(sent), dryRun))
            val opened = EditTexts.maskedValues(sent.base.content)
            assertEquals(3, opened.size, "both values and the last-applied copy")
            assertEquals(opened, EditTexts.maskedValues(answer.content), "the same paths, lengths and fingerprints")
            assertEquals(
                sent.rig.masking.fingerprints.of(PASSWORD),
                (answer.content.at("data", "password") as FieldNode.Masked).fingerprint,
            )
            assertNotEquals(
                (answer.content.at("data", "password") as FieldNode.Masked).fingerprint,
                (answer.content.at("data", "user") as FieldNode.Masked).fingerprint,
            )
            assertEquals(FieldNode.Text("billing"), answer.content.at("metadata", "labels", "team"))
        }
        // No drift between the two maskings: the send's answer is the gateway's masking of what the server now holds.
        val answer = answer(sent.send(body.withVersionOf(sent), dryRun = false))
        val stored = sent.rig.client.objects(SECRETS_RESOURCE).single()
        assertEquals(EditTexts.masked(GroupKind.SECRET, stored.raw, sent.rig.masking.fingerprints), answer.content)
    }

    /**
     * An admission policy may quote a Secret's values in its words (M4-1 review M1): in a warning, in a 422's causes or
     * in the message of any other refusal. None of them reaches the domain with a value in it, in any form, through the
     * gateway's own mapping of the refusals the channel leaves to it; a refusal shows none of the server's free text, since
     * it may quote a value only the stored Secret holds (M4-8 A3 review); and no failure prints a cause's message.
     */
    @Test
    fun aSecretsValuesNeverComeBackInTheServersWords() = runTest {
        val sent = opened()
        val body = sent.rig.ready(sent.base, sent.base.text.replace("team: payments", "team: billing")).body
        val echo = "password $PASSWORD is $PASSWORD_PLAIN, user $USER is admin"
        val values = listOf(PASSWORD, PASSWORD_PLAIN, USER, "admin")
        fun assertHidden(text: String?, what: String) {
            assertTrue(text != null && values.none { it in text } && HIDDEN in text, "$what: $text")
        }

        sent.rig.client.warnings(Verb.UPDATE, listOf("policy says: $echo"))
        val answer = answer(sent.send(body.withVersionOf(sent)))
        // A warning over a Secret that exists is hidden whole (M4-8 A6): it may quote a value only the stored object holds.
        val warning = answer.warnings.single()
        assertTrue(values.none { it in warning } && "policy says" !in warning, "a warning: $warning")
        sent.rig.client.warnings(Verb.UPDATE, emptyList())

        sent.rig.client.failNext(
            Verb.UPDATE,
            FakeWriteErrors.invalid("Secret", "db", listOf(StatusCause("FieldValueForbidden", "denied: $echo", "data.password"))),
        )
        val invalid = assertIs<KubeFailure.Invalid>(assertIs<WriteResult.Failed>(sent.send(body.withVersionOf(sent))).failure)
        assertEquals(listOf(InvalidCause("data.password", "FieldValueForbidden", HIDDEN_MESSAGE)), invalid.causes)
        assertTrue(values.none { it in invalid.toString() } && "denied" !in invalid.toString(), "no message in toString")

        val denied = KubeException.Api(KubeStatus(code = 400, status = "Failure", reason = "BadRequest", message = "denied: $echo"))
        sent.rig.client.failNext(Verb.UPDATE, denied)
        val server = assertIs<KubeFailure.Server>(assertIs<WriteResult.Failed>(sent.send(body.withVersionOf(sent))).failure)
        assertEquals(KubeFailure.Server(400, HIDDEN_MESSAGE), server)
    }

    @Test
    fun aValueTheServerChangedHasAnotherFingerprint() = runTest {
        val sent = opened()
        // Someone else's write of a new password since the opening; the user's edit is then based on it.
        sent.rig.client.put(SECRETS_RESOURCE, EditFixtures.secret(resourceVersion = "42", password = "bmV3cGFzcw=="))
        val rebased = sent.rig.open(SECRET_REF)
        val body = sent.rig.ready(rebased, rebased.text).body
        val answer = answer(sent.send(body))
        val before = sent.base.content.at("data", "password") as FieldNode.Masked
        val after = answer.content.at("data", "password") as FieldNode.Masked
        assertNotEquals(before.fingerprint, after.fingerprint)
        assertEquals((rebased.content.at("data", "password") as FieldNode.Masked).fingerprint, after.fingerprint)
    }

    /** The opening's text as JSON, tokens and all, never goes out: the channel finds the gateway's marker in it. */
    @Test
    fun aBodyWithTheGatewaysTokensIsRefused() = runTest {
        val sent = opened()
        val withTokens = KubeYaml.decode(sent.base.text, EditTexts.LIMITS).toString()
        assertTrue(EditTexts.MARKER in withTokens)
        assertEquals(WriteResult.TicketRefused, sent.send(withTokens))
        assertEquals(WriteResult.TicketRefused, sent.send(withTokens, dryRun = false))
    }

    /** [this] body with the `resourceVersion` the fake holds now: a real update before moves it on. */
    private fun String.withVersionOf(sent: Sent): String {
        val now = sent.rig.client.objects(SECRETS_RESOURCE).single().resourceVersion
        return replace(Regex(""""resourceVersion":"[^"]*""""), """"resourceVersion":"$now"""")
    }

    private fun answer(result: WriteResult): WriteAnswer = checkNotNull(assertIs<WriteResult.Accepted>(result).answer)

    private companion object {
        /** The channel's marker (`SecretValues.HIDDEN` in `data-kube-writes`, internal there). */
        const val HIDDEN = "⟪secret value hidden⟫"

        /** The channel's words for a refusal's free text (`SecretValues.HIDDEN_MESSAGE`). */
        const val HIDDEN_MESSAGE = "(message hidden: it may quote the Secret's stored values)"
    }
}
