package io.github.johnnycube.pock8s.ui.action

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The words of a write that was not sent, as the snackbar shows them: a confirmation that lapsed before the request went
 * out says so, and a refused one keeps its own words. Every sentence names the action and the object, and the line below
 * it the cluster, so it still reads after a cluster switch and below another screen (UX review 4); none says twice that nothing was sent.
 */
@OptIn(ExperimentalTestApi::class)
class ActionNoticeTextTest {
    @Test
    fun aLapsedConfirmationSaysWhatMayHaveHappenedAndThatNothingWasSent() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.LAPSED) }
        onNodeWithText(LAPSED).assertExists()
    }

    /** A lapse before a second attempt, after the first was let go, says "not sent again" (followups 248). */
    @Test
    fun aLapseAfterAnAttemptSaysThatItWasNotSentAgain() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.LAPSED_AFTER_ATTEMPT) }
        onNodeWithText(
            "Cordon of node-1 was not sent again: the app locked or went to the background, the write window closed, or the cluster " +
                "answered too slowly before the second try.",
        ).assertExists()
        onNodeWithText(LAPSED).assertDoesNotExist()
    }

    /** The time of a success runs out by itself: said as such, not as the user's tap on Dismiss. */
    @Test
    fun aSuccessGoesByItselfWithoutSayingThatItWasDismissed() = runDesktopComposeUiTest(width = 400, height = 400) {
        val events = mutableListOf<ActionEvent>()
        val node = ObjectRef(GroupKind.NODE, null, "node-1")
        mainClock.autoAdvance = false
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                val done = ActionNotice.Done(node, StandardAction.CORDON, ActionFacts(StandardAction.CORDON), false, null)
                ActionFlowHost(ActionFlowState(notice = done), LayoutClass.COMPACT, onEvent = { events += it })
            }
        }
        mainClock.advanceTimeBy((DONE_NOTICE_SHOWN * 2).inWholeMilliseconds)
        assertEquals(1, events.count { it == ActionEvent.NoticeExpired })
        assertEquals(0, events.count { it == ActionEvent.DismissNotice })
    }

    @Test
    fun aRefusedConfirmationKeepsItsWords() = runDesktopComposeUiTest(width = 400, height = 400) {
        setContent { Notice(NotSentReason.REFUSED) }
        onNodeWithText("Cordon of node-1 was not sent: pock8s stopped it before it went out.").assertExists()
        onNodeWithText(LAPSED).assertDoesNotExist()
    }

    /**
     * A write sent once (kube-kmp 0.5.0) says what its failure means: a connect that failed sent nothing, a renewed
     * sign-in sent nothing twice, and a 429 changed nothing and names the server's wait when it gave one up to an hour.
     * A failure whose words say that nothing was changed is not prefixed with it again (B1 review): said once.
     */
    @Test
    fun aWriteSentOnceSaysWhatItsFailureMeans() = runDesktopComposeUiTest(width = 400, height = 600) {
        val failures = listOf(
            KubeFailure.Unreachable(nothingSent = true) to
                "Cordon of node-1 failed: Not sent: the cluster could not be reached. Nothing was changed; confirm again to send.",
            KubeFailure.SignInRenewed to
                "Cordon of node-1 failed: The cluster refused the sign-in, so nothing was changed and nothing was sent twice. " +
                "The sign-in is renewed now: confirm again to send.",
            KubeFailure.TooManyRequests(5, write = true) to
                "Cordon of node-1 failed: The API server is busy (429) and changed nothing. Wait 5 s, then try again.",
            KubeFailure.TooManyRequests(write = true) to
                "Cordon of node-1 failed: The API server is busy (429) and changed nothing. Try again later.",
            KubeFailure.TooManyRequests(86_400, write = true) to
                "Cordon of node-1 failed: The API server is busy (429) and changed nothing. Try again later.",
            KubeFailure.AdmissionDenied(403, "no", byWebhookOrPolicy = true) to
                "Cordon of node-1 failed: The cluster's admission control refused it (403), so nothing was changed: no",
            KubeFailure.Unreachable() to "Nothing was changed. Cordon of node-1 failed: The cluster cannot be reached.",
        )
        var shown by mutableStateOf(failures.first().first)
        setContent { Failed(shown) }
        for ((failure, words) in failures) {
            shown = failure
            waitForIdle()
            onNodeWithText(words).assertExists()
            onNodeWithText("Nothing was changed. $words").assertDoesNotExist()
        }
    }

    /** A read's 429 does not say "changed nothing" (a read changes nothing anyway), and names a wait up to an hour. */
    @Test
    fun aReadsTooManyRequestsNamesOnlyTheWait() = runDesktopComposeUiTest(width = 400, height = 400) {
        val failures = listOf(
            KubeFailure.TooManyRequests(5) to "The API server is busy (429). Wait 5 s, then try again.",
            KubeFailure.TooManyRequests(3600) to "The API server is busy (429). Wait 3600 s, then try again.",
            KubeFailure.TooManyRequests(3601) to "The API server is busy (429). Try again later.",
            KubeFailure.TooManyRequests() to "The API server is busy (429). Try again later.",
        )
        var shown by mutableStateOf(failures.first().first)
        setContent { Pock8sTheme(ThemeVariant.LIGHT) { Text(failureText(shown)) } }
        for ((failure, words) in failures) {
            shown = failure
            waitForIdle()
            onNodeWithText(words).assertExists()
        }
    }

    /** Every reason, and the pack's twin of it: the action, the object and the cluster, and one "not sent". */
    @Test
    fun everyResultNamesTheActionTheObjectAndTheCluster() = runDesktopComposeUiTest(width = 400, height = 800) {
        val profile = ClusterProfile(ClusterId("prod"), "production", "PRD", Environment.PRODUCTION, WritePolicy.OPEN)
        val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
        val standard: List<ActionNotice> = NotSentReason.entries.map { ActionNotice.NotSent(web, StandardAction.DELETE, it) } +
            ActionNotice.Done(web, StandardAction.DELETE, ActionFacts(StandardAction.DELETE), pending = false, undo = null) +
            ActionNotice.Failed(web, StandardAction.DELETE, KubeFailure.Timeout) +
            ActionNotice.Unknown(web, StandardAction.DELETE, target)
        val packs: List<PackNotice> = NotSentReason.entries.map { PackNotice.NotSent(web, "Suspend", it) } +
            PackNotice.Done(web, "Suspend", pending = false) +
            PackNotice.Gone(web, "Suspend") +
            PackNotice.Refused(web, "Suspend", PlanRefusal.NOT_OFFERED) +
            PackNotice.Failed(web, "Suspend", KubeFailure.Timeout) +
            PackNotice.Unknown(web, "Suspend", target)
        var shown by mutableStateOf<Any>(standard.first())
        setContent {
            Pock8sTheme(ThemeVariant.LIGHT) {
                when (val notice = shown) {
                    is ActionNotice ->
                        ActionFlowHost(ActionFlowState(notice = notice, cluster = profile), LayoutClass.COMPACT, onEvent = {})
                    is PackNotice ->
                        PackActionHost(PackActionState(notice = notice, cluster = profile), LayoutClass.COMPACT, onEvent = {})
                }
            }
        }
        for (notice in standard + packs) {
            shown = notice
            waitForIdle()
            val texts = onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }.joinToString(" | ") { it.text }
            assertTrue("PRD" in texts, "$notice: $texts")
            assertTrue("web" in texts, "$notice: $texts")
            assertTrue(texts.contains(if (notice is PackNotice) "suspend" else "delete", ignoreCase = true), "$notice: $texts")
            assertTrue(Regex("not sent|[Nn]othing was sent").findAll(texts).count() <= 1, "$notice: $texts")
        }
    }

    @Composable
    private fun Failed(failure: KubeFailure) = Pock8sTheme(ThemeVariant.LIGHT) {
        val notice = ActionNotice.Failed(NODE, StandardAction.CORDON, failure)
        ActionFlowHost(ActionFlowState(notice = notice), LayoutClass.COMPACT, onEvent = {})
    }

    @Composable
    private fun Notice(reason: NotSentReason) = Pock8sTheme(ThemeVariant.LIGHT) {
        ActionFlowHost(ActionFlowState(notice = ActionNotice.NotSent(NODE, StandardAction.CORDON, reason)), LayoutClass.COMPACT, onEvent = {
        })
    }

    private companion object {
        val NODE = ObjectRef(GroupKind.NODE, null, "node-1")
        const val LAPSED =
            "Cordon of node-1 was not sent: the app locked or went to the background, the write window closed, or the cluster answered " +
                "too slowly."
    }

    /** Emulator walk F7: every delete the server had not finished yet was said to wait for finalizers. */
    @Test
    fun onlyADeleteOfAnObjectWithFinalizersWaitsForThem() = runDesktopComposeUiTest(width = 400, height = 400) {
        var finalizers by mutableStateOf(false)
        setContent {
            Pock8sTheme(ThemeVariant.DARK) {
                val facts = ActionFacts(StandardAction.DELETE, hasFinalizers = finalizers)
                val pod = ObjectRef(GroupKind.POD, "shop", "web-1")
                val done = ActionNotice.Done(pod, StandardAction.DELETE, facts, pending = true, undo = null)
                ActionFlowHost(ActionFlowState(notice = done), LayoutClass.COMPACT, onEvent = {})
            }
        }
        onNodeWithText("web-1 is being deleted.").assertExists()
        finalizers = true
        waitForIdle()
        onNodeWithText("web-1 is being deleted and waits for its finalizers.").assertExists()
    }
}
