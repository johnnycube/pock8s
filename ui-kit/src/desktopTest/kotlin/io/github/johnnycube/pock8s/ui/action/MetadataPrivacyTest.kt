package io.github.johnnycube.pock8s.ui.action

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertTrue

/** A label's or annotation's lines are technical text, an annotation's value a host or a token: the keyboard learns none. */
class MetadataPrivacyTest {
    @Test
    fun theLinesOfLabelsAndAnnotationsSitInsideTheKeyboardPrivacy() {
        val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        for (action in listOf(StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS)) {
            val privacy = MarkingKeyboardPrivacy()
            val step = ActionStep.MetadataInput(web, action, "team=shop", mapOf("app" to "web"), null)
            ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
                privacy.Provide { ActionFlowHost(ActionFlowState(step = step), LayoutClass.COMPACT, onEvent = {}) }
            }) {
                onNode(hasTestTag(METADATA_LINES_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)))
                    .assertExists()
                assertTrue(privacy.wrapped >= 1, "$action")
            }
        }
    }
}
