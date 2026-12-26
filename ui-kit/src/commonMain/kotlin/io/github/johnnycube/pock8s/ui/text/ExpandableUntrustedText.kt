package io.github.johnnycube.pock8s.ui.text

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.text_show_all
import io.github.johnnycube.pock8s.ui.resources.text_show_all_of
import io.github.johnnycube.pock8s.ui.resources.text_show_less
import io.github.johnnycube.pock8s.ui.resources.text_show_less_of
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

const val EXPANDABLE_TEXT_TAG = "expandable-text"

/** Long enough for any real controller message: "Show all" must show all of it, not another cut. */
const val EXPANDABLE_MAX_LENGTH: Int = 4096

/**
 * Text from a cluster that can be longer than its row: a condition message, an event, an annotation. It shows
 * [collapsedLines] lines; when they cut the text off, "Show all" opens the rest in place and "Show less" folds it again.
 * A text that fits gets no button. Only the button toggles, never the text, because many rows that hold such a text are
 * tappable themselves (an event opens its object). Screen readers always hear the whole text, folded or not.
 *
 * [of] is what the button belongs to, for a screen reader that comes to it from elsewhere: "Show all of the message of Ready". It may name
 * something of the cluster, so it is made safe here.
 */
@Composable
fun ExpandableUntrustedText(
    value: String,
    collapsedLines: Int,
    of: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLength: Int = EXPANDABLE_MAX_LENGTH,
    initiallyExpanded: Boolean = false,
) {
    var expanded by rememberSaveable(value) { mutableStateOf(initiallyExpanded) }
    // Measured only while folded: unfolded text never overflows, and the button must stay to fold it again.
    var cutOff by remember(value, collapsedLines) { mutableStateOf(false) }
    Column(modifier) {
        UntrustedText(
            value,
            Modifier.testTag(EXPANDABLE_TEXT_TAG).spokenInRow(value, maxLength).animateContentSize(),
            style = style,
            color = color,
            maxLength = maxLength,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            allowLineBreaks = true,
            onTextLayout = { if (!expanded) cutOff = it.hasVisualOverflow },
        )
        if (expanded || cutOff) {
            val named =
                stringResource(
                    if (expanded) Res.string.text_show_less_of else Res.string.text_show_all_of,
                    UntrustedString.of(of).visibleText,
                )
            val toggle = { expanded = !expanded }
            // A plain label rather than a TextButton, whose minimum width centres a short label away from the text's edge.
            Text(
                stringResource(if (expanded) Res.string.text_show_less else Res.string.text_show_all),
                Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button, onClick = toggle)
                    .foldButton(named, expanded, toggle)
                    .padding(vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
                color = Pock8sTheme.colors.text,
            )
        }
    }
}

/**
 * For a "Show all": says [name], which begins with the words on the button and goes on with what it belongs to, and whether that is
 * open, by the action a screen reader offers.
 */
fun Modifier.foldButton(name: String, expanded: Boolean, toggle: () -> Unit): Modifier =
    semantics { contentDescription = name }.opens(expanded, toggle)

/** Whether what a control opens is open, by the action a screen reader offers: it says "expanded" or "collapsed" with it. */
fun Modifier.opens(expanded: Boolean, toggle: () -> Unit): Modifier = semantics {
    val act = {
        toggle()
        true
    }
    if (expanded) collapse(action = act) else expand(action = act)
}
