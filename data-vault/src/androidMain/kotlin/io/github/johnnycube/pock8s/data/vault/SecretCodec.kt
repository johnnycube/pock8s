package io.github.johnnycube.pock8s.data.vault

/**
 * What one vault entry holds once decrypted. Client certificates keep the certificate chain and the Keystore alias of
 * the private key, never the key itself.
 */
internal sealed interface StoredSecret {
    class Token(val token: String) : StoredSecret

    class ClientCertificate(val certificatePem: String, val keyAlias: String) : StoredSecret

    /**
     * Times are epoch seconds as decimal text. Entries written before the session fields existed hold only the two
     * tokens; they decode with the other fields null. Entries written before [account] existed decode with it null.
     */
    class OidcTokens(
        val refreshToken: String?,
        val idToken: String?,
        val accessToken: String? = null,
        val expiresAt: String? = null,
        val obtainedAt: String? = null,
        val needsReauthentication: Boolean = false,
        val account: String? = null,
    ) : StoredSecret

    class ClientSecret(val value: String) : StoredSecret
}

/**
 * Binary form of a [StoredSecret]: a type byte, then length-prefixed UTF-8 fields, a field length of -1 for null.
 * Built from byte arrays the caller can wipe, not through a growing stream buffer that leaves copies behind.
 */
internal object SecretCodec {
    private const val TOKEN: Byte = 1
    private const val CLIENT_CERTIFICATE: Byte = 2
    private const val OIDC_TOKENS: Byte = 3
    private const val CLIENT_SECRET: Byte = 4
    private const val REAUTHENTICATE = "1"

    fun encode(secret: StoredSecret): ByteArray {
        val (type, fields) = when (secret) {
            is StoredSecret.Token -> TOKEN to listOf(secret.token)
            is StoredSecret.ClientCertificate -> CLIENT_CERTIFICATE to listOf(secret.certificatePem, secret.keyAlias)
            is StoredSecret.OidcTokens -> OIDC_TOKENS to listOf(
                secret.refreshToken,
                secret.idToken,
                secret.accessToken,
                secret.expiresAt,
                secret.obtainedAt,
                if (secret.needsReauthentication) REAUTHENTICATE else null,
                secret.account,
            )
            is StoredSecret.ClientSecret -> CLIENT_SECRET to listOf(secret.value)
        }
        val encoded = fields.map { it?.encodeToByteArray() }
        val out = ByteArray(1 + encoded.sumOf { 4 + (it?.size ?: 0) })
        out[0] = type
        var offset = 1
        encoded.forEach { field ->
            val size = field?.size ?: -1
            for (shift in intArrayOf(24, 16, 8, 0)) out[offset++] = (size ushr shift).toByte()
            field?.copyInto(out, offset)
            offset += field?.size ?: 0
            field?.fill(0)
        }
        return out
    }

    fun decode(bytes: ByteArray): StoredSecret {
        var offset = 1
        fun hasMore(): Boolean = offset < bytes.size

        fun field(): String? {
            require(offset + 4 <= bytes.size) { "truncated vault entry" }
            var size = 0
            repeat(4) { size = (size shl 8) or (bytes[offset++].toInt() and 0xff) }
            if (size == -1) return null
            require(size >= 0 && offset + size <= bytes.size) { "truncated vault entry" }
            return bytes.decodeToString(offset, offset + size).also { offset += size }
        }
        require(bytes.isNotEmpty()) { "empty vault entry" }
        return when (bytes[0]) {
            TOKEN -> StoredSecret.Token(requireNotNull(field()))
            CLIENT_CERTIFICATE -> StoredSecret.ClientCertificate(requireNotNull(field()), requireNotNull(field()))
            OIDC_TOKENS -> {
                val refresh = field()
                val id = field()
                if (!hasMore()) {
                    StoredSecret.OidcTokens(refresh, id)
                } else {
                    val access = field()
                    val expires = field()
                    val obtained = field()
                    val reauthenticate = field() == REAUTHENTICATE
                    StoredSecret.OidcTokens(refresh, id, access, expires, obtained, reauthenticate, if (hasMore()) field() else null)
                }
            }
            CLIENT_SECRET -> StoredSecret.ClientSecret(requireNotNull(field()))
            else -> throw IllegalArgumentException("unknown vault entry type")
        }
    }
}
