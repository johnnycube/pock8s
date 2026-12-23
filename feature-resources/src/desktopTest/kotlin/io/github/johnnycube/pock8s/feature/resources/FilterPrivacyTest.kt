package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertTrue

/** The list's filter takes names and label selectors: technical text the keyboard is asked not to suggest from or learn. */
@OptIn(ExperimentalTestApi::class)
class FilterPrivacyTest {
    @Test
    fun theFilterSitsInsideTheKeyboardPrivacy() = uiTest(compactLight) {
        val privacy = MarkingKeyboardPrivacy()
        setContent { Themed(compactLight) { privacy.Provide { FilterBar(FilterModel(), onIntent = {}) } } }
        onNode(hasTestTag(FILTER_FIELD_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG))).assertExists()
        // Names and selectors are keys, never words: the keyboard is asked for keys only.
        onNode(hasTestTag(FILTER_FIELD_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.KEYS_ONLY_TAG))).assertExists()
        assertTrue(privacy.wrapped >= 1)
    }
}
