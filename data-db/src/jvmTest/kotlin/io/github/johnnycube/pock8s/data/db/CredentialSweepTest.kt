package io.github.johnnycube.pock8s.data.db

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
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
}
