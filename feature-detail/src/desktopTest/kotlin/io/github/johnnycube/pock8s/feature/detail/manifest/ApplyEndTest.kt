package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.endOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** In an expanded window whatever stands last in a pane of Apply can be scrolled clear of a tablet's floating taskbar. */
@OptIn(ExperimentalTestApi::class)
class ApplyEndTest {
    private val objects = ApplyFixtures.statusesState().let { state ->
        state.copy(
            objects = (0..29).map {
                state.objects.first().copy(index = it, name = "app-$it", status = ObjectStatus.New)
            },
            selected = 0,
        )
    }
    private val problems = (1..30).map { ManifestProblem(ManifestProblem.Kind.UNKNOWN_FIELD, line = it, path = "data") }
    private val sealed = (1..30).map { SealedRow(ObjectPath.of("data", "key-$it"), "key-$it", 8) }

    private val list = hasTestTag(APPLY_LIST_TAG)
    private val problemList = hasScrollAction() and hasAnyDescendant(hasTestTag(APPLY_PROBLEMS_TITLE_TAG))
    private val sealedList = hasScrollAction() and hasAnyAncestor(hasTestTag(APPLY_SEALED_TAG))
    private val text = hasTestTag(EDITOR_LIST_TAG)

    /** The first object, which is the selected one, with these [problems] and [values]. */
    private fun with(problems: List<ManifestProblem> = emptyList(), values: List<SealedRow> = emptyList()) =
        objects.copy(
            objects = objects.objects.mapIndexed { index, item ->
                if (index ==
                    0
                ) {
                    item.copy(problems = problems, sealedValues = values)
                } else {
                    item
                }
            },
        )

    private fun rooms(state: ApplyState, vararg parts: SemanticsMatcher): List<Dp> {
        val rooms = mutableListOf<Dp>()
        val editor = SectionYamlEditor((1..200).joinToString("\n") { "key-$it: value" }, onChange = {})
        ScreenshotMatrix.renderWindow(1280, 800, content = {
            ApplyScreen(state, editor, onIntent = {}, onPaste = {}, onOpenFile = {})
        }) { parts.mapTo(rooms) { part -> endOf(part).let { it.list - it.row } } }
        return rooms
    }

    /** The text ends above the Review button, which stands in the bar's way itself. */
    @Test
    fun theLastObjectHasTheRoom() {
        val (list, text) = rooms(objects, list, text)
        // Between them is the line that closes the list off.
        assertEquals(49.dp, list)
        assertEquals(0.dp, text)
    }

    @Test
    fun theLastProblemHasItInPlaceOfTheObjects() {
        val (list, problems) = rooms(with(problems), list, problemList)
        assertEquals(0.dp, list)
        assertTrue(problems >= 48.dp, "$problems below the last problem")
    }

    @Test
    fun theSealedValuesHaveItInPlaceOfTheProblems() {
        val (list, problems, values) = rooms(with(problems, sealed), list, problemList, sealedList)
        assertEquals(0.dp, list)
        assertTrue(problems < 48.dp, "$problems below the last problem")
        assertTrue(values >= 48.dp, "$values below the sealed values")
    }

    /** A text that holds no object has no Review button under it. */
    @Test
    fun theLastLineOfATextWithoutAnObjectHasIt() {
        assertEquals(listOf(48.dp), rooms(objects.copy(objects = emptyList(), selected = null), text))
    }
}
