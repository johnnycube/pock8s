package io.github.johnnycube.pock8s.domain.usecase.reveal

import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.RevealOpening
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecretValuePort
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Showing one value of a Secret (M4-12): only on a grant of the app's authority that holds, per value, logged once per
 * reveal without a key or a value, and gone when the reveal ends.
 */
class RevealSecretValueTest {
    private val time = TestTime()
    private val verifier = FakeReauthProofVerifier()
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val clusters = FakeClusterRepository(listOf(lab, prod))
    private val authority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    private val sessions = FakeClusterSessions(time)
    private val log = FakeSecurityLog()
    private val reveal = authority.revealSecretValue(sessions, log, time)
    private val db = ObjectRef(GroupKind.SECRET, "team-a", "db")

    private fun port(cluster: ClusterId = lab.id): FakeSecretValuePort = sessions.session(cluster).secretValues.apply {
        reveals = authority.secretReveals
        uid = UID
        values[PASSWORD_PATH] = PASSWORD
        values[USER_PATH] = USER
        values[BINARY_PATH] = BINARY
        values[LAST_APPLIED_PATH] = LAST_APPLIED
        values[NOTE_PATH] = NOTE
    }

    private suspend fun grant(cluster: ClusterId = lab.id, authority: TestWriteAuthority = this.authority): RevealGrant {
        port(cluster)
        val proof = verifier.issue(ReauthPurpose.RevealSecretValues(cluster, db, UID))
        return assertIs<RevealOpening.Opened>(authority.openSecretReveal(cluster, db, UID, proof)).grant
    }

    private suspend fun shown(grant: RevealGrant, path: ObjectPath = PASSWORD_PATH): RevealedValue =
        assertIs<SecretValueRead.Shown>(reveal(grant, path)).value

    @Test
    fun eachValueIsShownByItsOwnReadAndTheRevealIsLoggedOnceWithoutAKeyOrAValue() = runTest {
        val grant = grant()
        val password = shown(grant)
        val user = shown(grant, USER_PATH)
        assertEquals(PASSWORD, password.text())
        assertEquals("supersecret", password.utf8())
        assertEquals("admin", user.utf8())
        assertEquals(listOf(PASSWORD_PATH, USER_PATH), port().reads, "one read per value, none for the others")
        val line = log.events.single()
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, line.kind)
        assertEquals(lab.id, line.cluster)
        assertEquals("team-a/db", line.detail)
        listOf("password", "user", PASSWORD, "supersecret", USER, "admin").forEach { assertFalse(it in line.toString(), it) }
    }

    @Test
    fun theSameOnProductionWithoutAWriteWindow() = runTest {
        val grant = grant(prod.id)
        assertEquals(PASSWORD, shown(grant).text())
        assertFalse(authority.window.isOpen(prod.id))
    }

    @Test
    fun aGrantOfASecondAuthorityReadsNothing() = runTest {
        val second = TestWriteAuthority(time, verifier, FakeSha256, clusters)
        val forged = grant(authority = second)
        port().reveals = null
        assertEquals(SecretValueRead.Refused, reveal(forged, PASSWORD_PATH), "the use case refuses it before the gateway")
        assertTrue(port().reads.isEmpty(), "the gateway reads nothing for it")
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun aSessionThatDoesNotOpenReadsNothing() = runTest {
        val grant = grant()
        sessions.failures[lab.id] = KubeFailure.Unreachable()
        assertIs<SecretValueRead.Failed>(reveal(grant, PASSWORD_PATH))
        assertTrue(port(prod.id).reads.isEmpty())
        assertTrue(port(lab.id).reads.isEmpty())
    }

    @Test
    fun aValueOfAnotherObjectUnderTheSameNameIsNotShown() = runTest {
        val grant = grant()
        port().uid = "uid-of-a-new-db"
        assertEquals(SecretValueRead.Replaced, reveal(grant, PASSWORD_PATH))
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun aPathNoRevealCoversIsNotRead() = runTest {
        val grant = grant()
        val notCovered = listOf(
            ObjectPath(listOf(ObjectPath.Step.Key("type"))),
            ObjectPath(listOf(ObjectPath.Step.Key("metadata"), ObjectPath.Step.Key("annotations"), ObjectPath.Step.Key("owner"))),
            ObjectPath(listOf(ObjectPath.Step.Key("data"))),
            ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Index(0))),
            ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password"), ObjectPath.Step.Key("x"))),
            // It repeats every value: one tap would show them all (review of R1, M2).
            LAST_APPLIED_PATH,
        )
        notCovered.forEach { assertEquals(SecretValueRead.NotCovered, reveal(grant, it), "$it") }
        assertTrue(port().reads.isEmpty())
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun aLockDuringTheReadShowsAndLogsNothing() = runTest {
        val grant = grant()
        port().duringRead = { authority.window.closeAll() }
        assertEquals(SecretValueRead.Ended, reveal(grant, PASSWORD_PATH))
        assertTrue(log.events.isEmpty(), "no line for a reveal that showed nothing")
    }

    @Test
    fun aLockWhileTheLineIsWrittenShowsNothing() = runTest {
        val grant = grant()
        log.duringRecord = { authority.window.closeAll() }
        assertEquals(SecretValueRead.Ended, reveal(grant, PASSWORD_PATH))
        assertEquals(1, log.events.size, "the line is written; the value is not shown")
    }

    @Test
    fun aRevealThatEndedReadsNothing() = runTest {
        val timedOut = grant()
        time.advanceBy(2.minutes)
        assertEquals(SecretValueRead.Ended, reveal(timedOut, PASSWORD_PATH))
        val hidden = grant()
        hidden.end()
        assertEquals(SecretValueRead.Ended, reveal(hidden, PASSWORD_PATH))
        val locked = grant()
        authority.window.closeAll()
        assertEquals(SecretValueRead.Ended, reveal(locked, PASSWORD_PATH))
        assertTrue(port().reads.isEmpty())
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun noValueSurvivesTheLockTheBackgroundHideOrTheTwoMinutes() = runTest {
        val ends = listOf<suspend (RevealGrant) -> Unit>(
            { authority.window.closeAll() },
            { it.end() },
            { time.advanceBy(2.minutes) },
        )
        for (end in ends) {
            val grant = grant()
            val value = shown(grant)
            assertEquals(PASSWORD_SIZE, value.length)
            end(grant)
            assertNull(value.text())
            assertNull(value.bytes())
            assertNull(value.utf8())
            assertEquals(0, value.length, "the characters are gone, not only hidden")
        }
    }

    @Test
    fun hideWipesEveryValueOfTheRevealAtOnce() = runTest {
        val grant = grant()
        val values = listOf(shown(grant), shown(grant, USER_PATH))
        grant.end()
        values.forEach { assertEquals(0, it.length) }
    }

    @Test
    fun aRevealTheLogCannotRecordShowsNothing() = runTest {
        val grant = grant()
        log.failure = IllegalStateException("disk full")
        assertEquals(SecretValueRead.NotRecorded, reveal(grant, PASSWORD_PATH))
        log.failure = null
        assertEquals(PASSWORD, shown(grant).text())
        assertEquals(1, log.events.size, "logged once, when it could be")
    }

    @Test
    fun aValueOfAnotherGrantOrPathFromThePortIsNotShown() = runTest {
        val stray = shown(grant())
        val grant = grant()
        port().result = SecretValueRead.Shown(stray)
        assertEquals(SecretValueRead.Refused, reveal(grant, PASSWORD_PATH), "a value of another grant")
        assertEquals(0, stray.length, "wiped")
        port().result = null
        val user = shown(grant, USER_PATH)
        port().result = SecretValueRead.Shown(user)
        assertEquals(SecretValueRead.Refused, reveal(grant, PASSWORD_PATH), "a value of another path")
    }

    @Test
    fun binaryValuesKeepTheirBytesAndHaveNoText() = runTest {
        val grant = grant()
        val binary = shown(grant, BINARY_PATH)
        assertContentEquals(byteArrayOf(0, 1, 2, -1), binary.bytes())
        assertNull(binary.utf8(), "a NUL: shown as binary")
        assertEquals(BINARY, binary.text())
        assertEquals(RevealedValue.Encoding.BASE64, binary.encoding)
        val note = shown(grant, NOTE_PATH)
        assertEquals(RevealedValue.Encoding.TEXT, note.encoding)
        assertEquals(NOTE, note.utf8(), "a stringData value is text")
    }

    @Test
    fun aValueSaysWhetherItIsTheOneTheMaskStandsFor() = runTest {
        val value = shown(grant())
        assertFalse(value.differsFrom(FieldNode.Masked(PASSWORD_SIZE, "fp:$PASSWORD")))
        assertTrue(value.differsFrom(FieldNode.Masked(PASSWORD_SIZE, "fp:other")))
        assertFalse(value.differsFrom(FieldNode.Masked(PASSWORD_SIZE)))
        assertTrue(value.differsFrom(FieldNode.Masked(PASSWORD.length)))
        assertFalse(value.differsFrom(FieldNode.Masked()))
    }

    @Test
    fun nothingOfAValueIsInItsTextualForms() = runTest {
        val grant = grant()
        val read = reveal(grant, PASSWORD_PATH)
        val value = assertIs<SecretValueRead.Shown>(read).value
        listOf(value.toString(), read.toString(), grant.toString()).forEach { text ->
            listOf(PASSWORD, "supersecret").forEach { assertFalse(it in text, text) }
        }
        assertEquals("RevealedValue(hidden)", value.toString())
        assertFalse(value == shown(grant), "equal only to itself")
    }

    private companion object {
        const val UID = "uid-db"
        const val PASSWORD = "c3VwZXJzZWNyZXQ="

        /** `supersecret`: a mask counts the bytes, not the base64 that carries them. */
        const val PASSWORD_SIZE = 11
        const val USER = "YWRtaW4="
        const val BINARY = "AAEC/w=="
        const val LAST_APPLIED = "{\"data\":{\"password\":\"c3VwZXJzZWNyZXQ=\"}}"
        const val NOTE = "rotate in May"
        val PASSWORD_PATH = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password")))
        val USER_PATH = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("user")))
        val BINARY_PATH = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("keystore")))
        val NOTE_PATH = ObjectPath(listOf(ObjectPath.Step.Key("stringData"), ObjectPath.Step.Key("note")))
        val LAST_APPLIED_PATH = ObjectPath(
            listOf(ObjectPath.Step.Key("metadata"), ObjectPath.Step.Key("annotations"), ObjectPath.Step.Key(SecretMasking.LAST_APPLIED)),
        )
    }
}
