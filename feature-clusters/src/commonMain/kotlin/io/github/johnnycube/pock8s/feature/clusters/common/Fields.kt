package io.github.johnnycube.pock8s.feature.clusters.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.johnnycube.pock8s.ui.input.FieldText
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.rememberFieldText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/**
 * A plain text field with its error or hint below. No autocorrect: names, URLs and PEM blocks are not prose. Hosts,
 * names and namespaces are technical text a keyboard should not learn and offer in other apps ([PrivateKeyboard]).
 *
 * [typed], [clean] and the number in [onChange] are those of [rememberFieldText]; a ViewModel that cuts or changes what is
 * typed hands the same function in as [clean]. [keysOnly] is [PrivateKeyboard]'s, for a field of the cluster's own names.
 */
@Composable
fun FormField(
    value: String,
    typed: Int,
    onChange: (String, Int) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    clean: (String) -> String = { it },
    mono: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    keysOnly: Boolean = false,
) {
    val text = rememberFieldText(value, typed, clean, onChange)
    // The box carries the caller's modifier, a row's weight included, whatever the privacy wraps the field in.
    Box(modifier.fillMaxWidth()) {
        PrivateKeyboard(keysOnly) {
            OutlinedTextField(
                value = text.value,
                onValueChange = text::change,
                label = { Text(label) },
                enabled = enabled,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 6,
                isError = error != null,
                textStyle = if (mono) Pock8sTheme.type.mono else MaterialTheme.typography.bodyLarge,
                supportingText = (error ?: hint)?.let { words -> { Text(words) } },
                keyboardOptions = KeyboardOptions(capitalization = capitalization, autoCorrectEnabled = false, keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth().testTag(tag),
            )
        }
    }
}

/**
 * A field for a secret: always masked, never offered to autocorrect or the keyboard's learning, and its value lives in
 * memory only (see `SecretText`): the value-based field and its [FieldText] keep no saveable state of
 * their own. Screenshots show dots.
 *
 * Deliberately the value-based field with [PasswordVisualTransformation]: the state-based secure fields are single-line
 * only and would strip the line breaks of a pasted kubeconfig. Copy and cut stay disabled for a password transformation.
 *
 * Compose offers every such field to the platform's autofill service as a password, which then asks to save the
 * cluster's token. [ContentDataType.None] takes the field out; on Android the whole window is out as well.
 */
@Suppress("DEPRECATION")
@Composable
fun SecretFormField(
    value: String,
    typed: Int,
    onChange: (String, Int) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
) {
    val text = rememberFieldText(value, typed, onChange = onChange)
    OutlinedTextField(
        value = text.value,
        onValueChange = text::change,
        label = { Text(label) },
        enabled = enabled,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        isError = error != null,
        textStyle = Pock8sTheme.type.mono,
        visualTransformation = PasswordVisualTransformation(),
        supportingText = (error ?: hint)?.let { words -> { Text(words) } },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = modifier.fillMaxWidth().testTag(tag).semantics { contentDataType = ContentDataType.None },
    )
}
