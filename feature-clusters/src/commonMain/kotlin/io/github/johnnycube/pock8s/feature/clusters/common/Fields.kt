package io.github.johnnycube.pock8s.feature.clusters.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/** A plain text field with its error or hint below. No autocorrect: names, URLs and PEM blocks are not prose. */
@Composable
fun FormField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    mono: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        enabled = enabled,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 6,
        isError = error != null,
        textStyle = if (mono) Pock8sTheme.type.mono else MaterialTheme.typography.bodyLarge,
        supportingText = (error ?: hint)?.let { text -> { Text(text) } },
        keyboardOptions = KeyboardOptions(capitalization = capitalization, autoCorrectEnabled = false, keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth().testTag(tag),
    )
}

/**
 * A field for a secret: always masked, never offered to autocorrect or the keyboard's learning, and its value lives in
 * memory only (see `SecretText`): the value-based field keeps no saveable state of its own. Screenshots show dots.
 *
 * Deliberately the value-based field with [PasswordVisualTransformation]: the state-based secure fields are single-line
 * only and would strip the line breaks of a pasted kubeconfig. Copy and cut stay disabled for a password transformation.
 */
@Suppress("DEPRECATION")
@Composable
fun SecretFormField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    hint: String? = null,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        isError = error != null,
        textStyle = Pock8sTheme.type.mono,
        visualTransformation = PasswordVisualTransformation(),
        supportingText = (error ?: hint)?.let { text -> { Text(text) } },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = modifier.fillMaxWidth().testTag(tag),
    )
}
