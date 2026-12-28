package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.ChoiceChips
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.EnvironmentChoice
import io.github.johnnycube.pock8s.feature.clusters.common.FormField
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.SecretFormField
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.optInBlockText
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.error_certificate_missing
import io.github.johnnycube.pock8s.feature.clusters.resources.error_client_id_missing
import io.github.johnnycube.pock8s.feature.clusters.resources.error_code_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.error_code_invalid
import io.github.johnnycube.pock8s.feature.clusters.resources.error_homelab_ack
import io.github.johnnycube.pock8s.feature.clusters.resources.error_http_needs_opt_in
import io.github.johnnycube.pock8s.feature.clusters.resources.error_issuer_not_https
import io.github.johnnycube.pock8s.feature.clusters.resources.error_key_missing
import io.github.johnnycube.pock8s.feature.clusters.resources.error_name_blank
import io.github.johnnycube.pock8s.feature.clusters.resources.error_name_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.error_pin_invalid
import io.github.johnnycube.pock8s.feature.clusters.resources.error_secret_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.error_server_invalid
import io.github.johnnycube.pock8s.feature.clusters.resources.error_server_needs_http
import io.github.johnnycube.pock8s.feature.clusters.resources.error_token_missing
import io.github.johnnycube.pock8s.feature.clusters.resources.homelab_warning
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_add
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_auth_certificate
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_auth_none
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_auth_oidc
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_auth_token
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_ca
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_certificate
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_client_id
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_client_secret
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_code
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_code_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_environment
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_homelab_ack
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_issuer
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_key
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_name
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_namespace
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_oidc_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_pin
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_pin_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_scopes
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_section_auth
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_section_cluster
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_section_tls
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_server
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_server_name
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_tls_http
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_tls_skip
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_tls_verified
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_token
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/**
 * One cluster by hand. Errors appear after the first attempt to add. The homelab choices are offered only where the
 * rules allow them and need the explicit acknowledgement of the warning; production and credentials withdraw them.
 *
 * Add stands at the end of the form, and what is missing often far above it: each tap that adds nothing brings the first
 * field with an error into view. While the cluster is added ([busy]) nothing can be changed: what is typed then would not
 * be in it.
 */
@Composable
internal fun ManualStep(form: ManualForm, typed: Int, errors: Set<ManualError>, busy: Boolean, onIntent: (AddClusterIntent) -> Unit) {
    val shown = @Composable { error: ManualError -> if (error in errors) errorText(error) else null }
    val places = remember { ManualError.entries.associateWith { BringIntoViewRequester() } }
    val place = { concerned: List<ManualError> ->
        concerned.fold<ManualError, Modifier>(Modifier) { modifier, error -> modifier.bringIntoViewRequester(places.getValue(error)) }
    }
    var attempts by remember { mutableIntStateOf(0) }
    val latest = rememberUpdatedState(errors)
    LaunchedEffect(attempts) {
        if (attempts == 0) return@LaunchedEffect
        // The errors of the first tap come with the next state; a form without any is added and brings nothing.
        val found = withTimeoutOrNull(ERRORS_WITHIN) { snapshotFlow { latest.value }.first { it.isNotEmpty() } }
        found?.minByOrNull(ON_SCREEN::indexOf)?.let { places.getValue(it).bringIntoView() }
    }
    val field = @Composable { field: ManualField, label: StringResource, error: String?, mono: Boolean ->
        FormField(
            value = form[field],
            typed = typed,
            onChange = { text, edit -> onIntent(AddClusterIntent.EditManual(field, text, edit)) },
            clean = field::clean,
            label = stringResource(label),
            tag = AddTags.manual(field),
            // Said at once and not after the first attempt: the field has just become empty by itself.
            error = if (field in form.tooLarge) errorText(ManualError.CERTIFICATE_TOO_LARGE) else error,
            limit = if (field.whole) field.maxLength else Int.MAX_VALUE,
            refused = field in form.tooLarge,
            mono = mono,
            enabled = !busy,
            singleLine = field != ManualField.CA_PEM && field != ManualField.CERTIFICATE_PEM,
            keyboardType = if (field == ManualField.SERVER || field == ManualField.ISSUER) KeyboardType.Uri else KeyboardType.Text,
            modifier = place(ERRORS_AT[field].orEmpty()),
        )
    }
    val secretField = @Composable { field: SecretField, label: StringResource, error: String? ->
        SecretFormField(
            value = form.secrets.of(field).value,
            typed = typed,
            onChange = { text, edit -> onIntent(AddClusterIntent.EditSecret(field, text, edit)) },
            label = stringResource(label),
            tag = AddTags.secret(field),
            // Said at once and not after the first attempt: the field has just become empty by itself.
            error = if (field in form.secrets.tooLarge) errorText(ManualError.SECRET_TOO_LARGE) else error,
            limit = MAX_SECRET,
            refused = field in form.secrets.tooLarge,
            enabled = !busy,
            singleLine = field != SecretField.PRIVATE_KEY,
            modifier = place(
                when (field) {
                    SecretField.TOKEN -> listOf(ManualError.TOKEN_MISSING)
                    SecretField.PRIVATE_KEY -> listOf(ManualError.KEY_MISSING)
                    SecretField.CLIENT_SECRET -> emptyList()
                } + listOfNotNull(ManualError.SECRET_TOO_LARGE.takeIf { field in form.secrets.tooLarge }),
            ),
        )
    }
    Columns(
        first = {
            Section(stringResource(Res.string.manual_section_cluster)) {
                field(ManualField.NAME, Res.string.manual_name, shown(ManualError.NAME_BLANK) ?: shown(ManualError.NAME_DEMO), false)
                FormField(
                    value = form[ManualField.CODE],
                    typed = typed,
                    onChange = { text, edit -> onIntent(AddClusterIntent.EditManual(ManualField.CODE, text, edit)) },
                    clean = ManualField.CODE::clean,
                    label = stringResource(Res.string.manual_code),
                    tag = AddTags.manual(ManualField.CODE),
                    error = shown(ManualError.CODE_INVALID) ?: shown(ManualError.CODE_DEMO),
                    hint = stringResource(Res.string.manual_code_hint),
                    mono = true,
                    enabled = !busy,
                    capitalization = KeyboardCapitalization.Characters,
                    modifier = place(listOf(ManualError.CODE_INVALID, ManualError.CODE_DEMO)),
                )
                Text(stringResource(Res.string.manual_environment), style = MaterialTheme.typography.labelLarge)
                EnvironmentChoice(form.environment, { onIntent(AddClusterIntent.ManualEnvironment(it)) }, enabled = !busy)
                val serverError = shown(ManualError.SERVER_INVALID) ?: shown(ManualError.SERVER_NEEDS_HTTP)
                field(ManualField.SERVER, Res.string.manual_server, serverError ?: shown(ManualError.HTTP_NEEDS_OPT_IN), true)
                field(ManualField.NAMESPACE, Res.string.manual_namespace, null, true)
            }
            TlsSection(form, typed, errors, busy, shown, field, place, onIntent)
        },
        second = {
            Section(stringResource(Res.string.manual_section_auth)) {
                ChoiceChips(
                    options = ManualAuth.entries,
                    selected = form.auth,
                    label = { authLabel(it) },
                    onSelect = { onIntent(AddClusterIntent.ManualAuthChoice(it)) },
                    enabled = { !busy },
                    tag = { "add-auth-${it.name.lowercase()}" },
                )
                // Choosing a credential withdraws plain http (HomelabRules); TLS falls back to verified.
                when (form.auth) {
                    ManualAuth.TOKEN -> secretField(SecretField.TOKEN, Res.string.manual_token, shown(ManualError.TOKEN_MISSING))
                    ManualAuth.CLIENT_CERTIFICATE -> {
                        field(ManualField.CERTIFICATE_PEM, Res.string.manual_certificate, shown(ManualError.CERTIFICATE_MISSING), true)
                        secretField(SecretField.PRIVATE_KEY, Res.string.manual_key, shown(ManualError.KEY_MISSING))
                    }
                    ManualAuth.OIDC -> {
                        field(ManualField.ISSUER, Res.string.manual_issuer, shown(ManualError.ISSUER_NOT_HTTPS), true)
                        field(ManualField.CLIENT_ID, Res.string.manual_client_id, shown(ManualError.CLIENT_ID_MISSING), true)
                        secretField(SecretField.CLIENT_SECRET, Res.string.manual_client_secret, null)
                        field(ManualField.SCOPES, Res.string.manual_scopes, null, true)
                        Text(
                            stringResource(Res.string.manual_oidc_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = Pock8sTheme.colors.textMuted,
                        )
                    }
                    ManualAuth.NONE -> Unit
                }
            }
            PrimaryButton(
                stringResource(Res.string.manual_add),
                onClick = {
                    onIntent(AddClusterIntent.SubmitManual)
                    attempts++
                },
                busy = busy,
                modifier = Modifier.testTag(AddTags.MANUAL_SUBMIT),
            )
        },
    )
}

@Composable
private fun TlsSection(
    form: ManualForm,
    typed: Int,
    errors: Set<ManualError>,
    busy: Boolean,
    shown: @Composable (ManualError) -> String?,
    field: @Composable (ManualField, StringResource, String?, Boolean) -> Unit,
    place: (List<ManualError>) -> Modifier,
    onIntent: (AddClusterIntent) -> Unit,
) {
    Section(stringResource(Res.string.manual_section_tls)) {
        val blockOf = { tls: ManualTls ->
            form.copy(tls = tls).optIn?.let { HomelabRules.block(it, form.environment, form.sendsCredentials, form.login) }
        }
        ChoiceChips(
            options = ManualTls.entries,
            selected = form.tls,
            label = { tlsLabel(it) },
            onSelect = { onIntent(AddClusterIntent.ManualTlsChoice(it)) },
            enabled = { !busy && blockOf(it) == null },
            tag = { "add-tls-${it.name.lowercase()}" },
        )
        ManualTls.entries.mapNotNull(blockOf).distinct().forEach { block ->
            Text(optInBlockText(block), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
        }
        when (form.tls) {
            ManualTls.VERIFIED -> {
                FormField(
                    value = form[ManualField.PIN],
                    typed = typed,
                    onChange = { text, edit -> onIntent(AddClusterIntent.EditManual(ManualField.PIN, text, edit)) },
                    clean = ManualField.PIN::clean,
                    label = stringResource(Res.string.manual_pin),
                    tag = AddTags.manual(ManualField.PIN),
                    error = shown(ManualError.PIN_INVALID),
                    hint = stringResource(Res.string.manual_pin_hint),
                    mono = true,
                    enabled = !busy,
                    modifier = place(listOf(ManualError.PIN_INVALID)),
                )
                field(ManualField.CA_PEM, Res.string.manual_ca, null, true)
                field(ManualField.SERVER_NAME, Res.string.manual_server_name, null, true)
            }
            ManualTls.SKIP_VERIFY, ManualTls.PLAIN_HTTP -> {
                IconLine(Pock8sIcons.Insecure, Pock8sTheme.colors.status(HealthState.WARNING)) {
                    Text(stringResource(Res.string.homelab_warning), style = MaterialTheme.typography.bodyMedium)
                }
                LabelledCheckbox(
                    form.homelabAcknowledged,
                    { onIntent(AddClusterIntent.AcknowledgeHomelab(it)) },
                    stringResource(Res.string.manual_homelab_ack),
                    AddTags.HOMELAB_ACK,
                    enabled = !busy,
                )
                if (ManualError.HOMELAB_NOT_ACKNOWLEDGED in errors) {
                    Text(
                        errorText(ManualError.HOMELAB_NOT_ACKNOWLEDGED),
                        place(listOf(ManualError.HOMELAB_NOT_ACKNOWLEDGED)).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun tlsLabel(tls: ManualTls): String = stringResource(
    when (tls) {
        ManualTls.VERIFIED -> Res.string.manual_tls_verified
        ManualTls.SKIP_VERIFY -> Res.string.manual_tls_skip
        ManualTls.PLAIN_HTTP -> Res.string.manual_tls_http
    },
)

@Composable
private fun authLabel(auth: ManualAuth): String = stringResource(
    when (auth) {
        ManualAuth.TOKEN -> Res.string.manual_auth_token
        ManualAuth.CLIENT_CERTIFICATE -> Res.string.manual_auth_certificate
        ManualAuth.OIDC -> Res.string.manual_auth_oidc
        ManualAuth.NONE -> Res.string.manual_auth_none
    },
)

@Composable
private fun errorText(error: ManualError): String = stringResource(
    when (error) {
        ManualError.NAME_BLANK -> Res.string.error_name_blank
        ManualError.NAME_DEMO -> Res.string.error_name_demo
        ManualError.CODE_INVALID -> Res.string.error_code_invalid
        ManualError.CODE_DEMO -> Res.string.error_code_demo
        ManualError.SERVER_INVALID -> Res.string.error_server_invalid
        ManualError.SERVER_NEEDS_HTTP -> Res.string.error_server_needs_http
        ManualError.HTTP_NEEDS_OPT_IN -> Res.string.error_http_needs_opt_in
        ManualError.PIN_INVALID -> Res.string.error_pin_invalid
        ManualError.TOKEN_MISSING -> Res.string.error_token_missing
        ManualError.CERTIFICATE_MISSING -> Res.string.error_certificate_missing
        ManualError.KEY_MISSING -> Res.string.error_key_missing
        ManualError.ISSUER_NOT_HTTPS -> Res.string.error_issuer_not_https
        ManualError.CLIENT_ID_MISSING -> Res.string.error_client_id_missing
        ManualError.SECRET_TOO_LARGE, ManualError.CA_TOO_LARGE, ManualError.CERTIFICATE_TOO_LARGE -> Res.string.error_secret_too_large
        ManualError.HOMELAB_NOT_ACKNOWLEDGED -> Res.string.error_homelab_ack
    },
)

/** Which errors a plain field shows; the code and the pin have fields of their own, as the secrets do. */
private val ERRORS_AT: Map<ManualField, List<ManualError>> = mapOf(
    ManualField.NAME to listOf(ManualError.NAME_BLANK, ManualError.NAME_DEMO),
    ManualField.SERVER to listOf(ManualError.SERVER_INVALID, ManualError.SERVER_NEEDS_HTTP, ManualError.HTTP_NEEDS_OPT_IN),
    ManualField.CA_PEM to listOf(ManualError.CA_TOO_LARGE),
    ManualField.CERTIFICATE_PEM to listOf(ManualError.CERTIFICATE_TOO_LARGE, ManualError.CERTIFICATE_MISSING),
    ManualField.ISSUER to listOf(ManualError.ISSUER_NOT_HTTPS),
    ManualField.CLIENT_ID to listOf(ManualError.CLIENT_ID_MISSING),
)

/** The errors from the top of the form to its end: TLS, with its acknowledgement, stands above the credentials. */
private val ON_SCREEN: List<ManualError> =
    ManualError.entries.sortedBy { if (it == ManualError.HOMELAB_NOT_ACKNOWLEDGED) ManualError.PIN_INVALID.ordinal else it.ordinal }

/** The next state is a frame away; a form that is being added has no errors to wait for. */
private val ERRORS_WITHIN = 1.seconds
