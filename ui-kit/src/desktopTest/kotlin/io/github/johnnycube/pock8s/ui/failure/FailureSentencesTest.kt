package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.testing.FailureSamples
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
