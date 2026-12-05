package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class IdentityStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val identities = SqlIdentityRepository(db.database, EmptyCoroutineContext)
    private val consent = SqlIdentityConsentStore(db.database, EmptyCoroutineContext)

    private val login = OidcIdentity(IdentityId("login"), "https://dex.example.com", "pock8s", listOf("openid", "groups", "offline_access"))
    private val imported = OidcIdentity(
        id = IdentityId("imported"),
        issuer = "https://idp.example.com/realms/lab",
        clientId = "kubernetes",
        scopes = emptyList(),
        redirect = RedirectStyle.LOOPBACK,
        origin = IdentityOrigin.IMPORTED_TOKENS,
        hasClientSecret = true,
    )
    private val api = ServerOrigin(ServerScheme.HTTPS, "api.example.com", 6443)
    private val other = ServerOrigin(ServerScheme.HTTPS, "other.example.com", 443)
    private val caA = CaFingerprint("a".repeat(64))
    private val caB = CaFingerprint("b".repeat(64))

    @Test
    fun `identities load back unchanged and follow changes`() = runTest {
        identities.observeAll().test {
            assertEquals(emptyList(), awaitItem())
            identities.save(login)
            assertEquals(listOf(login), awaitItem())
            identities.save(imported)
            assertEquals(setOf(login, imported), awaitItem().toSet())
            identities.save(login.copy(scopes = listOf("openid")))
            assertEquals(listOf("openid"), awaitItem().first { it.id == login.id }.scopes)
            identities.remove(imported.id)
            assertEquals(listOf(login.id), awaitItem().map { it.id })
        }
        assertEquals(login.copy(scopes = listOf("openid")), identities.find(login.id))
        assertNull(identities.find(imported.id))
    }

    @Test
    fun `consent behaves like the domain fake`() = runTest {
        identities.save(login)
        val fake = FakeIdentityConsentStore()
        listOf<IdentityConsentStore>(consent, fake).forEach { store ->
            store.allow(login.id, ServerBinding(api, null))
            store.allow(login.id, ServerBinding(api, caA))
            store.allow(login.id, ServerBinding(other, caB))
            store.revoke(login.id, other)
        }
        assertEquals(setOf(ServerBinding(api, caA)), consent.allowed(login.id))
        assertEquals(fake.allowed(login.id), consent.allowed(login.id))

        consent.removeAll(login.id)
        assertEquals(emptySet(), consent.allowed(login.id))
    }

    @Test
    fun `removing an identity removes its allow-list`() = runTest {
        identities.save(login)
        consent.allow(login.id, ServerBinding(api, caA))
        identities.remove(login.id)
        assertEquals(0, db.rows("identity_server_binding"))
    }

    @Test
    fun `no binding for an http server or an unknown identity`() = runTest {
        identities.save(login)
        assertFailsWith<Exception> { consent.allow(login.id, ServerBinding(ServerOrigin(ServerScheme.HTTP, "lab", 80))) }
        assertFailsWith<Exception> { consent.allow(IdentityId("ghost"), ServerBinding(api)) }
        assertEquals(0, db.rows("identity_server_binding"))
    }
}
