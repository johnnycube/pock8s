package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EditorLimits
import io.github.johnnycube.pock8s.feature.detail.yaml.MaskedTokens
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The edit screen at every width, light and dark: the editor, the diff in its views, the warnings, the conflict view. */
class EditScreenshotTest {
    @Test
    fun editor() = ScreenshotMatrix.capture("edit-editor") { remember { EditFixtures.editing() }.Screen() }

    /** On a phone while typing: the target, the notices and the problems fold away, and the text gets the height. */
    @Test
    fun editorTyping() = ScreenshotMatrix.capture(
        "edit-editor-typing",
        sizes = listOf(ScreenshotSize.COMPACT),
        interact = { onNodeWithTag(EDITOR_SECTION_TAG).requestFocus() },
    ) { remember { EditFixtures.editing() }.Screen() }

    /** A Secret larger than one block: read-only lines with masked values as chips, one block open with a mark. */
    @Test
    fun sections() = ScreenshotMatrix.capture("edit-sections") {
        val editor = remember {
            SectionYamlEditor(SECRET, onChange = {}, limits = EditorLimits(sectionLines = 8)).apply {
                openAt(6)
                diagnostics = listOf(YamlDiagnostic(8, 3, blocking = true))
            }
        }
        editor.Content(Modifier.fillMaxSize())
    }

    /** An open block holding masked values: each token is a locked chip, its lock drawn in the bracket's cell (A5). */
    @Test
    fun sectionTokens() = ScreenshotMatrix.capture("edit-section-tokens", sizes = listOf(ScreenshotSize.COMPACT)) {
        val editor = remember { SectionYamlEditor(SECRET, onChange = {}, limits = EditorLimits(sectionLines = 8)).apply { openAt(11) } }
        editor.Content(Modifier.fillMaxSize())
    }

    @Test
    fun diff() = ScreenshotMatrix.capture("edit-diff") { remember { EditFixtures.diff() }.Screen() }

    @Test
    fun diffLines() = ScreenshotMatrix.capture("edit-diff-lines") { remember { EditFixtures.diff(DiffView.UNIFIED) }.Screen() }

    /** Two columns need the width of a medium window; on a compact one the lines stand in. */
    @Test
    fun diffSideBySide() = ScreenshotMatrix.capture("edit-diff-side", sizes = listOf(ScreenshotSize.MEDIUM, ScreenshotSize.EXPANDED)) {
        remember { EditFixtures.diff(DiffView.SIDE_BY_SIDE) }.Screen()
    }

    @Test
    fun warnings() = ScreenshotMatrix.capture("edit-warnings", height = 1400) { remember { EditFixtures.warnings() }.Screen() }

    @Test
    fun conflict() = ScreenshotMatrix.capture("edit-conflict", height = 1200) { remember { EditFixtures.conflict() }.Screen() }

    private companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"

        /** The [index]th masked value's token, as the gateway numbers them. */
        fun token(index: Int) = "${MaskedTokens.MARKER}$NONCE:$index${MaskedTokens.CLOSE}"

        val SECRET = buildString {
            appendLine("apiVersion: v1")
            appendLine("kind: Secret")
            appendLine("metadata:")
            appendLine("  name: db")
            appendLine("  namespace: shop")
            appendLine("  labels:")
            appendLine("    app: db")
            appendLine("    tier: backend")
            appendLine("type: Opaque")
            appendLine("data:")
            appendLine("  password: ${token(0)}")
            appendLine("  username: ${token(1)}")
            for (index in 0 until 40) appendLine("  key-$index: ${token(index + 2)}")
        }
    }
}
