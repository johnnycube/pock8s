package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import kotlin.test.assertEquals

/**
 * Nothing that can be pressed or toggled is said twice, and the words that a drawn label carries begin with that label.
 *
 * A screen reader says the description of a control and then the texts in it that are no stops of their own. So a control has a
 * description or texts, not both: a label that needs more words has them on its own text, and what else is drawn is silent. Voice
 * Access finds a control by what is written on it, so the words begin with that.
 *
 * Not seen here: a control whose description replaces everything drawn in it. The drawn text is then in no node, so it cannot be
 * compared. Such a description may begin with what the control is, as "Cluster LAB homelab" on the chip of a cluster.
 *
 * [ScreenshotMatrix] asks this of every screen it draws, so a new control is checked with its first screenshot.
 */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.assertSaidOnce() {
    val pressed = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.all() }.filter { it.canBePressed }
    val faults = pressed.mapNotNull { control ->
        val words = control.words()
        when {
            words.saidTwice() -> "said twice: ${words.map { it.said }}"
            !words.beginsAsDrawn() -> "does not begin with its label: ${words.single()}"
            else -> null
        }?.let { "${control.config.getOrNull(SemanticsProperties.TestTag) ?: "a control"} $it" }
    }
    assertEquals(emptyList(), faults.distinct())
}

/** What one node of a stop says: its [description] in place of the [text] it draws. */
private data class Words(val description: String?, val text: String?, val ofTheControl: Boolean) {
    val said: String get() = description ?: text.orEmpty()
}

internal val SemanticsNode.canBePressed: Boolean
    get() = SemanticsActions.OnClick in config || SemanticsProperties.ToggleableState in config || SemanticsProperties.Selected in config

private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

/** Of this stop: its own words, then those of the nodes in it that are no stops themselves, as Android puts them together. */
private fun SemanticsNode.words(control: SemanticsNode = this): List<Words> {
    val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")?.takeIf { it.isNotBlank() }
    val text = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }
    val own = if (description == null && text == null) emptyList() else listOf(Words(description, text, this === control))
    // What does not merge leaves its texts as stops of their own, as the lines of a terminal.
    val apart = config.isClearingSemantics || !control.config.isMergingSemanticsOfDescendants
    val inside = if (apart) emptyList() else children.filterNot { it.config.isMergingSemanticsOfDescendants }
    return own + inside.flatMap { it.words(control) }
}

/**
 * A description of the control beside any text in it, or a named picture beside the text that says the same. The case counts: the
 * environment Staging and a cluster with the name "staging" are two things.
 */
private fun List<Words>.saidTwice(): Boolean = when {
    size < 2 -> false
    first().ofTheControl && first().description != null -> true
    else -> any { picture ->
        picture.text == null && any { it !== picture && it.said == picture.description }
    }
}

private fun List<Words>.beginsAsDrawn(): Boolean {
    val label = singleOrNull() ?: return true
    val drawn = label.text?.takeIf { text -> text.any(Char::isLetter) } ?: return true
    return label.said.startsWith(drawn, ignoreCase = true)
}
