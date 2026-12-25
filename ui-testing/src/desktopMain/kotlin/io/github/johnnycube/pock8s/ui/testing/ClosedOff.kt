package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onRoot
import io.github.johnnycube.pock8s.ui.overlay.SheetPanel
import kotlin.test.assertEquals

/**
 * An open sheet closes off everything around it: no node outside the panel of the sheet drawn last says something or can
 * be pressed, but those inside a node tagged with one of [alsoInReach].
 */
fun SemanticsNodeInteractionsProvider.assertOnlyTheSheetIsInReach(alsoInReach: Set<String> = emptySet()) {
    // Not the unmerged tree: a test sees there what is cleared, a screen reader does not.
    val root = onRoot().fetchSemanticsNode()
    val panel = root.all().lastOrNull { SheetPanel in it.config } ?: throw AssertionError("no sheet is open")
    val outside = mutableListOf<String>()
    fun walk(node: SemanticsNode) {
        if (node.id == panel.id || node.config.getOrNull(SemanticsProperties.TestTag) in alsoInReach) return
        if (node.config.speaksOrActs()) outside += node.config.toString()
        node.children.forEach(::walk)
    }
    walk(root)
    assertEquals(emptyList(), outside, "in reach beside the sheet")
}

private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

private fun SemanticsConfiguration.speaksOrActs(): Boolean =
    SemanticsProperties.Text in this || SemanticsProperties.EditableText in this ||
        SemanticsProperties.ContentDescription in this || SemanticsActions.OnClick in this
