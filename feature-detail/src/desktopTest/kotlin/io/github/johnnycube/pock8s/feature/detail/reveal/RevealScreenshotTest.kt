package io.github.johnnycube.pock8s.feature.detail.reveal

import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.feature.detail.DetailHarness
import io.github.johnnycube.pock8s.feature.detail.DetailState
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/**
 * A Secret's values shown inline (M4-12) at every size and theme, at twice the font size on 320 dp, with hostile keys and
 * values, a value larger than the screen draws, and the reveal's ends. Every value is fake test data.
 */
class RevealScreenshotTest {
    /** Four values shown (text, binary, several lines, `stringData`), one still hidden, the countdown and Hide. */
    @Test
    fun valuesShown() = ScreenshotMatrix.capture("detail-secret-revealed") {
        RevealFixtures.Screen(RevealFixtures.revealed(), it.size)
    }

    @Test
    fun valuesShownLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-revealed", height = 2400) {
        RevealFixtures.Screen(RevealFixtures.revealed(), it.size)
    }

    /** Bidi overrides, zero-width and control characters in keys and values are drawn as markers, never obeyed. */
    @Test
    fun hostileKeysAndValues() = ScreenshotMatrix.capture("detail-secret-revealed-hostile", sizes = listOf(ScreenshotSize.COMPACT)) {
        RevealFixtures.Screen(RevealFixtures.revealed(RevealFixtures.hostile.keys.toList(), RevealFixtures.hostile), it.size)
    }

    @Test
    fun hostileKeysAndValuesLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-revealed-hostile", height = 2400) {
        RevealFixtures.Screen(RevealFixtures.revealed(RevealFixtures.hostile.keys.toList(), RevealFixtures.hostile), it.size)
    }

    /** A value larger than 16 KiB is drawn in part and says so; Copy takes it whole. */
    @Test
    fun largeValueShownInPart() = ScreenshotMatrix.capture("detail-secret-revealed-large", sizes = listOf(ScreenshotSize.COMPACT)) {
        RevealFixtures.Screen(large(), it.size)
    }

    @Test
    fun largeValueShownInPartLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-revealed-large", height = 2400) {
        RevealFixtures.Screen(large(), it.size)
    }

    /** A value read after a change the page does not show yet, and a key no longer in the Secret. */
    @Test
    fun changedAndMissing() = ScreenshotMatrix.capture("detail-secret-revealed-changed", sizes = listOf(ScreenshotSize.COMPACT)) {
        RevealFixtures.Screen(changed(), it.size)
    }

    @Test
    fun changedAndMissingLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-revealed-changed", height = 2400) {
        RevealFixtures.Screen(changed(), it.size)
    }

    /** The Secret changed after its values were shown: they are dropped, and each row says to show it again. */
    @Test
    fun droppedAfterTheSecretChanged() = ScreenshotMatrix.capture("detail-secret-revealed-stale", sizes = listOf(ScreenshotSize.COMPACT)) {
        RevealFixtures.Screen(stale(), it.size)
    }

    @Test
    fun droppedAfterTheSecretChangedLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-revealed-stale", height = 2400) {
        RevealFixtures.Screen(stale(), it.size)
    }

    /** Hidden when the app locked: every value masked again, and the screen says why. */
    @Test
    fun endedByTheLock() = ScreenshotMatrix.capture("detail-secret-reveal-ended", sizes = listOf(ScreenshotSize.COMPACT)) {
        RevealFixtures.Screen(locked(), it.size)
    }

    @Test
    fun endedLargeFont() = ScreenshotMatrix.captureLargeFont("detail-secret-reveal-ended", height = 1800) {
        RevealFixtures.Screen(locked(), it.size)
    }

    private fun large() = RevealFixtures.revealed(RevealFixtures.large.keys.toList(), RevealFixtures.large)

    private fun changed(): DetailState {
        val stored =
            RevealFixtures.values + (RevealFixtures.PASSWORD to RevealFixtures.b64("FAKE-rotated-test-password")) - RevealFixtures.USER
        return RevealFixtures.revealed(listOf(RevealFixtures.PASSWORD, RevealFixtures.USER), stored, page = RevealFixtures.values)
    }

    private fun stale(): DetailState {
        val rotated = RevealFixtures.values + (RevealFixtures.PASSWORD to RevealFixtures.b64("FAKE-rotated-test-password"))
        return RevealFixtures.revealed(listOf(RevealFixtures.PASSWORD, RevealFixtures.CONFIG)) { harness ->
            harness.secretValues.values.putAll(rotated)
            harness.obj(DetailHarness.secret).value = ObjectState.Ready(RevealFixtures.detail(rotated, version = "10"))
        }
    }

    private fun locked() = RevealFixtures.revealed(after = { harness -> harness.writeWindow.closeAll() })
}
