package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.testing.FailureSamples
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Every failure has a sentence of its own, never what `toString` prints: a database failure once read "Unexpected
 * failure: Unexpected(message=Saving the redirect failed: SQLiteException)", with two class names, which R8 renames in
 * the release. [FailureSamples] holds one of each member.
 */
class FailureSentencesTest {
    private val members: List<Class<*>> = KubeFailure::class.java.permittedSubclasses.orEmpty().toList()

    @Test
    fun theSamplesHoldEveryMember() {
        assertTrue(FailureSamples.all.all(FailureSamples::covers))
        assertTrue(members.size > 30, "the members of KubeFailure as the JVM lists them: $members")
        assertEquals(members.toSet(), FailureSamples.all.map { it::class.java }.toSet())
    }

    @Test
    fun noFailureTextShowsFieldsOrClassNames() = runComposeUiTest(testTimeout = 5.minutes) {
        val samples = FailureSamples.all
        val texts = arrayOfNulls<String>(samples.size)
        setContent { samples.forEachIndexed { index, failure -> texts[index] = failureText(failure) } }
        waitForIdle()
        val classNames = members.map { it.simpleName } + "Exception"
        samples.forEachIndexed { index, failure ->
            val text = checkNotNull(texts[index]) { "no text for $failure" }
            assertTrue(text.isNotBlank(), "$failure")
            assertTrue("(message=" !in text && "=" !in text, "$failure prints its fields: $text")
            val named = classNames.filter { Regex("""\b${Regex.escape(it)}\b""").containsMatchIn(text) }
            assertEquals(emptyList(), named, "$failure names a class: $text")
        }
    }

    @Test
    fun aDatabaseFailureSaysWhatItMeansForTheCluster() = runComposeUiTest(testTimeout = 5.minutes) {
        var saving = ""
        var reading = ""
        var unexpected = ""
        setContent {
            saving = failureText(KubeFailure.LocalData(saving = true))
            reading = failureText(KubeFailure.LocalData(saving = false))
            unexpected = failureText(KubeFailure.Unexpected("the access review failed"))
        }
        waitForIdle()
        assertEquals("pock8s could not save this on the phone. Nothing was changed on the cluster.", saving)
        assertEquals("pock8s could not read what it keeps on the phone. Try again.", reading)
        assertEquals("The access review failed.", unexpected)
        assertTrue(KubeFailure.LocalData(saving = true).saysNothingChanged())
    }

    /**
     * A changed CA is accepted on the server review. `FailureAction` opens it with the button the sentence names; a cluster's
     * settings open it too.
     */
    @Test
    fun aChangedCaPointsToTheServerReview() = runComposeUiTest(testTimeout = 5.minutes) {
        var changed = ""
        setContent { changed = failureText(FailureSamples.all.first { it is KubeFailure.CaChanged }) }
        waitForIdle()
        assertEquals(
            "The server presents another CA than the pinned one. Use Review server, compare both, and accept the new CA only " +
                "if you expected it.",
            changed,
        )
    }

    /**
     * poctos UX review, ux-3: where one of the three common failures is all a screen shows, it also says what to do. A
     * write that was not sent and every other failure keep their sentence.
     */
    @Test
    fun aWholeScreensFailureSaysWhatToDo() = runComposeUiTest(testTimeout = 5.minutes) {
        val advised = listOf(KubeFailure.Unreachable("x"), KubeFailure.Timeout, KubeFailure.Unauthorized)
        val plain = FailureSamples.all.filter { it !in advised && it !is KubeFailure.Unreachable } +
            KubeFailure.Unreachable("x", nothingSent = true)
        val advice = mutableMapOf<KubeFailure, String>()
        val sentence = mutableMapOf<KubeFailure, String>()
        setContent {
            (advised + plain).forEach {
                advice[it] = failureAdvice(it)
                sentence[it] = failureText(it)
            }
        }
        waitForIdle()
        plain.forEach { assertEquals(sentence[it], advice[it]) }
        advised.forEach { assertTrue(checkNotNull(advice[it]).startsWith(checkNotNull(sentence[it])), "${advice[it]}") }
        assertTrue("VPN" in checkNotNull(advice[advised[0]]) && "VPN" in checkNotNull(advice[advised[1]]))
        assertTrue("add it again" in checkNotNull(advice[advised[2]]))
    }

    /** A screen announces a failure's sentence only where no word of the server or of a file stands in it. */
    @Test
    fun aSentenceWithForeignWordsIsKnownAsSuch() {
        listOf(KubeFailure.Server(500, "their words"), KubeFailure.UnknownKind("their words"), KubeFailure.InvalidKubeconfig("a line"))
            .forEach { assertTrue(it.saysTheServersWords(), "$it") }
        listOf(KubeFailure.Unreachable("detail that is not shown"), KubeFailure.Timeout, KubeFailure.Unauthorized)
            .forEach { assertFalse(it.saysTheServersWords(), "$it") }
    }
}
