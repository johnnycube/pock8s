package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.VaultRef
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VaultFormatTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = Aead.newKey(SecureRandom())
    private val token = VaultRef.forCluster(ClusterId("a"), VaultRef.Purpose.TOKEN)

    @Test
    fun `the IV comes from the cipher and differs for every seal`() {
        val first = Aead.seal(key, byteArrayOf(1), VaultAad.entry(token))
        val second = Aead.seal(key, byteArrayOf(1), VaultAad.entry(token))
        assertEquals(12, first.iv.size)
        assertFalse(first.iv.contentEquals(second.iv))
        assertContentEquals(byteArrayOf(1), Aead.open(key, first, VaultAad.entry(token)))
    }

    @Test
    fun `a ciphertext does not open under another entry, owner, owner kind or format version`() {
        val sealed = Aead.seal(key, "secret".encodeToByteArray(), VaultAad.entry(token))
        val others = listOf(
            VaultRef.forCluster(ClusterId("a"), VaultRef.Purpose.CLIENT_CERTIFICATE),
            VaultRef.forCluster(ClusterId("b"), VaultRef.Purpose.TOKEN),
            VaultRef.forIdentity(IdentityId("a"), VaultRef.Purpose.TOKEN),
        )
        others.forEach { other -> assertFailsWith<AEADBadTagException> { Aead.open(key, sealed, VaultAad.entry(other)) } }
        val otherVersion = VaultAad.entry(token).also { it[0] = 2 }
        assertFailsWith<AEADBadTagException> { Aead.open(key, sealed, otherVersion) }
    }

    @Test
    fun `the vault file round trips and is replaced without leaving a temporary file`() {
        val file = folder.root.resolve("vault/credentials.bin")
        val store = VaultFileStore(file)
        assertNull(store.read().wrappedKey)
        val entry = Sealed(iv(4), byteArrayOf(5, 6))
        val document = VaultDocument(Sealed(iv(1), byteArrayOf(3)), mapOf("cluster/a/token" to entry))
        store.write(document)
        store.write(document.with("identity/b/oidc_tokens", Sealed(iv(7), byteArrayOf(8))))

        val read = store.read()
        assertContentEquals(iv(1), read.wrappedKey?.iv)
        assertEquals(listOf("cluster/a/token", "identity/b/oidc_tokens"), read.entries.keys.toList())
        assertContentEquals(byteArrayOf(5, 6), read.entries.getValue("cluster/a/token").ciphertext)
        assertEquals(listOf("credentials.bin"), file.parentFile.list()?.toList())
    }

    @Test
    fun `a damaged vault file is reported, not misread`() {
        val file = folder.root.resolve("credentials.bin")
        VaultFileStore(file).write(VaultDocument(Sealed(iv(1), byteArrayOf(2)), emptyMap()))
        file.writeBytes(file.readBytes().copyOf(10))
        assertFailsWith<VaultFileCorruptedException> { VaultFileStore(file).read() }
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertFailsWith<VaultFileCorruptedException> { VaultFileStore(file).read() }
    }

    @Test
    fun `secrets encode and decode, nulls included`() {
        val secrets = listOf(
            StoredSecret.Token("eyJhbGciOi.payload.sig"),
            StoredSecret.ClientCertificate("-----BEGIN CERTIFICATE-----", "pock8s.client.abc"),
            StoredSecret.OidcTokens(refreshToken = "refresh", idToken = null),
            StoredSecret.OidcTokens(refreshToken = null, idToken = "äöü id"),
            StoredSecret.OidcTokens("refresh", "id", "access", "1796000000", "1795990000", needsReauthentication = true),
            StoredSecret.OidcTokens("refresh", "id", accessToken = null, expiresAt = "1796000000", obtainedAt = null),
            StoredSecret.OidcTokens("refresh", "id", "access", "1796000000", "1795990000", account = "ada@example.com"),
            StoredSecret.ClientSecret(""),
        )
        secrets.forEach { secret ->
            val decoded = SecretCodec.decode(SecretCodec.encode(secret))
            assertEquals(describe(secret), describe(decoded))
        }
        assertFailsWith<IllegalArgumentException> { SecretCodec.decode(byteArrayOf(9)) }
        assertFailsWith<IllegalArgumentException> { SecretCodec.decode(byteArrayOf(1, 0, 0, 0, 9, 65)) }
        assertTrue(SecretCodec.encode(StoredSecret.Token("x")).size > 1)
    }

    @Test
    fun `oidc entries written before the session fields still decode`() {
        // Type 3, then the two length-prefixed tokens only, as the first vault version wrote them.
        val old = byteArrayOf(3, 0, 0, 0, 1, 'r'.code.toByte(), -1, -1, -1, -1)
        val decoded = SecretCodec.decode(old) as StoredSecret.OidcTokens
        assertEquals("oidc r null null null null false null", describe(decoded))
    }

    @Test
    fun `oidc entries written before the account field still decode`() {
        // Type 3, then six fields: two tokens, access token, expiry, issue time and the re-auth flag, all null but the first.
        val none = byteArrayOf(-1, -1, -1, -1)
        val old = byteArrayOf(3, 0, 0, 0, 1, 'r'.code.toByte()) + none + none + none + none + none
        val decoded = SecretCodec.decode(old) as StoredSecret.OidcTokens
        assertEquals("oidc r null null null null false null", describe(decoded))
    }

    private fun describe(secret: StoredSecret): String = when (secret) {
        is StoredSecret.Token -> "token ${secret.token}"
        is StoredSecret.ClientCertificate -> "cert ${secret.certificatePem} ${secret.keyAlias}"
        is StoredSecret.OidcTokens ->
            "oidc ${secret.refreshToken} ${secret.idToken} ${secret.accessToken} ${secret.expiresAt} " +
                "${secret.obtainedAt} ${secret.needsReauthentication} ${secret.account}"
        is StoredSecret.ClientSecret -> "client secret ${secret.value}"
    }

    /** An IV of AES-GCM's 12 bytes, which the file insists on, filled with [fill]. */
    private fun iv(fill: Int) = ByteArray(12) { fill.toByte() }
}
