package io.github.johnnycube.pock8s.domain.usecase.helm

import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmChartRead
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.HelmReleaseSummary
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.HelmStoredRelease
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeHelmDecoder
import io.github.johnnycube.pock8s.domain.testing.FakeHelmStoragePort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Helm releases (M7-5): the list and the history from labels only, one release read by one GET and
 * decoded with its manifest sealed and its seal dropped, the values only through a Secret's reveal.
 */
class HelmUseCasesTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier()
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val clusters = FakeClusterRepository(listOf(lab))
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private val sessions = FakeClusterSessions(time)
    private val decoder = FakeHelmDecoder()
    private val log = FakeSecurityLog()
    private val list = ListHelmReleases(sessions)
    private val history = ReadHelmHistory(sessions)
    private val read = ReadHelmRelease(sessions, decoder, authority.sealManifest(sessions))
    private val reveal = RevealHelmValues(authority.revealSecretValue(sessions, log, time), decoder)

    private fun storage(): FakeHelmStoragePort = sessions.session(lab.id).helm

    @Test
    fun theListShowsTheNewestRevisionOfEachReleaseFromLabelsOnly() = runTest {
        storage().entries += listOf(
            HelmFixtures.entry("web", 1, status = HelmStatus.SUPERSEDED),
            HelmFixtures.entry("web", 3, status = HelmStatus.FAILED),
            HelmFixtures.entry("web", 2, status = HelmStatus.SUPERSEDED),
            HelmFixtures.entry("api", 1, namespace = "team-b"),
            HelmFixtures.entry("db", 1),
        )
        storage().unreadable = 2

        val listed = (list(lab.id, null) as Outcome.Success).value

        assertEquals(
            listOf(
                HelmReleaseSummary(HelmFixtures.entry("db", 1), 1),
                HelmReleaseSummary(HelmFixtures.entry("web", 3, status = HelmStatus.FAILED), 3),
                HelmReleaseSummary(HelmFixtures.entry("api", 1, namespace = "team-b"), 1),
            ),
            listed.releases,
        )
        assertEquals(2, listed.unreadable, "storage Secrets that make no revision are counted, not hidden")
        assertEquals(listOf<Pair<String?, String?>>(null to null), storage().lists)
        assertTrue(storage().reads.isEmpty(), "the list reads no Secret")
        assertTrue(decoder.payloads.isEmpty())
    }

    @Test
    fun theHistoryIsNewestFirstAndKeepsOnlyTheReleaseAskedFor() = runTest {
        storage().entries += listOf(HelmFixtures.entry("web", 1), HelmFixtures.entry("web", 2), HelmFixtures.entry("web", 10))
        val page = (history(lab.id, "team-a", "web") as Outcome.Success).value
        assertEquals(listOf(10, 2, 1), page.entries.map { it.revision })
        assertEquals(listOf<Pair<String?, String?>>("team-a" to "web"), storage().lists)
        assertEquals(Outcome.Failure(KubeFailure.InvalidName("Web/../x")), history(lab.id, "team-a", "Web/../x"))
    }

    /** A revision is in its Secret's name, so only a faulty or hostile server gives one twice: one entry, the rest counted. */
    @Test
    fun aRevisionGivenTwiceIsOneEntryOfTheHistory() = runTest {
        storage().entries += listOf(HelmFixtures.entry("web", 7), HelmFixtures.entry("web", 7), HelmFixtures.entry("web", 6))
        val page = (history(lab.id, "team-a", "web") as Outcome.Success).value
        assertEquals(listOf(7, 6), page.entries.map { it.revision })
        assertEquals(1, page.unreadable)
    }

    /** Review A10, item 6: the server orders by name, `v10` before `v2`, so a cut page may lack a release's newest revision. */
    @Test
    fun aCutListMarksTheReleasesWhoseSecretsMayGoOn() = runTest {
        storage().entries += listOf(HelmFixtures.entry("api", 1), HelmFixtures.entry("web", 1), HelmFixtures.entry("web", 10))
        storage().more = true
        storage().last = HelmFixtures.entry("web", 10).secret
        val cut = (list(lab.id, null) as Outcome.Success).value.releases
        assertEquals(listOf(false, true), cut.map { it.mayBeIncomplete }, "api is complete, web may have v2 and more after v10")

        storage().last = ObjectRef(GroupKind.SECRET, "team-a", "sh.helm.release.v1.webx.v1")
        assertEquals(listOf(false, false), (list(lab.id, null) as Outcome.Success).value.releases.map { it.mayBeIncomplete })

        storage().last = ObjectRef(GroupKind.SECRET, "team-b", "sh.helm.release.v1.web.v1")
        assertEquals(listOf(false, false), (list(lab.id, null) as Outcome.Success).value.releases.map { it.mayBeIncomplete })

        storage().more = false
        storage().last = null
        assertEquals(listOf(false, false), (list(lab.id, null) as Outcome.Success).value.releases.map { it.mayBeIncomplete })
    }

    /** Review A10, item 7: a namespace that is no DNS-1123 label reads nothing, wherever it comes from. */
    @Test
    fun aHostileNamespaceReadsNothing() = runTest {
        val hostile = "team-a'; rm -rf ~ #"
        assertEquals(Outcome.Failure(KubeFailure.InvalidName(hostile)), list(lab.id, hostile))
        assertEquals(Outcome.Failure(KubeFailure.InvalidName(hostile)), history(lab.id, hostile, "web"))
        assertEquals(HelmReleaseRead.Failed(KubeFailure.InvalidName(hostile)), read(lab.id, hostile, "web", 1))
        assertIs<Outcome.Failure>(list(lab.id, "a".repeat(64)))
        assertTrue(storage().lists.isEmpty() && storage().reads.isEmpty(), "nothing was asked of the cluster")
        assertTrue(HelmLimits.isNamespace("team-a") && !HelmLimits.isNamespace("-a") && !HelmLimits.isNamespace("a.b"))
        // A grant for a Secret in such a namespace is no storage Secret either.
        assertEquals(HelmValuesRead.Refused(HelmRefusal.NOT_STORAGE), reveal(grant(STORAGE_SECRET.copy(namespace = "Team_A"))))
    }

    @Test
    fun aForbiddenListAsksTheAccessCacheAgain() = runTest {
        val forbidden = KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "team-a")
        storage().failure = forbidden
        assertEquals(Outcome.Failure(forbidden), list(lab.id, "team-a"))
        assertEquals(Outcome.Failure(forbidden), history(lab.id, "team-a", "web"))
        assertEquals(HelmReleaseRead.Failed(forbidden), read(lab.id, "team-a", "web", 1))
        sessions.failures[lab.id] = KubeFailure.Unreachable()
        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), list(lab.id, null))
    }

    @Test
    fun aReleaseIsOneGetDecodedWithItsManifestSealedAndTheSealDropped() = runTest {
        val entry = HelmFixtures.entry("web", 2)
        val payload = storage().store(entry, byteArrayOf(7, 7, 7), uid = "uid-web-2")
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 2, manifest = MANIFEST)) }
        var dropped: SealedValues? = null
        sessions.session(lab.id).manifests.sealing = { text, factory: SealFactory ->
            val sealed = factory.sealed(NONCE, listOf(SealFactory.Value(ObjectPath.of("data", "password"), SECRET_VALUE, quoted = true)))
            dropped = sealed
            ManifestSealing.Sealed(text.replace(SECRET_VALUE, TOKEN), sealed)
        }

        val release = assertIs<HelmReleaseRead.Read>(read(lab.id, "team-a", "web", 2)).release

        assertEquals(listOf(Triple("team-a", "web", 2)), storage().reads, "one GET")
        assertContentEquals(byteArrayOf(7, 7, 7), decoder.payloads.single())
        assertNull(payload.bytes(), "the payload is wiped once decoded")
        val manifest = assertIs<HelmManifest.Sealed>(release.manifest)
        assertEquals(1, manifest.sealedValues)
        assertFalse(SECRET_VALUE in manifest.text)
        assertTrue(TOKEN in manifest.text)
        assertFalse(checkNotNull(dropped).holds(), "no sealed value of a release can be shown")
        assertEquals("uid-web-2", release.uid)
        assertTrue(release.hasValues)
        assertEquals("helm rollback 'web' 2 --namespace 'team-a'", release.rollbackCommand)
        assertTrue(release.hasNotes, "the read says only whether there are notes")
        assertFalse(SECRET_VALUE in release.toString())
    }

    @Test
    fun aManifestTheSealRefusesIsWithheldWhole() = runTest {
        storage().store(HelmFixtures.entry("web", 1))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 1, manifest = MANIFEST)) }
        val problem = ManifestProblem(ManifestProblem.Kind.SECRET_NOT_SEALABLE)
        sessions.session(lab.id).manifests.sealing = { _, _ -> ManifestSealing.Refused(problem) }
        val release = assertIs<HelmReleaseRead.Read>(read(lab.id, "team-a", "web", 1)).release
        assertEquals(HelmManifest.Withheld(ManifestProblem.Kind.SECRET_NOT_SEALABLE), release.manifest)

        // A seal whose tokens are not each once in the text is no seal: withheld as well.
        sessions.session(lab.id).manifests.sealing = { text, factory ->
            ManifestSealing.Sealed(text, factory.sealed(NONCE, listOf(SealFactory.Value(ObjectPath.of("data", "x"), "v", quoted = true))))
        }
        assertEquals(HelmManifest.Withheld(null), assertIs<HelmReleaseRead.Read>(read(lab.id, "team-a", "web", 1)).release.manifest)
    }

    /** The owner is read from the sealed text only, and a withheld manifest names none. */
    @Test
    fun theOwnerComesFromTheSealedManifestOnly() = runTest {
        storage().store(HelmFixtures.entry("web", 1))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 1, manifest = MANIFEST)) }
        decoder.owning = { HelmOwner.Flux("flux-apps", "web") }
        sessions.session(lab.id).manifests.sealing = { text, factory ->
            ManifestSealing.Sealed(
                text.replace(SECRET_VALUE, TOKEN),
                factory.sealed(NONCE, listOf(SealFactory.Value(ObjectPath.of("data", "password"), SECRET_VALUE, quoted = true))),
            )
        }
        val release = assertIs<HelmReleaseRead.Read>(read(lab.id, "team-a", "web", 1)).release
        assertEquals(HelmOwner.Flux("flux-apps", "web"), release.owner)
        assertFalse(SECRET_VALUE in decoder.ownerTexts.single(), "the owner is read from the sealed text")

        storage().store(HelmFixtures.entry("web", 1))
        sessions.session(lab.id).manifests.sealing = { _, _ -> ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.TOO_LARGE)) }
        assertNull(assertIs<HelmReleaseRead.Read>(read(lab.id, "team-a", "web", 1)).release.owner)
        assertEquals(1, decoder.ownerTexts.size, "a withheld manifest is not read for an owner")
    }

    /** The release list's row: the same GET, checks and decoding, and only the chart kept; the manifest is not sealed. */
    @Test
    fun theChartOfARevisionIsOneGetAndKeepsNothingElse() = runTest {
        val payload = storage().store(HelmFixtures.entry("web", 2), byteArrayOf(5))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 2, manifest = MANIFEST)) }
        var sealed = false
        sessions.session(lab.id).manifests.sealing = { _, _ ->
            sealed = true
            ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.TOO_LARGE))
        }

        assertEquals(HelmChartRead.Read(HelmChart("web", "0.1.0", "1.0")), read.chart(lab.id, "team-a", "web", 2))
        assertEquals(listOf(Triple("team-a", "web", 2)), storage().reads)
        assertNull(payload.bytes(), "the payload is wiped once decoded")
        assertFalse(sealed, "the manifest is dropped, not sealed")

        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("other", 2)) }
        storage().store(HelmFixtures.entry("web", 2))
        assertEquals(HelmChartRead.Refused(HelmRefusal.MISMATCH), read.chart(lab.id, "team-a", "web", 2))
        assertEquals(HelmChartRead.Failed(KubeFailure.NotFound(null)), read.chart(lab.id, "team-a", "web", 3))
        assertEquals(HelmChartRead.Failed(KubeFailure.InvalidName("Web")), read.chart(lab.id, "team-a", "Web", 1))
    }

    @Test
    fun aReleaseThatNamesAnotherIsRefused() = runTest {
        storage().store(HelmFixtures.entry("web", 1))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("other", 1)) }
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.MISMATCH), read(lab.id, "team-a", "web", 1))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 1, namespace = "team-b")) }
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.MISMATCH), read(lab.id, "team-a", "web", 1))
        decoder.decoding = { HelmDecoding.Decoded(HelmFixtures.decoded("web", 2)) }
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.MISMATCH), read(lab.id, "team-a", "web", 1))
        storage().stored["web" to 1] = HelmStoredRead.Stored(
            HelmStoredRelease(HelmFixtures.entry("web", 9), "uid", HelmPayload(byteArrayOf(1))),
        )
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.MISMATCH), read(lab.id, "team-a", "web", 1))
    }

    @Test
    fun refusalsOfTheGatewayAndTheDecoderPassThroughAndBadNamesReadNothing() = runTest {
        storage().stored["web" to 1] = HelmStoredRead.Refused(HelmRefusal.NOT_STORAGE)
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.NOT_STORAGE), read(lab.id, "team-a", "web", 1))
        val payload = storage().store(HelmFixtures.entry("web", 2))
        decoder.decoding = { HelmDecoding.Refused(HelmRefusal.INFLATED_TOO_LARGE) }
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.INFLATED_TOO_LARGE), read(lab.id, "team-a", "web", 2))
        assertNull(payload.bytes())
        val reads = storage().reads.size
        assertIs<HelmReleaseRead.Failed>(read(lab.id, "team-a", "a/../b", 1))
        assertIs<HelmReleaseRead.Failed>(read(lab.id, "team-a", "web", 0))
        assertEquals(reads, storage().reads.size)
    }

    private suspend fun grant(ref: ObjectRef = STORAGE_SECRET): RevealGrant {
        sessions.session(lab.id).secretValues.apply {
            reveals = authority.secretReveals
            uid = UID
            values[HelmLimits.RELEASE_PATH] = Base64.Default.encode(HELM_TEXT.encodeToByteArray())
        }
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(lab.id, ref, UID))
        return assertIs<RevealOpening.Opened>(authority.openSecretReveal(lab.id, ref, UID, proof)).grant
    }

    @Test
    fun theValuesAreShownOnlyUnderARevealOfTheStorageSecretAndGoWithIt() = runTest {
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES) }
        val grant = grant()

        val values = assertIs<HelmValuesRead.Shown>(reveal(grant)).values

        assertEquals(VALUES, values.text())
        assertEquals(NOTES, values.notes(), "the notes come with the values, behind the same reveal")
        assertFalse("s3cret" in values.toString())
        assertContentEquals(HELM_TEXT.encodeToByteArray(), decoder.payloads.single(), "the decoder gets Helm's text, the API's base64 off")
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, log.events.single().kind)
        assertEquals("team-a/${STORAGE_SECRET.name}", log.events.single().detail)
        assertFalse("hunter2" in values.toString())
        assertTrue(values.readUnder(grant))
        grant.end()
        assertNull(values.text(), "Hide ends the values")
        assertNull(values.notes(), "and the notes")
        assertNull(values.defaults(), "and the chart's defaults")
    }

    @Test
    fun theChartDefaultsComeBehindTheSameRevealOrAreSaidToBeTooLong() = runTest {
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES, DEFAULTS) }
        val values = assertIs<HelmValuesRead.Shown>(reveal(grant())).values
        assertEquals(DEFAULTS, values.defaults())
        assertFalse(values.defaultsTooLarge)
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES, null) }
        val long = assertIs<HelmValuesRead.Shown>(reveal(grant())).values
        assertTrue(long.defaultsTooLarge)
        assertNull(long.defaults())
        assertEquals(VALUES, long.text(), "the values are shown all the same")
    }

    @Test
    fun theValuesEndWithTheTwoMinutes() = runTest {
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES) }
        val grant = grant()
        val values = assertIs<HelmValuesRead.Shown>(reveal(grant)).values
        time.advanceBy(3.minutes)
        assertNull(values.text())
    }

    @Test
    fun aGrantForAnotherSecretOrAnotherReleaseShowsNothing() = runTest {
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES) }
        val plain = grant(ObjectRef(GroupKind.SECRET, "team-a", "db"))
        assertEquals(HelmValuesRead.Refused(HelmRefusal.NOT_STORAGE), reveal(plain))
        assertTrue(decoder.payloads.isEmpty())

        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("other", "team-a", 2, VALUES, NOTES) }
        assertEquals(HelmValuesRead.Refused(HelmRefusal.MISMATCH), reveal(grant()))
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-b", 2, VALUES, NOTES) }
        assertEquals(HelmValuesRead.Refused(HelmRefusal.MISMATCH), reveal(grant()))
        decoder.valuesDecoding = { HelmValuesDecoding.Refused(HelmRefusal.BAD_GZIP) }
        assertEquals(HelmValuesRead.Refused(HelmRefusal.BAD_GZIP), reveal(grant()))
    }

    @Test
    fun aGrantThatEndedOrAnotherAuthoritysReadsNothing() = runTest {
        decoder.valuesDecoding = { HelmValuesDecoding.Decoded("web", "team-a", 2, VALUES, NOTES) }
        val ended = grant().also { it.end() }
        assertEquals(HelmValuesRead.NotRead(SecretValueRead.Ended), reveal(ended))
        val second = TestWriteAuthority(time, verifier, FakeSha256, clusters)
        sessions.session(lab.id).secretValues.uid = UID
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(lab.id, STORAGE_SECRET, UID))
        val forged = assertIs<RevealOpening.Opened>(second.openSecretReveal(lab.id, STORAGE_SECRET, UID, proof)).grant
        assertEquals(HelmValuesRead.NotRead(SecretValueRead.Refused), reveal(forged))
        assertTrue(decoder.payloads.isEmpty())
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun storageSecretNamesParseBothWays() {
        assertEquals("sh.helm.release.v1.web.v12", HelmLimits.secretName("web", 12))
        assertEquals("web.api" to 12, HelmLimits.parseSecretName("sh.helm.release.v1.web.api.v12"))
        listOf(
            "sh.helm.release.v1.web.v0",
            "sh.helm.release.v1.web.v01",
            "sh.helm.release.v1..v1",
            "sh.helm.release.v1.Web.v1",
            "web.v1",
            "sh.helm.release.v1.web.vx",
        )
            .forEach { assertNull(HelmLimits.parseSecretName(it), it) }
        assertFalse(HelmLimits.isReleaseName("a".repeat(54)))
        assertTrue(HelmLimits.isReleaseName("a".repeat(53)))
        assertEquals(HelmStatus.PENDING_UPGRADE, HelmStatus.of("pending-upgrade"))
        assertEquals(HelmStatus.OTHER, HelmStatus.of("whatever"))
    }

    private companion object {
        const val UID = "uid-storage"
        const val NONCE = "0123456789abcdef0123456789abcdef"
        const val TOKEN = "⟪masked:$NONCE:0⟫"
        const val SECRET_VALUE = "c3VwZXJzZWNyZXQ="
        const val MANIFEST = "---\napiVersion: v1\nkind: Secret\nmetadata:\n  name: web\ndata:\n  password: $SECRET_VALUE\n"
        const val HELM_TEXT = "H4sIAAAA-not-really-gzip"
        const val NOTES = "Log in with the password s3cret."
        const val VALUES = "password: hunter2\n"
        const val DEFAULTS = "password: changeme\n"
        val STORAGE_SECRET = ObjectRef(GroupKind.SECRET, "team-a", "sh.helm.release.v1.web.v2")
    }
}
