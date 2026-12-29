package io.github.johnnycube.pock8s.ui.input

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Material's outlined field for one line, a filter or a search, which has its [name] as its placeholder. [tight] takes the room
 * above and below the text away, which Material's own does not offer: at twice the font size the keyboard of a phone held
 * sideways leaves a line of the text below it only then. One field in both, so it keeps the focus when the keyboard opens.
 */
@Composable
fun LineField(
    value: String,
    onValueChange: (String) -> Unit,
    name: String,
    modifier: Modifier = Modifier,
    tight: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactions = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.lineHeight(tight),
        textStyle = textStyle.merge(color = colors.focusedTextColor),
        cursorBrush = SolidColor(colors.cursorColor),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        interactionSource = interactions,
        singleLine = true,
        decorationBox = { Decoration(value, name, tight, interactions, it, leadingIcon = leadingIcon, trailingIcon = trailingIcon) },
    )
}

/**
 * The same for a [field] whose text a view model keeps. [problem] is what is wrong with it, for a screen reader on the field; to
 * the eye the [supportingText] under it says it.
 */
@Composable
fun LineField(
    field: FieldText,
    name: String,
    modifier: Modifier = Modifier,
    tight: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    problem: String? = null,
    supportingText: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactions = remember { MutableInteractionSource() }
    val colors = OutlinedTextFieldDefaults.colors()
    BasicTextField(
        value = field.value,
        onValueChange = field::change,
        modifier = modifier.then(if (problem != null) Modifier.semantics { error(problem) } else Modifier).lineHeight(tight),
        textStyle = textStyle.merge(color = colors.focusedTextColor),
        cursorBrush = SolidColor(if (problem != null) colors.errorCursorColor else colors.cursorColor),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        interactionSource = interactions,
        singleLine = true,
        decorationBox = {
            Decoration(field.text, name, tight, interactions, it, isError = problem != null, supportingText = supportingText)
        },
    )
}

private fun Modifier.lineHeight(tight: Boolean): Modifier =
    defaultMinSize(OutlinedTextFieldDefaults.MinWidth, if (tight) TIGHT_HEIGHT else OutlinedTextFieldDefaults.MinHeight)

@Composable
private fun Decoration(
    text: String,
    name: String,
    tight: Boolean,
    interactions: InteractionSource,
    field: @Composable () -> Unit,
    isError: Boolean = false,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
) {
    OutlinedTextFieldDefaults.DecorationBox(
        value = text,
        innerTextField = field,
        enabled = true,
        singleLine = true,
        visualTransformation = VisualTransformation.None,
        interactionSource = interactions,
        isError = isError,
        placeholder = { Text(name) },
        suffix = fieldName(name, text),
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        contentPadding = if (tight) PaddingValues(horizontal = 16.dp) else OutlinedTextFieldDefaults.contentPaddingWithoutLabel(),
    )
}

/** As high as a finger needs. */
private val TIGHT_HEIGHT = 48.dp
