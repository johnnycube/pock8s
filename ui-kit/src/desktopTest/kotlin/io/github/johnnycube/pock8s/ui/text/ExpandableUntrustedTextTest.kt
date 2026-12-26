package io.github.johnnycube.pock8s.ui.text

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A controller message can be far longer than a row (a cert-manager order error runs to several hundred characters).
 * Rows show a few lines of it; "Show all" opens the rest in place, "Show less" folds it again. Short texts get no button.
 */
class ExpandableUntrustedTextTest {
    private val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    @Test
    fun `a long message offers show all and then shows every line`() = ScreenshotMatrix.render(variant, content = {
        Column(Modifier.padding(16.dp)) { ExpandableUntrustedText(LONG, collapsedLines = 2, of = OF, modifier = Modifier) }
    }) {
        val text = onNodeWithTag(EXPANDABLE_TEXT_TAG)
        val collapsed = text.fetchSemanticsNode().layoutInfo.height
        onNodeWithText(SHOW_ALL).performClick()
        waitForIdle()
        val expanded = text.fetchSemanticsNode().layoutInfo.height
        assertTrue(expanded > collapsed * 2, "expanded $expanded, collapsed $collapsed")
        onNodeWithText(SHOW_LESS).performClick()
        waitForIdle()
        assertEquals(collapsed, text.fetchSemanticsNode().layoutInfo.height)
        onAllNodesWithText(SHOW_ALL).assertCountEquals(1)
    }

    @Test
    fun `a short message has no button`() = ScreenshotMatrix.render(variant, content = {
        Column(Modifier.padding(16.dp)) { ExpandableUntrustedText("Deployment has minimum availability.", collapsedLines = 2, of = OF) }
    }) {
        waitForIdle()
        onAllNodesWithText(SHOW_ALL).assertCountEquals(0)
        onAllNodesWithText(SHOW_LESS).assertCountEquals(0)
    }

    @Test
    fun `screen readers hear the whole message even while it is folded`() = ScreenshotMatrix.render(variant, content = {
        Column(Modifier.padding(16.dp)) { ExpandableUntrustedText(LONG, collapsedLines = 2, of = OF) }
    }) {
        val spoken = onNodeWithTag(EXPANDABLE_TEXT_TAG).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("")
        assertEquals(LONG, spoken)
    }

    /** With a full stop at its end, which a row leaves out, a message is said as far as it is drawn, and what was cut is counted. */
    @Test
    fun `a message that ends in a full stop is heard as far as it is drawn`() {
        for ((length, heard) in listOf(1500 to "m".repeat(1499), 5000 to "m".repeat(EXPANDABLE_MAX_LENGTH) + " 904 more characters")) {
            ScreenshotMatrix.render(variant, content = {
                ExpandableUntrustedText("m".repeat(length - 1) + ".", collapsedLines = 2, of = OF)
            }) {
                val config = onNodeWithTag(EXPANDABLE_TEXT_TAG).fetchSemanticsNode().config
                val said = config.getOrNull(SemanticsProperties.ContentDescription) ?: config[SemanticsProperties.Text].map { it.text }
                assertEquals(heard, said.single())
            }
        }
    }

    /** A screen reader comes to the button from elsewhere: it says what it opens, and by its action whether that is open. */
    @Test
    fun `the button says what it belongs to and whether it is open`() = ScreenshotMatrix.render(variant, content = {
        Column(Modifier.padding(16.dp)) { ExpandableUntrustedText(LONG, collapsedLines = 2, of = OF) }
    }) {
        onNodeWithText(SHOW_ALL).assertContentDescriptionEquals("Show all of the message of Ready")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Collapse))
            .performSemanticsAction(SemanticsActions.Expand)
        waitForIdle()
        onNodeWithText(SHOW_LESS).assertContentDescriptionEquals("Show less of the message of Ready")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.Expand))
            .performSemanticsAction(SemanticsActions.Collapse)
        waitForIdle()
        onNodeWithText(SHOW_ALL).assertExists()
    }

    @Test
    fun screenshots() = ScreenshotMatrix.capture("expandable-text", height = 600, sizes = listOf(ScreenshotSize.COMPACT)) {
        Column(Modifier.padding(16.dp)) {
            ExpandableUntrustedText(LONG, collapsedLines = 3, of = OF)
            ExpandableUntrustedText(LONG, collapsedLines = 3, of = OF, initiallyExpanded = true, modifier = Modifier.padding(top = 16.dp))
        }
    }

    private companion object {
        const val OF = "the message of Ready"
        const val SHOW_ALL = "Show all"
        const val SHOW_LESS = "Show less"
        const val LONG = "The certificate request has failed to complete and will be retried: Failed to wait for order resource " +
            "\"wildcard-internal-example-tls-8-898649572\" to become ready: order is in \"errored\" state: Failed to create Order: " +
            "400 urn:ietf:params:acme:error:malformed: Error creating new order :: Domain name \"vault.internal.example.com\" is " +
            "redundant with a wildcard domain in the same request. Remove one or the other from the certificate request."
    }
}
