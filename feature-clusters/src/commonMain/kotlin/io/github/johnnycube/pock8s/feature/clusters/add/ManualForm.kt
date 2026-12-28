package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterDraft
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.DraftCredential
import io.github.johnnycube.pock8s.domain.model.DraftTls
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.feature.clusters.SecretText

enum class ManualTls { VERIFIED, SKIP_VERIFY, PLAIN_HTTP }

enum class ManualAuth { TOKEN, CLIENT_CERTIFICATE, OIDC, NONE }

/**
 * The plain-text fields of the manual form. Short ones are [saved] in the saved state; PEM blocks are public but large, so
 * they stay in memory like the secret fields (see [ManualSecrets]) and a saved state never grows past a few kilobytes.
 */
enum class ManualField(val maxLength: Int, val saved: Boolean = true) {
    NAME(MAX_SHORT),
    CODE(4),
    SERVER(MAX_URL),
    CA_PEM(MAX_PEM, saved = false),
    SERVER_NAME(MAX_SHORT),
    PIN(MAX_PIN),
    NAMESPACE(MAX_NAMESPACE),
    CERTIFICATE_PEM(MAX_PEM, saved = false),
    ISSUER(MAX_URL),
    CLIENT_ID(MAX_SHORT),
    SCOPES(MAX_URL),
    ;

    /** A PEM block: its start alone would be another certificate, so a longer one is refused and not cut. */
    val whole: Boolean get() = this == CA_PEM || this == CERTIFICATE_PEM

    /** What the field takes of [text], for the text field and the form alike. */
    fun clean(text: String): String = when {
        whole -> text
        this == CODE -> text.uppercase().take(maxLength)
        else -> text.take(maxLength)
    }
}

/** The secret fields of the manual form: memory only, never saved, dropped when the vault locks. */
enum class SecretField {
    TOKEN,
    PRIVATE_KEY,
    CLIENT_SECRET,
}

private const val MAX_SHORT = 253
private const val MAX_URL = 2048
private const val MAX_PEM = 64 * 1024
private const val MAX_PIN = 128
private const val MAX_NAMESPACE = 63

/** A longer token, key or client secret is refused: its start alone would be a wrong one. */
internal const val MAX_SECRET = 64 * 1024

@Immutable
data class ManualSecrets(
    val token: SecretText = SecretText(),
    val privateKey: SecretText = SecretText(),
    val clientSecret: SecretText = SecretText(),
    /** The fields whose last text was over [MAX_SECRET]. Nothing of it is kept, so the field is empty. */
    val tooLarge: Set<SecretField> = emptySet(),
) {
    fun typed(field: SecretField, text: String): ManualSecrets = if (text.length > MAX_SECRET) {
        with(field, SecretText()).copy(tooLarge = tooLarge + field)
    } else {
        with(field, SecretText(text)).copy(tooLarge = tooLarge - field)
    }

    private fun with(field: SecretField, value: SecretText): ManualSecrets = when (field) {
        SecretField.TOKEN -> copy(token = value)
        SecretField.PRIVATE_KEY -> copy(privateKey = value)
        SecretField.CLIENT_SECRET -> copy(clientSecret = value)
    }

    fun of(field: SecretField): SecretText = when (field) {
        SecretField.TOKEN -> token
        SecretField.PRIVATE_KEY -> privateKey
        SecretField.CLIENT_SECRET -> clientSecret
    }
}

/** A problem the form shows next to its field before anything is sent to the domain. */
enum class ManualError {
    NAME_BLANK,
    NAME_DEMO,
    CODE_INVALID,
    CODE_DEMO,
    SERVER_INVALID,
    SERVER_NEEDS_HTTP,
    HTTP_NEEDS_OPT_IN,
    PIN_INVALID,
    CA_TOO_LARGE,
    TOKEN_MISSING,
    CERTIFICATE_TOO_LARGE,
    CERTIFICATE_MISSING,
    KEY_MISSING,
    ISSUER_NOT_HTTPS,
    CLIENT_ID_MISSING,
    SECRET_TOO_LARGE,
    HOMELAB_NOT_ACKNOWLEDGED,
}

@Immutable
data class ManualForm(
    val values: Map<ManualField, String> = emptyMap(),
    /** False until the user types a code; until then the code follows the name. */
    val codeEdited: Boolean = false,
    val environment: Environment = Environment.LAB,
    val tls: ManualTls = ManualTls.VERIFIED,
    val auth: ManualAuth = ManualAuth.TOKEN,
    /** The explicit homelab opt-in: the user read the warning and accepts it for this cluster. */
    val homelabAcknowledged: Boolean = false,
    val secrets: ManualSecrets = ManualSecrets(),
    /** The [ManualField.whole] fields whose last text was over the limit. Nothing of it is kept, so the field is empty. */
    val tooLarge: Set<ManualField> = emptySet(),
) {
    operator fun get(field: ManualField): String = values[field].orEmpty()

    val sendsCredentials: Boolean get() = auth != ManualAuth.NONE

    val login: Boolean get() = auth == ManualAuth.OIDC

    val optIn: InsecureOptIn?
        get() = when (tls) {
            ManualTls.VERIFIED -> null
            ManualTls.SKIP_VERIFY -> InsecureOptIn.INSECURE_SKIP_VERIFY
            ManualTls.PLAIN_HTTP -> InsecureOptIn.PLAIN_HTTP
        }

    fun with(field: ManualField, value: String): ManualForm {
        val text = field.clean(value)
        if (field.whole) {
            val long = text.length > field.maxLength
            return copy(values = values + (field to if (long) "" else text), tooLarge = if (long) tooLarge + field else tooLarge - field)
        }
        return when (field) {
            ManualField.NAME -> copy(values = values + (field to text)).let {
                if (codeEdited) it else it.copy(values = it.values + (ManualField.CODE to ClusterProfile.defaultCode(text.trim())))
            }
            ManualField.CODE -> copy(values = values + (field to text), codeEdited = true)
            else -> copy(values = values + (field to text))
        }
    }

    /** A homelab choice that the new environment or credential rules out is withdrawn, with its acknowledgement. */
    fun normalised(): ManualForm {
        val optIn = optIn ?: return this
        val blocked = HomelabRules.block(optIn, environment, sendsCredentials, login) != null
        return if (blocked) copy(tls = ManualTls.VERIFIED, homelabAcknowledged = false) else this
    }

    fun errors(): Set<ManualError> = buildSet {
        if (this@ManualForm[ManualField.NAME].isBlank()) add(ManualError.NAME_BLANK)
        if (ClusterRules.isDemoName(this@ManualForm[ManualField.NAME])) add(ManualError.NAME_DEMO)
        if (!ClusterProfile.isValidCode(this@ManualForm[ManualField.CODE].trim())) add(ManualError.CODE_INVALID)
        if (ClusterRules.isDemoCode(this@ManualForm[ManualField.CODE])) add(ManualError.CODE_DEMO)
        when (val parsed = ServerAddress.parse(this@ManualForm[ManualField.SERVER])) {
            is ServerAddress.Parsed.Invalid -> add(ManualError.SERVER_INVALID)
            is ServerAddress.Parsed.Valid -> {
                val http = parsed.address.origin.scheme == ServerScheme.HTTP
                if (http && tls != ManualTls.PLAIN_HTTP) add(ManualError.HTTP_NEEDS_OPT_IN)
                if (!http && tls == ManualTls.PLAIN_HTTP) add(ManualError.SERVER_NEEDS_HTTP)
            }
        }
        val pin = this@ManualForm[ManualField.PIN]
        if (tls == ManualTls.VERIFIED && pin.isNotBlank() && CaFingerprint.parse(pin) == null) add(ManualError.PIN_INVALID)
        if (tls == ManualTls.VERIFIED && ManualField.CA_PEM in tooLarge) add(ManualError.CA_TOO_LARGE)
        if (tls != ManualTls.VERIFIED && !homelabAcknowledged) add(ManualError.HOMELAB_NOT_ACKNOWLEDGED)
        // Also an optional one: without it the cluster would be added with less than what was entered.
        if (secrets.tooLarge.any { it in secretsOf(auth) }) add(ManualError.SECRET_TOO_LARGE)
        when (auth) {
            ManualAuth.TOKEN -> if (secrets.token.isBlank) add(ManualError.TOKEN_MISSING)
            ManualAuth.CLIENT_CERTIFICATE -> {
                if (ManualField.CERTIFICATE_PEM in tooLarge) add(ManualError.CERTIFICATE_TOO_LARGE)
                if (this@ManualForm[ManualField.CERTIFICATE_PEM].isBlank()) add(ManualError.CERTIFICATE_MISSING)
                if (secrets.privateKey.isBlank) add(ManualError.KEY_MISSING)
            }
            ManualAuth.OIDC -> {
                if (!this@ManualForm[ManualField.ISSUER].trim().startsWith("https://")) add(ManualError.ISSUER_NOT_HTTPS)
                if (this@ManualForm[ManualField.CLIENT_ID].isBlank()) add(ManualError.CLIENT_ID_MISSING)
            }
            ManualAuth.NONE -> Unit
        }
    }

    fun toDraft(): ClusterDraft = ClusterDraft(
        name = this[ManualField.NAME].trim(),
        code = this[ManualField.CODE].trim(),
        environment = environment,
        server = this[ManualField.SERVER].trim(),
        tls = when (tls) {
            ManualTls.VERIFIED -> DraftTls.Verified(
                caPem = this[ManualField.CA_PEM].takeIf { it.isNotBlank() },
                serverName = this[ManualField.SERVER_NAME].takeIf { it.isNotBlank() },
                pin = CaFingerprint.parse(this[ManualField.PIN]),
            )
            ManualTls.SKIP_VERIFY -> DraftTls.InsecureSkipVerify
            ManualTls.PLAIN_HTTP -> DraftTls.PlainHttp
        },
        namespace = this[ManualField.NAMESPACE].takeIf { it.isNotBlank() },
        credential = when (auth) {
            ManualAuth.TOKEN -> DraftCredential.Token(secrets.token.toSecret())
            ManualAuth.CLIENT_CERTIFICATE -> DraftCredential.ClientCertificate(
                this[ManualField.CERTIFICATE_PEM],
                secrets.privateKey.toSecret(),
            )
            ManualAuth.OIDC -> DraftCredential.Oidc(
                issuer = this[ManualField.ISSUER].trim(),
                clientId = this[ManualField.CLIENT_ID].trim(),
                scopes = this[ManualField.SCOPES].split(Regex("[\\s,]+")).filter { it.isNotEmpty() },
                clientSecret = secrets.clientSecret.takeIf { !it.isBlank }?.toSecret(),
            )
            ManualAuth.NONE -> DraftCredential.None
        },
    )

    companion object {
        const val DEFAULT_SCOPES: String = "openid email offline_access"

        private fun secretsOf(auth: ManualAuth): Set<SecretField> = when (auth) {
            ManualAuth.TOKEN -> setOf(SecretField.TOKEN)
            ManualAuth.CLIENT_CERTIFICATE -> setOf(SecretField.PRIVATE_KEY)
            ManualAuth.OIDC -> setOf(SecretField.CLIENT_SECRET)
            ManualAuth.NONE -> emptySet()
        }
    }
}
