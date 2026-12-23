package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** The domain's ClusterStore on the real tables: what a refused row takes back, and the sweep when the database does not open. */
class CredentialSweepTest {
    private val vault = FakeCredentialVault()
    private val secret = VaultSecret.BearerToken(SecretValue("t"))
    private val identity = OidcIdentity(IdentityId("dex"), "https://dex.example.com", "pock8s", listOf("openid"), hasClientSecret = true)
    private val clientSecret = VaultRef.forIdentity(identity.id, VaultRef.Purpose.CLIENT_SECRET)
    private val lab = Fixtures.cluster("lab")
    private val labToken = VaultRef.forCluster(lab.id, VaultRef.Purpose.TOKEN)
    private val left = VaultRef.forCluster(ClusterId("left"), VaultRef.Purpose.TOKEN)

    private fun store(database: Pock8sDatabase) = ClusterStore(
        SqlClusterRepository(database, EmptyCoroutineContext),
        SqlIdentityRepository(database, EmptyCoroutineContext),
        SqlIdentityConsentStore(database, EmptyCoroutineContext),
        vault,
    )

    /** The app opens the database late, and a Keystore that is not ready fails that: no answer, not an empty list. */
    @Test
    fun `a database that does not open costs no credential, and the next sweep takes what is left behind`() = runTest {
        val db = TestDatabase(EmptyCoroutineContext)
        SqlClusterRepository(db.database, EmptyCoroutineContext).save(lab)
        listOf(labToken, left).forEach { vault.put(it, secret) }
        var opens = false
        val store = store(Pock8sDatabase(LazySqlDriver { if (opens) db.driver else error("keystore not ready") }))
        store.removeLeftBehind()
        assertEquals(setOf(labToken, left), vault.refs())
        opens = true
        store.removeLeftBehind()
        assertEquals(setOf(labToken), vault.refs())
    }

    @Test
    fun `a cluster that the schema refuses leaves no identity, no consent and no secret`() = runTest {
        val db = TestDatabase(EmptyCoroutineContext)
        val cluster = Fixtures.cluster("oidc", auth = AuthRef.Oidc(identity.id))
        db.exec("CREATE TRIGGER refuse BEFORE INSERT ON cluster BEGIN SELECT RAISE(ABORT, 'no'); END")
        val login = ClusterStore.Login.New(identity, ServerBinding.of(cluster.endpoint))
        assertIs<Outcome.Failure>(store(db.database).store(cluster, mapOf(clientSecret to secret), login))
        assertEquals(0, db.rows("cluster") + db.rows("identity") + db.rows("identity_server_binding"))
        assertEquals(emptySet(), vault.refs())
    }

    /**
     * A damaged row, written past the schema's checks: its login reads as one this version does not know, but its column
     * still names the identity, and the sweep keeps that identity with its secret (second review of import-whole, item A).
     */
    @Test
    fun `the sweep keeps the identity that a damaged row names in its column`() = runTest {
        val db = TestDatabase(EmptyCoroutineContext)
        SqlIdentityRepository(db.database, EmptyCoroutineContext).save(identity)
        vault.put(clientSecret, secret)
        TestDatabase.insertReleasedCluster(db.driver, id = "sso", identity = identity.id.value)
        db.exec("PRAGMA ignore_check_constraints = ON")
        db.exec("UPDATE cluster SET auth_type = 'OIDC_V9' WHERE id = 'sso'")
        db.exec("PRAGMA ignore_check_constraints = OFF")
        val repository = SqlClusterRepository(db.database, EmptyCoroutineContext)
        assertIs<AuthRef.Unsupported>(repository.observeAll().first().single().auth)
        assertEquals(setOf(identity.id), repository.namedIdentities())

        store(db.database).removeLeftBehind()
        assertEquals(1, db.rows("identity"))
        assertEquals(setOf(clientSecret), vault.refs())
    }

    /** Removing the other cluster of the login keeps it too: the removal counts the column as the sweep does. */
    @Test
    fun `removing a cluster keeps the identity that a damaged row names in its column`() = runTest {
        val db = TestDatabase(EmptyCoroutineContext)
        SqlIdentityRepository(db.database, EmptyCoroutineContext).save(identity)
        vault.put(clientSecret, secret)
        TestDatabase.insertReleasedCluster(db.driver, id = "sso", identity = identity.id.value)
        TestDatabase.insertReleasedCluster(db.driver, id = "broken", identity = identity.id.value)
        db.exec("PRAGMA ignore_check_constraints = ON")
        db.exec("UPDATE cluster SET auth_type = 'OIDC_V9' WHERE id = 'broken'")
        db.exec("PRAGMA ignore_check_constraints = OFF")
        val repository = SqlClusterRepository(db.database, EmptyCoroutineContext)
        assertEquals(setOf(ClusterId("sso"), ClusterId("broken")), repository.clustersNaming(identity.id))
        val healthy = assertNotNull(repository.find(ClusterId("sso")))

        assertEquals(Outcome.Success(false), store(db.database).remove(healthy))
        assertEquals(1, db.rows("identity"))
        assertEquals(setOf(clientSecret), vault.refs())
    }

    /** The database of every released version, with a cluster whose identity is lost and an identity whose cluster is. */
    @Test
    fun `the sweep after an update takes only what no cluster names, and nothing while a table cannot be read`() = runTest {
        for (version in 1L..4L) {
            val file = Files.createTempFile("pock8s-v$version-", ".db")
            try {
                Files.copy(Path.of("src/commonMain/sqldelight/databases/$version.db"), file, StandardCopyOption.REPLACE_EXISTING)
                JdbcSqliteDriver("jdbc:sqlite:$file", Properties().apply { setProperty("foreign_keys", "true") }).use { driver ->
                    TestDatabase.insertReleasedCluster(driver, id = "lab")
                    TestDatabase.insertReleasedCluster(driver, id = "sso", identity = "dex")
                    TestDatabase.insertReleasedCluster(driver, id = "lost", identity = "row-lost")
                    for (id in listOf("dex", "unnamed")) {
                        driver.execute(null, "INSERT INTO identity VALUES ('$id', 'https://$id', 'c', 'openid', 'LOOPBACK', 'LOGIN', 1)", 0)
                    }
                    Pock8sDatabase.Schema.migrate(driver, version, Pock8sDatabase.Schema.version)
                    val used = listOf("cluster/lab/token", "identity/dex/client_secret", "identity/row-lost/oidc_tokens").map(::VaultRef)
                    val unused = listOf("cluster/left/token", "identity/unnamed/oidc_tokens").map(::VaultRef)
                    (used + unused).forEach { vault.put(it, secret) }
                    val database = Pock8sDatabase(driver)

                    driver.execute(null, "PRAGMA legacy_alter_table = ON", 0)
                    for (table in listOf("cluster", "identity")) {
                        driver.execute(null, "ALTER TABLE $table RENAME TO hidden", 0)
                        store(database).removeLeftBehind()
                        assertEquals((used + unused).toSet(), vault.refs(), "version $version without $table")
                        driver.execute(null, "ALTER TABLE hidden RENAME TO $table", 0)
                    }
                    store(database).removeLeftBehind()
                    assertEquals(used.toSet(), vault.refs(), "version $version")
                    val identities = SqlIdentityRepository(database, EmptyCoroutineContext).observeAll().first()
                    assertEquals(listOf("dex"), identities.map { it.id.value })
                }
            } finally {
                Files.deleteIfExists(file)
            }
        }
    }
}
