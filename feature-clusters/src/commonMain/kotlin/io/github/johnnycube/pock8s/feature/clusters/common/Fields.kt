package io.github.johnnycube.pock8s.feature.clusters.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.secret_clear
import io.github.johnnycube.pock8s.feature.clusters.resources.secret_pasted
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.FieldText
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.rememberFieldText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * A plain text field with its error or hint below. No autocorrect: names, URLs and PEM blocks are not prose. Hosts,
 * names and namespaces are technical text a keyboard should not learn and offer in other apps ([PrivateKeyboard]).
 *
 * [typed], [clean] and the number in [onChange] are those of [rememberFieldText]; a ViewModel that cuts or changes what is
 * typed hands the same function in as [clean]. [keysOnly] is [PrivateKeyboard]'s, for a field of the cluster's own names.
 *
 * A text longer than [limit] is refused by the ViewModel, which then keeps nothing of it; the field never shows it, and
 * once it is [refused] the field and its error come into view, above the keyboard too.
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
    limit: Int = Int.MAX_VALUE,
    refused: Boolean = false,
) {
    val text = rememberFieldText(value, typed, clean, onChange)
    // The box carries the caller's modifier, a row's weight included, whatever the privacy wraps the field in.
    Box(modifier.fillMaxWidth().inViewWhen(refused)) {
        PrivateKeyboard(keysOnly) {
            OutlinedTextField(
                value = text.value.within(limit),
                onValueChange = text::change,
                label = { Text(label) },
                enabled = enabled,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 6,
                isError = error != null,
                textStyle = if (mono) Pock8sTheme.type.mono else MaterialTheme.typography.bodyLarge,
                supportingText = supportingText(error, hint),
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
 *
 * A text longer than [HIDDEN_LAID_OUT] is not drawn as dots: laying out a line of 390,000 of them kept a phone busy for
 * half a minute, and nobody edits dots. The field then says how much was pasted and is changed by clearing it. [limit] and
 * [refused] are those of [FormField].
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
    limit: Int = Int.MAX_VALUE,
    refused: Boolean = false,
) {
    val text = rememberFieldText(value, typed, onChange = onChange)
    // By the field's own text and not the model's answer, which comes a frame later: that frame would be laid out.
    val shown = text.value.within(limit)
    val large = shown.text.length > HIDDEN_LAID_OUT
    val clear = stringResource(Res.string.secret_clear)
    val focus = remember { FocusRequester() }
    // The button goes with the text, so the field takes the focus and the next text can be typed or pasted.
    val onClear: () -> Unit = {
        text.set("", 0)
        focus.requestFocus()
    }
    OutlinedTextField(
        value = if (large) TextFieldValue(stringResource(Res.string.secret_pasted, shown.text.length)) else shown,
        // What the keyboard still sends of the words in place of the text is no text of the user's.
        onValueChange = { if (!large) text.change(it) },
        readOnly = large,
        label = { Text(label) },
        enabled = enabled,
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        isError = error != null,
        textStyle = Pock8sTheme.type.mono,
        visualTransformation = if (large) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = if (large && enabled) {
            { IconAction(Pock8sIcons.Close, clear, onClear, tint = Pock8sTheme.colors.textMuted) }
        } else {
            null
        },
        supportingText = supportingText(error, hint),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = modifier.inViewWhen(refused).fillMaxWidth().focusRequester(focus).testTag(tag).semantics {
            contentDataType = ContentDataType.None
        },
    )
}

/** A hidden text up to this length is drawn as dots and laid out in a few milliseconds; the time grows with its square. */
internal const val HIDDEN_LAID_OUT = 16 * 1024

/** Nothing of a text over [limit], which is about to be refused. */
private fun TextFieldValue.within(limit: Int): TextFieldValue = if (text.length > limit) TextFieldValue() else this

/** An error is also spoken when it appears, for someone whose focus is still in the field. */
private fun supportingText(error: String?, hint: String?): (@Composable () -> Unit)? = (error ?: hint)?.let { words ->
    { Text(words, if (error == null) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}

/** Brings the whole field, the words under it included, into view as soon as it is [refused]. */
@Composable
private fun Modifier.inViewWhen(refused: Boolean): Modifier {
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(refused) {
        if (!refused) return@LaunchedEffect
        // The field has just become smaller and its error taller: their places come with the next frame.
        withFrameNanos {}
        place.bringIntoView()
    }
    return bringIntoViewRequester(place)
}
