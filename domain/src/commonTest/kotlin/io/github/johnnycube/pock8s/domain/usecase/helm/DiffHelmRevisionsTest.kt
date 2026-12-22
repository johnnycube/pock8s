package io.github.johnnycube.pock8s.domain.usecase.helm

import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmReleaseRead
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeHelmDecoder
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Two revisions of a release side by side (M7-5): both read sealed, their tokens read alike, a withheld or unreadable side
 * compares nothing, and the diff handed out is bounded.
 */
class DiffHelmRevisionsTest {
    private val time = TestTime()
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val clusters = FakeClusterRepository(listOf(lab))
    private val authority = TestWriteAuthority(time, FakeReauthProofVerifier(), FakeSha256, clusters)
    private val sessions = FakeClusterSessions(time)
    private val decoder = FakeHelmDecoder()
    private val diff = DiffHelmRevisions(ReadHelmRelease(sessions, decoder, authority.sealManifest(sessions)))
    private var nonce = 0

    /** Two revisions with these manifests; every seal gets a nonce of its own, as the real seal does. */
    private fun revisions(one: String, two: String) {
        val storage = sessions.session(lab.id).helm
        decoder.decoding = { bytes ->
            val revision = bytes!!.single().toInt()
            HelmDecoding.Decoded(HelmFixtures.decoded("web", revision, manifest = if (revision == 1) one else two))
        }
        storage.store(HelmFixtures.entry("web", 1), byteArrayOf(1))
        storage.store(HelmFixtures.entry("web", 2), byteArrayOf(2))
        sessions.session(lab.id).manifests.sealing = { text, factory ->
            val values = Regex("password: (\\S+)").findAll(text).map { it.groupValues[1] }.toList()
            val own = (++nonce).toString(16).padStart(32, '0')
            var sealed = text
            values.forEachIndexed { index, value -> sealed = sealed.replace("password: $value", "password: ⟪masked:$own:$index⟫") }
            val seal = values.takeIf { it.isNotEmpty() }
                ?.let { found ->
                    factory.sealed(own, found.map { SealFactory.Value(ObjectPath.of("data", "password"), it, quoted = false) })
                }
            ManifestSealing.Sealed(sealed, seal)
        }
    }

    @Test
    fun theSealedManifestsAreComparedWithTheirTokensAlike() = runTest {
        revisions(
            // The Secret's line is within the three lines of context around the change, so it is shown.
            "kind: Secret\ndata:\n  password: OLD\n---\ndata:\n  replicas: 1\n",
            "kind: Secret\ndata:\n  password: NEW\n---\ndata:\n  replicas: 2\n",
        )
        val shown = assertIs<HelmRevisionDiff.Shown>(diff(lab.id, "team-a", "web", 1, 2))
        val changed = shown.lines.filter { it is DiffLine.Removed || it is DiffLine.Added }
        assertEquals(listOf(DiffLine.Removed(5, "  replicas: 1"), DiffLine.Added(5, "  replicas: 2")), changed)
        assertTrue(shown.lines.none { "OLD" in it.toString() || "NEW" in it.toString() }, "no value of a Secret in either side")
        assertTrue(shown.lines.any { DiffHelmRevisions.ALIKE in it.toString() }, "the sealed value reads the same on both sides")
        assertEquals(1, shown.sealedValues)
        assertEquals(0, shown.truncated)
    }

    @Test
    fun aWithheldOrUnreadableSideComparesNothing() = runTest {
        revisions("a: 1\n", "a: 2\n")
        sessions.session(lab.id).manifests.sealing =
            { _, _ -> ManifestSealing.Refused(ManifestProblem(ManifestProblem.Kind.TOO_MANY_DOCUMENTS)) }
        assertEquals(HelmRevisionDiff.Withheld(1, ManifestProblem.Kind.TOO_MANY_DOCUMENTS), diff(lab.id, "team-a", "web", 1, 2))
        decoder.decoding = { HelmDecoding.Refused(HelmRefusal.BAD_GZIP) }
        sessions.session(lab.id).helm.store(HelmFixtures.entry("web", 1))
        val notRead = assertIs<HelmRevisionDiff.NotRead>(diff(lab.id, "team-a", "web", 1, 2))
        assertEquals(HelmReleaseRead.Refused(HelmRefusal.BAD_GZIP), notRead.read)
    }

    @Test
    fun theDiffHandedOutIsBounded() = runTest {
        val old = (0 until 8_000).joinToString("\n") { "old$it: x" }
        val new = (0 until 8_000).joinToString("\n") { "new$it: x" }
        revisions(old, new)
        val shown = assertIs<HelmRevisionDiff.Shown>(diff(lab.id, "team-a", "web", 1, 2))
        assertEquals(DiffHelmRevisions.MAX_LINES, shown.lines.size)
        assertEquals(16_000 - DiffHelmRevisions.MAX_LINES, shown.truncated)
    }

    @Test
    fun tokensReadAlikeAndAMarkerWithoutATokenStays() {
        val a = "x: ⟪masked:0123456789abcdef0123456789abcdef:12⟫\ny: ⟪masked:no close"
        val alike = DiffHelmRevisions.alike(a)
        assertEquals("x: ${DiffHelmRevisions.ALIKE}\ny: ⟪masked:no close", alike)
        assertFalse("0123456789abcdef" in alike)
        assertEquals("plain", DiffHelmRevisions.alike("plain"))
    }
}
