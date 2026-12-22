package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.ui.test.ExperimentalTestApi
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A1 re-review: `PlanRefusal` codes had no words. Every code has its own, in ui-kit's strings only. */
@OptIn(ExperimentalTestApi::class)
class PlanRefusalTextTest {
    @Test
    fun everyRefusalHasWordsOfItsOwn() {
        val texts = mutableListOf<String>()
        val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
        ScreenshotMatrix.render(compact, content = { _ -> PlanRefusal.entries.forEach { texts += planRefusalText(it) } }) {}
        val words = texts.take(PlanRefusal.entries.size)
        words.forEach { assertTrue(it.isNotBlank() && "%" !in it && it.endsWith("."), it) }
        assertEquals(PlanRefusal.entries.size, words.toSet().size, "every code has its own words")
        assertEquals("Actions of imported descriptors are view-only.", words[PlanRefusal.IMPORTED.ordinal])
    }
}
