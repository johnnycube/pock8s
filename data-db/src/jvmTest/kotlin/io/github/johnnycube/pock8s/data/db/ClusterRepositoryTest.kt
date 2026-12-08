package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.CloudProvider
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

class ClusterRepositoryTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val repository = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val navigation = SqlNavigationStateStore(db.database, EmptyCoroutineContext)
    private val acknowledged = Instant.parse("2026-12-01T08:30:15.123456789Z")
    private val pin = CaFingerprint("ab".repeat(32))

    private val variants = listOf(
        Fixtures.cluster(id = "token"),
        Fixtures.cluster(
            id = "custom-ca",
            environment = Environment.PRODUCTION,
            endpoint = Fixtures.endpoint(
                server = "https://prod.example.com:6443/base",
                tls = TlsMode.Verified(TrustRoots.CustomCa(CA_PEM), "kube.internal", pin),
            ),
            auth = AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId("custom-ca"), VaultRef.Purpose.CLIENT_CERTIFICATE)),
            defaultNamespace = "payments",
        ),
        Fixtures.cluster(id = "oidc", auth = AuthRef.Oidc(IdentityId("idp-1"))),
        Fixtures.cluster(id = "oidc-app-link", auth = AuthRef.Oidc(IdentityId("idp-1"))).copy(loginRedirect = RedirectStyle.APP_LINK),
        Fixtures.cluster(
            id = "skip",
            endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(acknowledged)),
            auth = AuthRef.Anonymous,
        ),
        Fixtures.cluster(
            id = "http",
            endpoint = Fixtures.endpoint(server = "http://10.0.0.5:8001", tls = TlsMode.PlainHttp(acknowledged)),
            auth = AuthRef.Anonymous,
        ),
        Fixtures.cluster(id = "eks", auth = AuthRef.Unsupported(UnsupportedAuth.CloudLogin(CloudProvider.EKS))),
        Fixtures.cluster(id = "exec", auth = AuthRef.Unsupported(UnsupportedAuth.ExecPlugin("kubelogin"))),
        Fixtures.cluster(id = "provider", auth = AuthRef.Unsupported(UnsupportedAuth.AuthProvider("gcp"))),
        Fixtures.cluster(id = "basic", auth = AuthRef.Unsupported(UnsupportedAuth.BasicAuth)),
        Fixtures.cluster(id = "relaxed-exec").let { it.copy(profile = it.profile.copy(execCountsAsWrite = false)) },
    ).map { it.copy(sourceContext = "ctx-${it.id.value}", addedAt = Instant.parse("2026-11-30T23:59:59.987654321Z")) }

    @Test
    fun `every endpoint and auth variant loads back unchanged`() = runTest {
        variants.forEach { repository.save(it) }
        variants.forEach { assertEquals(it, repository.find(it.id)) }
        assertNull(repository.find(ClusterId("missing")))
    }

    @Test
    fun `saving again updates in place and keeps the cluster's navigation state and preferences`() = runTest {
        val cluster = Fixtures.cluster()
        repository.save(cluster)
        val state = ClusterNavState(namespace = NamespaceScope.Named("shop"), kind = GroupKind.DEPLOYMENT)
        navigation.saveClusterState(cluster.id, state)
        navigation.saveListPrefs(cluster.id, GroupKind.POD, ListPrefs(wideColumns = true))

        val renamed = cluster.copy(profile = cluster.profile.copy(name = "renamed", writePolicy = WritePolicy.OPEN), pinned = true)
        repository.save(renamed)

        assertEquals(renamed, repository.find(cluster.id))
        assertEquals(state, navigation.clusterState(cluster.id).first())
        assertEquals(ListPrefs(wideColumns = true), navigation.listPrefs(cluster.id, GroupKind.POD).first())
        assertEquals(1, db.rows("cluster"))
    }

    @Test
    fun `observeAll lists pinned clusters first, then by name, and follows changes`() = runTest {
        repository.observeAll().test {
            assertEquals(emptyList(), awaitItem())
            repository.save(Fixtures.cluster(id = "b", name = "beta"))
            assertEquals(listOf("beta"), awaitItem().map { it.name })
            repository.save(Fixtures.cluster(id = "a", name = "Alpha"))
            assertEquals(listOf("Alpha", "beta"), awaitItem().map { it.name })
            repository.save(Fixtures.cluster(id = "z", name = "zulu").copy(pinned = true))
            assertEquals(listOf("zulu", "Alpha", "beta"), awaitItem().map { it.name })
            repository.remove(ClusterId("a"))
            assertEquals(listOf("zulu", "beta"), awaitItem().map { it.name })
        }
    }

    @Test
    fun `production never stores insecure TLS or plain http`() = runTest {
        val insecure = Fixtures.cluster(
            environment = Environment.PRODUCTION,
            endpoint = Fixtures.endpoint(tls = TlsMode.InsecureSkipVerify(acknowledged)),
            auth = AuthRef.Anonymous,
        )
        assertFailsWith<Exception> { repository.save(insecure) }
        val http = insecure.copy(endpoint = Fixtures.endpoint(server = "http://10.0.0.5:8001", tls = TlsMode.PlainHttp(acknowledged)))
        assertFailsWith<Exception> { repository.save(http) }
        assertEquals(0, db.rows("cluster"))
    }

    @Test
    fun `credentials are never stored for a plain http server`() = runTest {
        val http = Fixtures.cluster(endpoint = Fixtures.endpoint(server = "http://10.0.0.5:8001", tls = TlsMode.PlainHttp(acknowledged)))
        assertFailsWith<Exception> { repository.save(http) }
        assertFailsWith<Exception> { repository.save(http.copy(auth = AuthRef.Oidc(IdentityId("idp")))) }
    }

    @Test
    fun `the schema refuses rows that no domain value produces`() {
        // Insecure TLS without the recorded opt-in.
        db.assertRejected(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'INSECURE_SKIP_VERIFY', 'ANONYMOUS', 0"))
        // https with the plain http mode.
        db.assertRejected(
            row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'PLAIN_HTTP', 'ANONYMOUS', 0", "insecure_acknowledged_at", "1"),
        )
        // A token cluster without its vault ref, and an unknown environment.
        db.assertRejected(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'VERIFIED', 'TOKEN', 0"))
        db.assertRejected(row("'a', 'a', 'AA', 'QA', 'OPEN', 'HTTPS', 'h', 443, 'VERIFIED', 'ANONYMOUS', 0"))
        // A pin that is not 32 bytes of lower-case hex, and a port out of range.
        db.assertRejected(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'VERIFIED', 'ANONYMOUS', 0", "pinned_ca_sha256", "'AB'"))
        db.assertRejected(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 0, 'VERIFIED', 'ANONYMOUS', 0"))
        // A redirect the app does not know.
        db.assertRejected(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'VERIFIED', 'ANONYMOUS', 0", "login_redirect", "'CUSTOM'"))
        db.exec(row("'a', 'a', 'AA', 'LAB', 'OPEN', 'HTTPS', 'h', 443, 'VERIFIED', 'ANONYMOUS', 0"))
        assertEquals(1, db.rows("cluster"))
    }

    /** 0.1.4 has schema 2 on the phone: every OIDC cluster keeps the loopback redirect it always used, and can opt in. */
    @Test
    fun `a database of version 2 migrates with the loopback redirect for every cluster`() = runTest {
        val file = Files.createTempFile("pock8s-v2-", ".db")
        try {
            Files.copy(Path.of("src/commonMain/sqldelight/databases/2.db"), file, StandardCopyOption.REPLACE_EXISTING)
            val driver = JdbcSqliteDriver("jdbc:sqlite:$file", Properties().apply { setProperty("foreign_keys", "true") })
            driver.use {
                TestDatabase.insertReleasedCluster(driver, id = "lab", identity = "idp-1")
                Pock8sDatabase.Schema.migrate(driver, 2, Pock8sDatabase.Schema.version)

                val migrated = SqlClusterRepository(Pock8sDatabase(driver), EmptyCoroutineContext)
                val lab = Fixtures.cluster(auth = AuthRef.Oidc(IdentityId("idp-1")))
                assertEquals(lab, migrated.find(lab.id))
                assertEquals(RedirectStyle.LOOPBACK, migrated.find(lab.id)?.loginRedirect)
                migrated.save(lab.copy(loginRedirect = RedirectStyle.APP_LINK))
                assertEquals(RedirectStyle.APP_LINK, migrated.find(lab.id)?.loginRedirect)
                // The migrated column refuses what no domain value produces, as a new database does.
                assertFailsWith<Exception> { driver.execute(null, "UPDATE cluster SET login_redirect = 'CUSTOM'", 0) }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun row(values: String, extraColumn: String? = null, extraValue: String? = null): String {
        val columns = "id, name, code, environment, write_policy, server_scheme, server_host, server_port, tls_mode, auth_type, added_at"
        return if (extraColumn == null) {
            "INSERT INTO cluster ($columns) VALUES ($values)"
        } else {
            "INSERT INTO cluster ($columns, $extraColumn) VALUES ($values, $extraValue)"
        }
    }

    private companion object {
        const val CA_PEM = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----"
    }
}
