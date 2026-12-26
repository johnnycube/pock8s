package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import kotlin.test.assertTrue

/** The [title] a screen shows, or says in place of what it shows, is a heading and gets the focus when the screen opens, so the shell adds none to it. */
@OptIn(ExperimentalTestApi::class)
fun assertShowsItsOwnTitle(title: String, content: @Composable () -> Unit) {
    val titles = PaneTitles()
    ScreenshotMatrix.render(
        ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
        content = { CompositionLocalProvider(LocalPaneTitles provides titles, content = content) },
    ) {
        runOnIdle { assertTrue(titles.request(), "\"$title\" takes the focus") }
        waitForIdle()
        onNode((hasText(title) or hasContentDescription(title)) and isHeading()).assertIsFocused()
    }
}
