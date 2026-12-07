package io.github.johnnycube.pock8s.ui.labels

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KeyProblem
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LabelSelectorParse
import io.github.johnnycube.pock8s.domain.model.SelectorPart
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

/** Every refusal of a typed selector reads as a reason, with the part the user typed quoted. */
class SelectorProblemTextTest {
    private val problems: List<SelectorProblem> = listOf(SelectorProblem.Empty, SelectorProblem.MoreThanOne) +
        SelectorPart.entries.flatMap { listOf(SelectorProblem.Expected(it, "x"), SelectorProblem.Expected(it, null)) } +
        KeyProblem.entries.map { SelectorProblem.InvalidKey("k", it) } +
        ValueProblem.entries.map { SelectorProblem.InvalidValue("v", it) } +
        listOf(SelectorProblem.NotAnInteger("replicas", "two"))

    @Test
    fun everyProblemHasAReason() = runComposeUiTest(testTimeout = 5.minutes) {
        val texts = mutableListOf<String>()
        setContent { Column { problems.forEach { problem -> Text(selectorProblemText(problem).also { texts += it }) } } }
        waitForIdle()
        check(texts.none { it.isBlank() })
        check(texts.distinct().size == problems.size) { "two problems read the same: $texts" }
    }

    @Test
    fun aReasonNamesWhatWasTyped() = runComposeUiTest(testTimeout = 5.minutes) {
        val problem = (LabelSelector.parse("app=-web") as LabelSelectorParse.Invalid).problem
        setContent {
            Column {
                Text(selectorProblemText(problem))
                Text(selectorProblemText(SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, null)))
            }
        }
        onNodeWithText("The value “-web” must start and end with a letter or digit, with only letters, digits, -, _ and . between.")
            .assertExists()
        onNodeWithText("Expected a comma or ) to close the set, but the selector ends here.").assertExists()
    }
}
