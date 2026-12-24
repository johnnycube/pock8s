package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.SealedOwner
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.SecretTexts
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A manifest's Secret values sealed at entry (M4-8 design 6.1 and 6.3, step A6): the domain takes only a seal of its own
 * authority whose tokens stand once each in the text, drops it at the lock and never after a trip to the background,
 * reads it only where each token was sealed, prepares nothing after the lock, and shows a value only under a fresh
 * verification for this manifest's Secret and this import.
 */
class SealedManifestTest {
    private val harness = ManifestHarness()
    private val authority = harness.authority
    private val seal = authority.sealManifest(harness.sessions)
    private val db = ObjectRef(GroupKind.SECRET, "team-a", "db")
    private val log = FakeSecurityLog()
    private val revealSealed = authority.revealSealedValue(log, harness.time)

    private fun sealed(nonce: String = NONCE, factory: SealFactory = authority.seals): SealedValues = factory.sealed(
        nonce,
        listOf(SealFactory.Value(PASSWORD, PASSWORD_VALUE, quoted = true), SealFactory.Value(TOKEN, TOKEN_VALUE, quoted = true)),
    )

    private fun sealedText(nonce: String = NONCE) = TEXT.replace(PASSWORD_VALUE, token(nonce, 0)).replace(TOKEN_VALUE, token(nonce, 1))

    /** Reads [text] with [sealed] through the fake gateway, which hands back one Secret document carrying both tokens. */
    private suspend fun read(
        sealed: SealedValues?,
        entries: List<SealedEntry> = ENTRIES,
        text: String = sealedText(),
    ): Outcome<ManifestReading> {
        harness.manifests().reading = { t, ns ->
            val document = authority.edits.manifestDocument(t, ns, 0, 1..8, "v1", db, false, sealed = sealed, sealedValues = entries)
            Outcome.Success(authority.edits.manifestReading(t, ns, listOf(document)))
        }
        return harness.read(harness.lab.id, text, "team-a", sealed)
    }

    private suspend fun document(sealed: SealedValues): ManifestDocument =
        assertIs<Outcome.Success<ManifestReading>>(read(sealed)).value.documents.single()

    /**
     * The rule that a text may hold a Secret (A6 re-review, item 3): the word `secret` in any case with nothing of a longer
     * word beside it, or a backslash. A Deployment's `secretKeyRef`, an Ingress's `secretName`, a Pod's `imagePullSecrets`
     * and a name like `db-secret` do not hold it; the gateway's test shows that every kind it takes as a Secret does.
     */
    @Test
    fun aTextMayHoldASecretOnlyWhereTheWordStandsAloneOrABackslashDoes() {
        for (text in listOf(
            "kind: Secret", "kind: SECRET\n", "kind: \"Secret\"", "kind: 'secret'", "{kind: Secret}", "[Secret]", "{\"kind\":Secret}",
            "kind: !!str Secret", "kind: &k Secret", "kind: |-\n  Secret\n", "kind: Secret # a comment", "kind: ſecret", "kind:\tSecret",
            "Secret", " sEcReT ", "kind: Secret,", "kind: Secret:", "kind: Secret#", "kind: (Secret)", "kind: Secret\u00A0",
            "kind: Secret\u200B",
            "name: db\\x2d", "a: \"\\x53ecret\"",
        )) {
            assertTrue(SecretTexts.mayHold(text), text)
        }
        for (text in listOf(
            "secretKeyRef: {name: db, key: password}", "secretName: tls", "imagePullSecrets:\n- name: reg", "name: db-secret",
            "name: secret-db", "name: my_secret", "name: secret.yaml", "path: /etc/secret/", "path: secret/x", "kind: Secrets",
            "kind: Secret1",
            "kind: 2Secret", "kind: SecretList", "kind: Secrett", "image: nginx", "kind: Ѕecret", "kind: Ｓecret", "",
        )) {
            assertFalse(SecretTexts.mayHold(text), text)
        }
    }

    @Test
    fun aSealOfThisAuthorityWhoseTokensStandOnceEachIsTaken() = runTest {
        val values = sealed()
        harness.manifests().sealing = { _, _ -> ManifestSealing.Sealed(sealedText(), values) }
        val sealing = assertIs<ManifestSealing.Sealed>(assertIs<Outcome.Success<ManifestSealing>>(seal(harness.lab.id, TEXT)).value)
        assertSame(values, sealing.sealed)
        assertFalse(PASSWORD_VALUE in sealing.text || TOKEN_VALUE in sealing.text)
        // The handle tells places and sizes in bytes, as a mask does, never a value.
        assertEquals(PASSWORD, values.pathOf(0))
        assertEquals("supersecret".length, values.lengthOf(0))
        listOf(values.toString(), sealing.toString()).forEach { said ->
            assertFalse(PASSWORD_VALUE in said || TOKEN_VALUE in said, said)
        }
        // A text without a Secret comes back as it came.
        harness.manifests().sealing = { text, _ -> ManifestSealing.Sealed(text, null) }
        assertIs<Outcome.Success<ManifestSealing>>(seal(harness.lab.id, ManifestHarness.TEXT))
    }

    @Test
    fun aSealTheDomainCannotVouchForIsRefusedAndDropped() = runTest {
        val other = TestWriteAuthority(harness.time, harness.verifier, clusters = harness.clusters)
        val cases = mapOf<String, () -> ManifestSealing>(
            "another authority's seal" to { ManifestSealing.Sealed(sealedText(), sealed(factory = other.seals)) },
            "a token missing" to { ManifestSealing.Sealed(TEXT.replace(PASSWORD_VALUE, token(NONCE, 0)), sealed()) },
            "a token twice" to { ManifestSealing.Sealed(sealedText() + "# ${token(NONCE, 1)}\n", sealed()) },
            "a token beyond the seal" to { ManifestSealing.Sealed(sealedText() + "# ${token(NONCE, 2)}\n", sealed()) },
            "a nonce that is no nonce" to { ManifestSealing.Sealed(sealedText("nonce"), sealed("nonce")) },
            "nothing sealed, yet the text changed" to { ManifestSealing.Sealed(TEXT.replace(PASSWORD_VALUE, "x"), null) },
        )
        for ((case, sealing) in cases) {
            var made: SealedValues? = null
            harness.manifests().sealing = { _, _ -> sealing().also { made = (it as ManifestSealing.Sealed).sealed } }
            assertIs<Outcome.Failure>(seal(harness.lab.id, TEXT), case)
            made?.let { assertFalse(it.holds(), "$case: dropped") }
        }
        // A nonce already in the text that came in is no fresh one: a pasted token would pass for this import's.
        val stale = sealedText()
        harness.manifests().sealing = { _, _ -> ManifestSealing.Sealed(stale, sealed()) }
        assertIs<Outcome.Failure>(seal(harness.lab.id, stale))
    }

    @Test
    fun theLockDropsTheSealAndTheBackgroundKeepsIt() = runTest {
        val values = sealed()
        authority.window.closeAll()
        assertTrue(values.holds(), "the background keeps the seal")
        assertEquals(PASSWORD_VALUE, authority.edits.unseal(values, 0)?.text)
        authority.window.locked()
        assertFalse(values.holds())
        assertNull(authority.edits.unseal(values, 0), "nothing after the lock")
        assertNull(authority.edits.unseal(values, 1))
        // The handle keeps its places for the screen's message, never a value.
        assertEquals(PASSWORD, values.pathOf(0))
    }

    @Test
    fun aDroppedSealGivesNothingAnymore() {
        val values = sealed()
        values.drop()
        values.drop()
        assertFalse(values.holds())
        assertNull(authority.edits.unseal(values, 0))
        assertNull(authority.edits.unseal(sealed(), 7), "no such token")
    }

    @Test
    fun aReadingTakesEachTokenOnlyWhereItWasSealedOfThisSeal() = runTest {
        val values = sealed()
        val document = document(values)
        assertSame(values, document.sealed)
        assertEquals(ENTRIES, document.sealedValues)
        assertSame(values, harness.manifests().readSeals.last(), "the gateway reads with the screen's seal")
        val other = sealed(OTHER_NONCE)
        val wrong = mapOf(
            "another seal" to suspend { readWith(documentSeal = other, screenSeal = values) },
            "a token at another place" to suspend { read(values, listOf(SealedEntry(0, TOKEN), SealedEntry(1, PASSWORD))) },
            "a token twice" to suspend { read(values, listOf(SealedEntry(0, PASSWORD), SealedEntry(0, PASSWORD))) },
            "a token beyond the seal" to suspend { read(values, listOf(SealedEntry(5, PASSWORD))) },
            "tokens without the screen's seal" to suspend { readWith(documentSeal = values, screenSeal = null) },
        )
        for ((case, reading) in wrong) assertIs<Outcome.Failure>(reading(), case)
    }

    private suspend fun readWith(documentSeal: SealedValues, screenSeal: SealedValues?): Outcome<ManifestReading> {
        harness.manifests().reading = { t, ns ->
            val document = authority.edits.manifestDocument(t, ns, 0, 1..8, "v1", db, false, sealed = documentSeal, sealedValues = ENTRIES)
            Outcome.Success(authority.edits.manifestReading(t, ns, listOf(document)))
        }
        return harness.read(harness.lab.id, sealedText(), "team-a", screenSeal)
    }

    @Test
    fun aDocumentWhoseValuesTheLockDroppedIsNotPrepared() = runTest {
        val values = sealed()
        val document = document(values)
        assertTrue(document.ready)
        authority.window.locked()
        assertFalse(document.ready)
        val refused = assertIs<ManifestPreparation.Invalid>(harness.prepare(harness.lab.id, document))
        assertEquals(listOf(ManifestProblem.Kind.SEALED_VALUES_DROPPED), refused.problems.map { it.kind })
        assertTrue(harness.manifests().prepares.isEmpty(), "nothing asked of the gateway")
    }

    /** A6 review, item 14: a seal of another authority is refused before the gateway reads or prepares with it. */
    @Test
    fun aSealOfAnotherAuthorityIsNeitherReadWithNorPrepared() = runTest {
        val other = TestWriteAuthority(harness.time, harness.verifier, clusters = harness.clusters)
        val foreign = sealed(factory = other.seals)
        val reads = harness.manifests().readSeals.size
        assertIs<Outcome.Failure>(read(foreign))
        assertEquals(reads, harness.manifests().readSeals.size, "the gateway never saw it")
        val forged = authority.edits.manifestDocument(
            sealedText(), "team-a", 0, 1..8, "v1", db, false, sealed = foreign, sealedValues = ENTRIES,
        )
        assertIs<ManifestPreparation.Failed>(harness.prepare(harness.lab.id, forged))
        assertTrue(harness.manifests().prepares.isEmpty())
    }

    /** A6 review, item 7: a token goes back only into the Secret it was sealed in, by name and namespace as written. */
    @Test
    fun aTokenOfAnotherSecretIsRefused() = runTest {
        fun owned(name: String, namespace: String?) = authority.seals.sealed(
            NONCE,
            listOf(
                SealFactory.Value(PASSWORD, PASSWORD_VALUE, quoted = true, owner = SealedOwner("secret", namespace, name)),
                SealFactory.Value(TOKEN, TOKEN_VALUE, quoted = true, owner = SealedOwner("secret", namespace, name)),
            ),
        )
        assertIs<Outcome.Success<ManifestReading>>(read(owned("db", null)))
        assertIs<Outcome.Success<ManifestReading>>(read(owned("db", "team-a")))
        assertIs<Outcome.Failure>(read(owned("other", null)), "another Secret's tokens")
        assertIs<Outcome.Failure>(read(owned("db", "team-b")), "the same name in another namespace")
    }

    /** A6 review, item 5: a paste into the editor extends the screen's seal under its nonce, its tokens left as they stood. */
    @Test
    fun aPasteIntoTheEditorExtendsTheScreensSealAndNothingElse() = runTest {
        val base = sealed()
        val withPaste = sealedText() + "  extra: ${token(NONCE, 2)}\n"
        val added = SealFactory.Value(ObjectPath.of("stringData", "extra"), "FAKE-extra", quoted = true)
        harness.manifests().sealingInEditor =
            { _, factory, screens -> ManifestSealing.Sealed(withPaste, factory.extended(checkNotNull(screens), listOf(added))) }
        val pasted = sealedText() + "  extra: FAKE-extra\n"
        val sealing =
            assertIs<ManifestSealing.Sealed>(assertIs<Outcome.Success<ManifestSealing>>(seal.inEditor(harness.lab.id, pasted, base)).value)
        val extended = checkNotNull(sealing.sealed)
        assertEquals(NONCE, extended.nonce)
        assertEquals(3, extended.size)
        assertTrue(base.holds(), "the screen drops the old seal once it takes the new text")
        // What the domain refuses: a new nonce, a token of the base moved or dropped, the base's own handle, a dropped base.
        val wrong = mapOf<String, (SealFactory, SealedValues) -> ManifestSealing>(
            "a fresh nonce" to { f, _ -> ManifestSealing.Sealed(withPaste, f.sealed(OTHER_NONCE, listOf(added))) },
            "a base token gone" to { f, b ->
                ManifestSealing.Sealed(withPaste.replace(token(NONCE, 0), "x"), f.extended(b, listOf(added)))
            },
            "the new token twice" to { f, b -> ManifestSealing.Sealed("$withPaste# ${token(NONCE, 2)}\n", f.extended(b, listOf(added))) },
            "the base handed back" to { _, b -> ManifestSealing.Sealed(withPaste, b) },
        )
        for ((case, sealing2) in wrong) {
            harness.manifests().sealingInEditor = { _, factory, screens -> sealing2(factory, checkNotNull(screens)) }
            assertIs<Outcome.Failure>(seal.inEditor(harness.lab.id, pasted, base), case)
        }
        base.drop()
        val dropped =
            assertIs<ManifestSealing.Refused>(assertIs<Outcome.Success<ManifestSealing>>(seal.inEditor(harness.lab.id, pasted, base)).value)
        assertEquals(ManifestProblem.Kind.SEALED_VALUES_DROPPED, dropped.problem.kind)
    }

    private suspend fun sealedGrant(document: ManifestDocument, values: SealedValues = document.sealed!!): RevealGrant {
        val proof = harness.verifier.issue(ReauthPurpose.RevealSecretValues(harness.lab.id, db, SecretReveals.sealedUid(values)))
        return assertIs<RevealOpening.Opened>(authority.openSealedReveal(document, proof)).grant
    }

    @Test
    fun aSealedValueIsShownByItsOwnTapAfterAFreshVerificationAndLoggedOnce() = runTest {
        val document = document(sealed())
        val grant = sealedGrant(document)
        assertTrue(grant.ofManifest)
        val password = assertIs<SecretValueRead.Shown>(revealSealed(grant, PASSWORD)).value
        assertEquals(PASSWORD_VALUE, password.text())
        assertEquals("supersecret", password.utf8())
        assertEquals(TOKEN_VALUE, assertIs<SecretValueRead.Shown>(revealSealed(grant, TOKEN)).value.utf8())
        val line = log.events.single()
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, line.kind)
        assertEquals("team-a/db (from a manifest)", line.detail, "marked as a manifest's Secret, not the cluster's")
        assertTrue(harness.sessions.session(harness.lab.id).secretValues.reads.isEmpty(), "nothing read from the cluster")
        // Hide all ends it; a lock drops the seal too.
        grant.end()
        assertNull(password.text())
        assertIs<SecretValueRead.Ended>(revealSealed(grant, PASSWORD))
    }

    @Test
    fun noRevealWithoutAProofForThisSecretAndThisImport() = runTest {
        val values = sealed()
        val document = document(values)
        val proofs = mapOf(
            "a Secret's on the cluster" to ReauthPurpose.RevealSecretValues(harness.lab.id, db, "uid-db"),
            "another import's" to ReauthPurpose.RevealSecretValues(harness.lab.id, db, SecretReveals.SEALED_UID + OTHER_NONCE),
            "another Secret's" to
                ReauthPurpose.RevealSecretValues(
                    harness.lab.id,
                    ObjectRef(GroupKind.SECRET, "team-a", "web"),
                    SecretReveals.sealedUid(values),
                ),
            "a write window's" to ReauthPurpose.OpenWriteWindow(harness.lab.id),
        )
        for ((case, purpose) in proofs) {
            assertEquals(RevealOpening.ProofRejected, authority.openSealedReveal(document, harness.verifier.issue(purpose)), case)
        }
        // A proof for a sealed uid opens no reveal of a Secret on the cluster.
        val sealedProof = harness.verifier.issue(ReauthPurpose.RevealSecretValues(harness.lab.id, db, SecretReveals.sealedUid(values)))
        assertEquals(RevealOpening.NotASecret, authority.openSecretReveal(harness.lab.id, db, SecretReveals.sealedUid(values), sealedProof))
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun aGrantOfOneKindShowsNothingOfTheOther() = runTest {
        val document = document(sealed())
        val grant = sealedGrant(document)
        val cluster = authority.revealSecretValue(harness.sessions, log, harness.time)
        assertEquals(SecretValueRead.Refused, cluster(grant, PASSWORD), "the cluster read refuses a manifest's grant")
        // And a grant of another manifest's seal shows nothing of this one: each grant carries its own seal.
        val other = document(sealed(OTHER_NONCE))
        val otherGrant = sealedGrant(other)
        assertEquals(OTHER_NONCE, other.sealed!!.nonce)
        assertFalse(otherGrant.uid == grant.uid)
        // Another authority's grant shows nothing here.
        val second = TestWriteAuthority(harness.time, harness.verifier, clusters = harness.clusters)
        val foreign = second.revealSealedValue(log, harness.time)
        assertEquals(SecretValueRead.Refused, foreign(grant, PASSWORD))
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun theLockEndsASealedRevealAndDropsItsValues() = runTest {
        val values = sealed()
        val document = document(values)
        val grant = sealedGrant(document)
        val password = assertIs<SecretValueRead.Shown>(revealSealed(grant, PASSWORD)).value
        authority.window.locked()
        assertFalse(grant.holds())
        assertNull(password.text())
        assertFalse(values.holds())
        assertIs<SecretValueRead.Ended>(revealSealed(grant, TOKEN))
        // No reveal opens on a dropped seal.
        val proof = harness.verifier.issue(ReauthPurpose.RevealSecretValues(harness.lab.id, db, SecretReveals.sealedUid(values)))
        assertEquals(RevealOpening.Interrupted, authority.openSealedReveal(document, proof))
    }

    @Test
    fun theLastAppliedCopyIsSealedButNeverRevealed() = runTest {
        val values = authority.seals.sealed(NONCE, listOf(SealFactory.Value(LAST_APPLIED, "{}", quoted = true)))
        val document = assertIs<Outcome.Success<ManifestReading>>(
            read(values, listOf(SealedEntry(0, LAST_APPLIED)), TEXT.replace(PASSWORD_VALUE, token(NONCE, 0)).replace(TOKEN_VALUE, "x")),
        ).value.documents.single()
        val proof = harness.verifier.issue(ReauthPurpose.RevealSecretValues(harness.lab.id, db, SecretReveals.sealedUid(values)))
        assertEquals(RevealOpening.NotASecret, authority.openSealedReveal(document, proof))
    }

    private companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"
        const val OTHER_NONCE = "fedcba9876543210fedcba9876543210"
        const val PASSWORD_VALUE = "c3VwZXJzZWNyZXQ="
        const val TOKEN_VALUE = "FAKE-token-value"
        val PASSWORD = ObjectPath.of("data", "password")
        val TOKEN = ObjectPath.of("stringData", "token")
        val LAST_APPLIED = ObjectPath.of("metadata", "annotations", "kubectl.kubernetes.io/last-applied-configuration")
        val ENTRIES = listOf(SealedEntry(0, PASSWORD), SealedEntry(1, TOKEN))
        val TEXT = """
            |apiVersion: v1
            |kind: Secret
            |metadata:
            |  name: db
            |data:
            |  password: $PASSWORD_VALUE
            |stringData:
            |  token: "$TOKEN_VALUE"
            |
        """.trimMargin()

        fun token(nonce: String, number: Int) = "⟪masked:$nonce:$number⟫"
    }
}
