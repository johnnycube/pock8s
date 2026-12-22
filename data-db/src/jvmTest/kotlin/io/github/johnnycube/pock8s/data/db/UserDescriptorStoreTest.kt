package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.TrustWrite
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** M6-4: a file is stored pending, trusted once with its replacements and lines in one transaction; its bytes never change. */
class UserDescriptorStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val store = SqlUserDescriptorStore(db.database, EmptyCoroutineContext)
    private val widget = listOf(DescribedKind("my-widget", GroupKind("example.com", "Widget")))
    private val core = listOf(DescribedKind("pods", GroupKind("", "Pod")), DescribedKind("svc", GroupKind("", "Service")))
    private val sha1 = "a".repeat(64)
    private val sha2 = "b".repeat(64)
    private val now = Fixtures.Now

    private fun line(kind: SecurityEventKind, sha: String) = SecurityEvent(now, kind, detail = "$sha: line")

    private suspend fun pending(sha: String, text: String, describes: List<DescribedKind> = widget, at: Instant = now) =
        store.addPending(sha, text, text.length, describes, at) { line(SecurityEventKind.DESCRIPTOR_IMPORTED, it.sha256) }

    private suspend fun trust(id: Long, sha: String, expected: Set<Long> = emptySet(), at: Instant = now) =
        store.trust(id, sha, at, expected) { replaced ->
            listOf(line(SecurityEventKind.DESCRIPTOR_TRUSTED, sha)) + replaced.map { line(SecurityEventKind.DESCRIPTOR_REMOVED, it.sha256) }
        }

    private fun loggedKinds(): List<String> =
        db.database.securityLogQueries.selectNewest(100).executeAsList().reversed().map { it.kind }

    @Test
    fun aFileIsStoredPendingWithWhatItDescribesAndItsLine() = runTest {
        val stored = pending(sha1, "text one", core)
        assertEquals(DescriptorTrust.PENDING, stored.trust)
        assertEquals(core, stored.describes)
        assertEquals("text one", stored.text)
        assertEquals(now, stored.importedAt)
        assertNull(stored.trustedAt)
        assertEquals(listOf(stored), store.observe().first())
        // The same bytes again are the same file, and no second line.
        assertEquals(stored, pending(sha1, "text one", core, now + 1.minutes))
        assertEquals(1, db.rows("user_descriptor"))
        assertEquals(listOf("DESCRIPTOR_IMPORTED"), loggedKinds())
    }

    @Test
    fun trustTurnsOnlyThatPendingFileAndRemovesItsReplacementsWithTheirLines() = runTest {
        val old = pending(sha1, "old")
        assertEquals(TrustWrite.Done(emptyList()), trust(old.id, sha1))
        val new = pending(sha2, "new")
        assertEquals(TrustWrite.NotPending, trust(new.id, sha1, setOf(old.id)), "another file's hash")
        assertEquals(TrustWrite.NotPending, trust(old.id, sha1), "trusted already")
        assertEquals(TrustWrite.Changed, trust(new.id, sha2, emptySet()), "the user was not shown the old file go")
        assertEquals(2, db.rows("user_descriptor"))
        val done = assertIs<TrustWrite.Done>(trust(new.id, sha2, setOf(old.id), now + 1.minutes))
        assertEquals(listOf(old.id), done.replaced.map { it.id })
        val left = store.all().single()
        assertEquals(new.id, left.id)
        assertEquals(DescriptorTrust.TRUSTED, left.trust)
        assertEquals(now + 1.minutes, left.trustedAt)
        assertEquals(
            listOf("DESCRIPTOR_IMPORTED", "DESCRIPTOR_TRUSTED", "DESCRIPTOR_IMPORTED", "DESCRIPTOR_TRUSTED", "DESCRIPTOR_REMOVED"),
            loggedKinds(),
        )
    }

    /** Review item 2: the second of two trusts for one kind sees the first inside its transaction and changes nothing. */
    @Test
    fun theSecondOfTwoTrustsForOneKindChangesNothing() = runTest {
        val a = pending(sha1, "a")
        val b = pending(sha2, "b")
        // Both prompts were shown with nothing to replace.
        assertIs<TrustWrite.Done>(trust(a.id, sha1))
        assertEquals(TrustWrite.Changed, trust(b.id, sha2))
        assertEquals(listOf(DescriptorTrust.TRUSTED, DescriptorTrust.PENDING), store.all().map { it.trust })
        assertEquals(1, loggedKinds().count { it == "DESCRIPTOR_TRUSTED" })
    }

    /** Review item 3: a line that cannot be written takes the change with it, and a change that fails logs nothing. */
    @Test
    fun aChangeAndItsLineAreOneTransaction() = runTest {
        val stored = pending(sha1, "x")
        assertTrue(runCatching { store.trust(stored.id, sha1, now, emptySet()) { error("log failed") } }.isFailure)
        assertEquals(DescriptorTrust.PENDING, store.find(stored.id)?.trust)
        assertTrue(runCatching { store.remove(stored.id) { error("log failed") } }.isFailure)
        assertEquals(1, db.rows("user_descriptor"))
        assertTrue(runCatching { store.addPending(sha2, "y", 1, widget, now) { error("log failed") } }.isFailure)
        assertEquals(1, db.rows("user_descriptor"))
        assertEquals(listOf("DESCRIPTOR_IMPORTED"), loggedKinds())
    }

    @Test
    fun removeSaysWhetherTheFileWasThere() = runTest {
        val stored = pending(sha1, "x")
        assertEquals(stored, store.remove(stored.id) { line(SecurityEventKind.DESCRIPTOR_REMOVED, it.sha256) })
        assertNull(store.remove(stored.id) { error("not called for a file that is gone") })
        assertNull(store.find(stored.id))
        assertEquals(listOf("DESCRIPTOR_IMPORTED", "DESCRIPTOR_REMOVED"), loggedKinds())
    }

    /** The trigger: what was imported never changes. */
    @Test
    fun theTriggerKeepsAStoredFileAsItWas() = runTest {
        val stored = pending(sha1, "x")
        db.assertRejected("UPDATE user_descriptor SET text = 'other' WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET sha256 = '$sha2' WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET bytes = 2 WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET describes = '' WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET imported_at = 0 WHERE id = ${stored.id}")
        assertEquals("x", store.find(stored.id)?.text)
    }

    /** The checks: a trust always has its time, and only the two states exist; the trust itself is an allowed update. */
    @Test
    fun theChecksKeepTheTrustConsistentAndTheTrustIsAllowed() = runTest {
        val stored = pending(sha1, "x")
        db.assertRejected("UPDATE user_descriptor SET trust = 'TRUSTED' WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET trust = 'MAYBE', trusted_at = 1 WHERE id = ${stored.id}")
        db.assertRejected("UPDATE user_descriptor SET trusted_at = 1 WHERE id = ${stored.id}")
        db.assertRejected(
            "INSERT INTO user_descriptor (sha256, text, bytes, describes, imported_at, trust) VALUES ('short', 'x', 1, '', 0, 'PENDING')",
        )
        val large = "x".repeat(256 * 1024 + 1)
        db.assertRejected(
            "INSERT INTO user_descriptor (sha256, text, bytes, describes, imported_at, trust) VALUES ('$sha2', '$large', 1, '', 0, 'PENDING')",
        )
        // Trust and its time together pass the trigger and the checks.
        db.database.userDescriptorQueries.trust(42L, stored.id, sha1)
        assertEquals(DescriptorTrust.TRUSTED, store.find(stored.id)?.trust)
    }

    @Test
    fun aDescribedListSurvivesItsEncoding() {
        assertEquals(core, SqlUserDescriptorStore.decode(SqlUserDescriptorStore.encode(core)))
        assertEquals(emptyList(), SqlUserDescriptorStore.decode(""))
    }

    /** Schema 4 (0.4) to 5 (0.5): a new empty table; the clusters of 0.4 stay as they were. */
    @Test
    fun theMigrationFromSchemaFourAddsAnEmptyTableAndKeepsTheRest() = runTest {
        val dir = Files.createTempDirectory("pock8s-migration").toFile()
        val file = File(dir, "v4.db")
        File("src/commonMain/sqldelight/databases/4.db").copyTo(file)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        try {
            TestDatabase.insertReleasedCluster(driver, id = "prod")
            Pock8sDatabase.Schema.migrate(driver, 4, Pock8sDatabase.Schema.version)
            val database = Pock8sDatabase(driver)
            assertEquals("homelab", SqlClusterRepository(database, EmptyCoroutineContext).find(ClusterId("prod"))?.name)
            val migrated = SqlUserDescriptorStore(database, EmptyCoroutineContext)
            assertTrue(migrated.all().isEmpty())
            val stored = migrated.addPending(sha1, "x", 1, widget, now) { line(SecurityEventKind.DESCRIPTOR_IMPORTED, it.sha256) }
            assertIs<TrustWrite.Done>(migrated.trust(stored.id, sha1, now, emptySet()) { emptyList() })
            // The trigger of a fresh install is there too.
            assertTrue(runCatching { driver.execute(null, "UPDATE user_descriptor SET text = 'y'", 0) }.isFailure)
        } finally {
            driver.close()
            dir.deleteRecursively()
        }
    }
}
