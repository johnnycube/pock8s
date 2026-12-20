package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test

/** The Licences screens at compact, medium and expanded width in light and dark, and with large text. */
class LicencesScreenshotTest {
    @Test
    fun list() = ScreenshotMatrix.capture("licences", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM)) {
        LicencesScreen(sampleList(), onIntent = {})
    }

    /** Compact and medium show the text on its own; expanded shows it beside the list, as the shell does. */
    @Test
    fun text() = ScreenshotMatrix.capture("licences-text", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM)) {
        LicenceTextScreen(sampleText("okhttp"), onIntent = {})
    }

    @Test
    fun besideTheList() = ScreenshotMatrix.capture("licences-pane", sizes = listOf(ScreenshotSize.EXPANDED)) {
        TwoPanes("atkinson-next")
    }

    @Test
    fun unavailable() = ScreenshotMatrix.capture("licences-unavailable", sizes = listOf(ScreenshotSize.COMPACT)) {
        LicencesScreen(LicencesState(LicenceList.Unavailable), onIntent = {})
    }

    @Test
    fun textMissing() = ScreenshotMatrix.capture("licences-text-missing", sizes = listOf(ScreenshotSize.COMPACT)) {
        LicenceTextScreen(
            LicenceTextState.Ready(
                SampleEntries[1],
                listOf(LicenceBody("AtkinsonHyperlegibleNext-OFL.txt", null)),
            ),
            onIntent = {
            },
        )
    }

    /** Font scale 2 at 320 dp: the list and the text wrap, nothing is cut. */
    @Test
    fun largeFontList() = ScreenshotMatrix.captureLargeFont("licences", height = 2300) { LicencesScreen(sampleList(), onIntent = {}) }

    @Test
    fun largeFontText() = ScreenshotMatrix.captureLargeFont("licences-text", height = 2400) {
        LicenceTextScreen(sampleText("okhttp"), onIntent = {})
    }
}

@Composable
private fun TwoPanes(selected: String) {
    Row {
        Box(Modifier.weight(0.4f).fillMaxHeight()) { LicencesScreen(sampleList(selected), onIntent = {}) }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Pock8sTheme.colors.line))
        Box(Modifier.weight(0.6f).fillMaxHeight()) { LicenceTextScreen(sampleText(selected), onIntent = {}) }
    }
}
