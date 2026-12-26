package io.github.johnnycube.pock8s.feature.detail.reveal

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import io.github.johnnycube.pock8s.feature.detail.DetailArgs
import io.github.johnnycube.pock8s.feature.detail.DetailHarness
import io.github.johnnycube.pock8s.feature.detail.DetailIntent
import io.github.johnnycube.pock8s.feature.detail.DetailMessage
import io.github.johnnycube.pock8s.feature.detail.DetailViewModel
import io.github.johnnycube.pock8s.feature.detail.TreeValue
import io.github.johnnycube.pock8s.feature.detail.YamlTabState
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Showing a Secret's values on its detail: a fresh verification for exactly this Secret, each value by its own tap,
 * dropped at every end, and nowhere but the screen. Every test names a breach it keeps out.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailRevealTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val harness = DetailHarness()
    private val ticks = MutableSharedFlow<Unit>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        harness.secretValues.uid = UID
        harness.secretValues.values[PASSWORD] = PASSWORD_STORED
        harness.secretValues.values[USER] = "FAKE-test-user"
        harness.secretValues.values[CERT] = BINARY_STORED
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Its watchers wait on the clock; they run in the test's background, so the test ends without draining them. */
    private fun TestScope.detail(
        ref: ObjectRef = DetailHarness.secret,
        savedState: SavedStateHandle = SavedStateHandle(),
        detail: ObjectDetail? = secretDetail(),
    ): DetailViewModel {
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext.job))
        val viewModel = harness.viewModel(
            ref,
            dispatcher,
            DetailArgs(harness.cluster, ref),
            savedState = savedState,
            scope = scope,
            revealTicks = ticks,
        )
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        if (detail != null) harness.obj(ref).value = ObjectState.Ready(detail)
        return viewModel
    }

    private val DetailViewModel.reveal: RevealModel get() = state.value.reveal

    private fun DetailViewModel.shownText(path: ObjectPath): String? = reveal.shown[path]?.let {
        RevealedText.of(it.value, it.base64)?.shown
    }

    @Test
    fun oneVerificationForExactlyThisSecretThenOneValuePerTap() = runTest(dispatcher) {
        val viewModel = detail()
        val overview = assertNotNull(viewModel.state.value.overview)
        assertEquals(
            listOf(PASSWORD, CERT, USER),
            overview.other.mapNotNull { (it.value as? TreeValue.Hidden)?.reveal },
            "each value of data and stringData can be shown, nothing else",
        )

        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))

        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.RevealSecretValues(harness.cluster, DetailHarness.secret, UID)), harness.prompted)
        assertEquals(RevealPhase.Open, viewModel.reveal.phase)
        assertEquals(setOf(PASSWORD), viewModel.reveal.shown.keys, "the tap that asked shows its value, and only it")
        assertEquals("FAKE-test-password", viewModel.shownText(PASSWORD))
        assertEquals(listOf(PASSWORD), harness.secretValues.reads, "one read, for that value")
        assertEquals(RevealAnnouncement.VALUE_SHOWN, viewModel.reveal.announcement)

        viewModel.onIntent(DetailIntent.ShowValue(USER))
        assertEquals(setOf(PASSWORD, USER), viewModel.reveal.shown.keys)
        assertEquals(1, harness.prompted.size, "the open reveal shows the next value without a second prompt")
        assertEquals(listOf(PASSWORD, USER), harness.secretValues.reads)
        val line = harness.securityLog.events.single()
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, line.kind)
        assertEquals("shop/db", line.detail)
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /** One annotation per tap under the same reveal; `last-applied-configuration` repeats every value and has no Show. */
    @Test
    fun anAnnotationOfASecretIsShownLikeAValue() = runTest(dispatcher) {
        val note = ObjectPath.of("metadata", "annotations", "tool.example.com/note")
        harness.secretValues.values[note] = "FAKE-test-note"
        val annotations = mapOf("tool.example.com/note" to "FAKE-test-note", SecretMasking.LAST_APPLIED to "FAKE-copy")
        val plain = secretDetail()
        val metadata = fields("name" to text("db"), "annotations" to fields(*annotations.map { it.key to text(it.value) }.toTypedArray()))
        val content = FieldNode.Fields(plain.content.entries.map { if (it.name == "metadata") Field("metadata", metadata) else it })
        val viewModel = detail(detail = plain.copy(annotations = annotations, content = content))
        val overview = assertNotNull(viewModel.state.value.overview)
        assertFalse("FAKE-" in overview.toString(), "$overview")
        assertEquals(annotations.keys.sorted(), overview.annotations.map { it.first }, "every key stays visible")
        assertEquals(setOf("tool.example.com/note"), overview.revealableAnnotations.keys)
        val hidden = assertIs<TreeValue.Hidden>(overview.revealableAnnotations.values.single().value)
        assertEquals(TreeValue.Hidden("FAKE-test-note".length, note), hidden)

        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(note))
        assertEquals(1, harness.prompted.size)
        assertEquals("FAKE-test-note", viewModel.shownText(note))
        assertFalse(viewModel.reveal.shown.getValue(note).changed)
        viewModel.onIntent(DetailIntent.HideValues)
        assertTrue(viewModel.reveal.shown.isEmpty())
    }

    @Test
    fun aCancelledOrFailedPromptShowsNothingAndReadsNothing() = runTest(dispatcher) {
        harness.prompt = ReauthPrompt { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(RevealPhase.Closed, viewModel.reveal.phase)
        assertEquals(RevealNotice.Cancelled, viewModel.reveal.notice)
        assertTrue(viewModel.reveal.shown.isEmpty() && harness.secretValues.reads.isEmpty() && harness.securityLog.events.isEmpty())

        val failure = KubeFailure.Unexpected("no device credential")
        harness.prompt = ReauthPrompt { Outcome.Failure(failure) }
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(RevealNotice.Failed(failure), viewModel.reveal.notice)
        assertTrue(harness.secretValues.reads.isEmpty())
    }

    @Test
    fun showWithoutAPassedPromptShowsNothing() = runTest(dispatcher) {
        // A proof for another purpose, another Secret, or one the background revoked: no reveal, no read.
        val other = ObjectRef(GroupKind.SECRET, "shop", "api-keys")
        val proofs = listOf<(ReauthPurpose) -> ReauthPurpose>(
            { ReauthPurpose.OpenWriteWindow(harness.cluster) },
            { ReauthPurpose.RevealSecretValues(harness.cluster, other, UID) },
            { ReauthPurpose.RevealSecretValues(harness.cluster, DetailHarness.secret, "uid-of-another-object") },
        )
        val viewModel = detail()
        proofs.forEach { purposeFor ->
            harness.prompt = ReauthPrompt { asked -> Outcome.Success(harness.verifier.issue(purposeFor(asked))) }
            viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
            assertEquals(RevealNotice.NotAccepted, viewModel.reveal.notice)
        }
        harness.prompt = ReauthPrompt { asked -> Outcome.Success(harness.verifier.issue(asked)).also { harness.writeWindow.closeAll() } }
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(RevealNotice.NotAccepted, viewModel.reveal.notice, "a trip to the background during the prompt revokes the proof")
        assertTrue(viewModel.reveal.shown.isEmpty())
        assertTrue(harness.secretValues.reads.isEmpty(), "no GET without a grant")
    }

    @Test
    fun hideDropsEveryValueAndShowingAgainAsksAgain() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)

        viewModel.onIntent(DetailIntent.HideValues)

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(2, harness.prompted.size, "a new verification")
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun theLockAndTheBackgroundDropEveryValueAtOnce() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        val held = heldValue(viewModel, PASSWORD)

        harness.writeWindow.closeAll()

        assertEnded(viewModel, held, RevealEnd.LOCKED_OR_BACKGROUND)
        // After the return: still nothing, and a Show asks again.
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(2, harness.prompted.size)
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun theTwoMinutesEndTheRevealAndTheCountdownExtendsNothing() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(120, viewModel.reveal.secondsLeft)
        val held = heldValue(viewModel, PASSWORD)

        harness.time.advanceBy(100.seconds)
        ticks.emit(Unit)
        assertEquals(20, viewModel.reveal.secondsLeft)
        repeat(5) { ticks.emit(Unit) }
        assertEquals(20, viewModel.reveal.secondsLeft, "the countdown reads the grant; reading extends nothing")

        harness.time.advanceBy(20.seconds)
        advanceTimeBy(2.seconds)

        assertEnded(viewModel, held, RevealEnd.TIMED_OUT)
    }

    @Test
    fun anotherTabEndsTheReveal() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)

        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.OVERVIEW))
        assertTrue(viewModel.reveal.shown.isEmpty(), "coming back shows nothing")
    }

    @Test
    fun leavingTheScreenEndsTheReveal() = runTest(dispatcher) {
        harness.navigator.navigate(Route.Detail(harness.cluster, DetailHarness.secret))
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)

        // A drill (an owner, the editor, a list filtered by a label) puts another route on top.
        harness.navigator.drill(Route.Edit(harness.cluster, DetailHarness.secret))

        assertEnded(viewModel, held, RevealEnd.HIDDEN)
        harness.navigator.back()
        assertTrue(viewModel.reveal.shown.isEmpty(), "Back to the detail shows nothing")
    }

    @Test
    fun theRouteLeavingTheStackEndsTheReveal() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)

        ViewModelStore().apply { put("detail", viewModel) }.clear()

        assertNull(held.text(), "the grant ended with the ViewModel")
    }

    @Test
    fun nothingOfARevealIsInSavedStateAndProcessDeathShowsNothing() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = detail(savedState = saved)
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        assertEquals(setOf(PASSWORD, USER), viewModel.reveal.shown.keys)

        val stored = saved.keys().associateWith { saved.get<Any?>(it) }
        val printed = stored.toString() + stored.values.joinToString { (it as? Array<*>)?.joinToString().orEmpty() }
        assertTrue(SECRETS.none { it in printed }, "no value in saved state: $printed")
        assertTrue(stored.keys.none { "reveal" in it.lowercase() }, "no grant or reveal in saved state: ${stored.keys}")

        // After process death: a new ViewModel on the same saved state shows nothing and asks again.
        val restored = detail(savedState = saved)
        assertEquals(RevealPhase.Closed, restored.reveal.phase)
        assertTrue(restored.reveal.shown.isEmpty())
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun noValueInAnyTextOfTheStateAndTheOtherPathsStayMasked() = runTest(dispatcher) {
        harness.session.resources.yamls[DetailHarness.secret] = Outcome.Success("data:\n  password: '***'\nstringData:\n  user: '***'\n")
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))

        val state = viewModel.state.value
        assertTrue(SECRETS.none { it in state.toString() }, "no value in the state's toString")
        val overview = assertNotNull(state.overview)
        assertTrue(
            overview.other.filter {
                it.depth == 1
            }.all { it.value is TreeValue.Hidden },
            "the tree stays masked; values are drawn beside it",
        )
        // The YAML view and the editor read through their own masked paths, which a reveal does not touch. The YAML tab
        // ends the reveal, and its text is the masked one.
        viewModel.onIntent(DetailIntent.SelectTab(DetailTab.YAML))
        val yaml = assertIs<YamlTabState.Ready>(viewModel.state.value.yaml)
        assertTrue(SECRETS.none { it in yaml.text })
        assertTrue(harness.session.resources.yamlMasking.all { "data" in it.maskedFields })
    }

    @Test
    fun aValueReadAfterAChangeThePageDoesNotShowSaysSo() = runTest(dispatcher) {
        harness.secretValues.values[PASSWORD] = ROTATED_STORED
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val shown = assertNotNull(viewModel.reveal.shown[PASSWORD])
        assertTrue(shown.changed, "read after a change: the page's mask is of the old value")
        assertEquals("FAKE-rotated-test-password", viewModel.shownText(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        assertFalse(assertNotNull(viewModel.reveal.shown[USER]).changed, "a value the page's mask stands for is not marked")
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /** A rotation to another length after the read must not label the old value as the current one. */
    @Test
    fun aRotationAfterTheReadDropsTheValueAndShowReadsItAgain() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        assertFalse(assertNotNull(viewModel.reveal.shown[PASSWORD]).changed)

        harness.secretValues.values[PASSWORD] = ROTATED_STORED
        harness.obj(DetailHarness.secret).value = ObjectState.Ready(secretDetail(password = ROTATED_STORED, version = "10"))

        assertStale(viewModel, PASSWORD)
        assertStale(viewModel, USER)
        assertEquals(RevealPhase.Open, viewModel.reveal.phase, "the grant stays")
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals("FAKE-rotated-test-password", viewModel.shownText(PASSWORD))
        assertFalse(assertNotNull(viewModel.reveal.shown[PASSWORD]).changed, "read at the page it agrees with")
        assertNull(viewModel.reveal.problems[PASSWORD])
        assertEquals(1, harness.prompted.size, "Show again reads again under the same verification")
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /** 1b: a rotation to a value of the same length, which the detail's mask cannot tell, drops the value all the same. */
    @Test
    fun aSameLengthRotationAfterTheReadDropsTheValue() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(PASSWORD_STORED.length, SAME_LENGTH_STORED.length)

        harness.secretValues.values[PASSWORD] = SAME_LENGTH_STORED
        harness.obj(DetailHarness.secret).value = ObjectState.Ready(secretDetail(password = SAME_LENGTH_STORED, version = "10"))

        assertStale(viewModel, PASSWORD)
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /** 1c: the key removed after the read: the value goes, and Show again says the key is gone. */
    @Test
    fun aKeyRemovedAfterTheReadDropsTheValue() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))

        harness.secretValues.values.remove(PASSWORD)
        harness.obj(DetailHarness.secret).value = ObjectState.Ready(secretDetail(version = "10", withPassword = false))

        assertStale(viewModel, PASSWORD)
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(ValueProblem.Missing, viewModel.reveal.problems[PASSWORD])
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /**
     * A read under way when the page moves on shows nothing of it, whenever its answer comes: the version is the page's at
     * the tap, not at the answer. The same version delivered again drops nothing.
     */
    @Test
    fun aReadUnderWayWhenThePageMovesShowsNothingAndTheSameVersionDropsNothing() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        val gate = CompletableDeferred<Unit>()
        harness.secretValues.duringRead = { gate.await() }
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(setOf(PASSWORD), viewModel.reveal.reading, "the read is held")

        harness.obj(DetailHarness.secret).value = ObjectState.Ready(secretDetail(version = "10"))
        gate.complete(Unit)
        harness.secretValues.duringRead = null

        assertNull(viewModel.reveal.shown[PASSWORD], "read while the page moved on: not shown")
        assertEquals(ValueProblem.Stale, viewModel.reveal.problems[PASSWORD])
        assertStale(viewModel, USER)

        viewModel.onIntent(DetailIntent.ShowValue(USER))
        harness.obj(DetailHarness.secret).value =
            ObjectState.Ready(secretDetail(version = "10", name = "db").copy(labels = mapOf("a" to "b")))
        assertNotNull(viewModel.reveal.shown[USER], "the same version again is not a change of the Secret")
        viewModel.onIntent(DetailIntent.HideValues)
    }

    /** A grant that ran out before its end reached the screen ends as timed out, not as replaced. */
    @Test
    fun aShowOnAGrantThatRanOutEndsItAsTimedOut() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)
        // The two minutes pass on the clock; the watcher, which waits on the dispatcher, has not run yet.
        harness.time.advanceBy(121.seconds)
        val prompt = CompletableDeferred<Unit>()
        harness.prompt = ReauthPrompt {
            prompt.await()
            Outcome.Failure(KubeFailure.AuthenticationCancelled)
        }

        viewModel.onIntent(DetailIntent.ShowValue(USER))

        assertEquals(RevealPhase.Verifying, viewModel.reveal.phase)
        assertEquals(RevealNotice.Ended(RevealEnd.TIMED_OUT), viewModel.reveal.notice)
        assertNull(held.text())
        assertTrue(viewModel.reveal.shown.isEmpty())
        prompt.complete(Unit)
        assertEquals(RevealNotice.Cancelled, viewModel.reveal.notice)
    }

    private fun assertStale(viewModel: DetailViewModel, path: ObjectPath) {
        assertNull(viewModel.reveal.shown[path], "a value read before the page moved on is dropped")
        assertEquals(ValueProblem.Stale, viewModel.reveal.problems[path])
        assertFalse(viewModel.reveal.shown.values.any { it.changed }, "nothing is labelled as what the cluster holds now")
    }

    @Test
    fun aSecretMadeAgainUnderItsNameEndsTheReveal() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val held = heldValue(viewModel, PASSWORD)

        harness.obj(DetailHarness.secret).value = ObjectState.Ready(secretDetail(uid = "uid-made-again"))

        assertNull(held.text())
        assertTrue(viewModel.reveal.shown.isEmpty())
        assertEquals(RevealNotice.Replaced, viewModel.reveal.notice)
        // Showing now asks for the new object, by its uid.
        harness.secretValues.uid = "uid-made-again"
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(ReauthPurpose.RevealSecretValues(harness.cluster, DetailHarness.secret, "uid-made-again"), harness.prompted.last())
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun theGatewaySeeingAnotherUidEndsTheRevealAsReplaced() = runTest(dispatcher) {
        harness.secretValues.uid = "uid-made-again"
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(RevealNotice.Replaced, viewModel.reveal.notice)
        assertEquals(RevealPhase.Closed, viewModel.reveal.phase)
        assertTrue(viewModel.reveal.shown.isEmpty())
    }

    @Test
    fun aRevealTheLogCannotRecordShowsNothing() = runTest(dispatcher) {
        harness.securityLog.failure = IllegalStateException("disk full")
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertEquals(RevealNotice.NotRecorded, viewModel.reveal.notice)
        assertTrue(viewModel.reveal.shown.isEmpty())
        assertEquals(RevealPhase.Closed, viewModel.reveal.phase)
    }

    @Test
    fun aMissingKeyOrAFailedReadIsSaidForThatValueAndTheRevealStaysOpen() = runTest(dispatcher) {
        harness.secretValues.values.remove(USER)
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ShowValue(USER))
        assertEquals(ValueProblem.Missing, viewModel.reveal.problems[USER])
        assertEquals(RevealPhase.Open, viewModel.reveal.phase)

        val denied = KubeFailure.Unexpected("connection reset")
        harness.secretValues.result = SecretValueRead.Failed(denied)
        viewModel.onIntent(DetailIntent.ShowValue(CERT))
        assertEquals(ValueProblem.Failed(denied), viewModel.reveal.problems[CERT])
        assertEquals(setOf(PASSWORD), viewModel.reveal.shown.keys)
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun aSecondSecretNeedsItsOwnVerification() = runTest(dispatcher) {
        val first = detail()
        first.onIntent(DetailIntent.ShowValue(PASSWORD))
        val other = ObjectRef(GroupKind.SECRET, "shop", "api-keys")
        val second = detail(ref = other, detail = secretDetail(name = "api-keys", uid = "uid-api-keys"))
        harness.prompt = ReauthPrompt { Outcome.Failure(KubeFailure.AuthenticationCancelled) }

        second.onIntent(DetailIntent.ShowValue(PASSWORD))

        assertTrue(second.reveal.shown.isEmpty(), "one verification shows one Secret")
        assertEquals(listOf(PASSWORD), harness.secretValues.reads)
        first.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun aBinaryOrEmptyValueAndBase64AreDrawnAsSuch() = runTest(dispatcher) {
        harness.secretValues.values[EMPTY] = ""
        val viewModel = detail(detail = secretDetail(extra = mapOf("empty" to "")))
        viewModel.onIntent(DetailIntent.ShowValue(CERT))
        val binary = assertNotNull(RevealedText.of(assertNotNull(viewModel.reveal.shown[CERT]).value, base64 = false))
        assertTrue(binary.binary)
        assertEquals(BINARY_STORED, binary.shown, "binary as its base64")
        assertEquals(4, binary.bytes)

        viewModel.onIntent(DetailIntent.ShowValue(EMPTY))
        assertTrue(assertNotNull(RevealedText.of(assertNotNull(viewModel.reveal.shown[EMPTY]).value, base64 = false)).empty)

        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        viewModel.onIntent(DetailIntent.ToggleBase64(PASSWORD))
        assertEquals(PASSWORD_STORED, viewModel.shownText(PASSWORD), "as stored")
        viewModel.onIntent(DetailIntent.HideValues)
    }

    @Test
    fun copyIsTheWholeValueOnlyWhileTheRevealHolds() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        val shown = assertNotNull(viewModel.reveal.shown[PASSWORD])
        assertEquals("FAKE-test-password", RevealedText.whole(shown.value, shown.base64))
        viewModel.onIntent(DetailIntent.ValueCopied)
        assertEquals(DetailMessage.CopiedValue, viewModel.state.value.message)

        viewModel.onIntent(DetailIntent.HideValues)
        assertNull(RevealedText.whole(shown.value, shown.base64), "a value kept past its reveal copies nothing")
    }

    /** Regression: "Copied…" stayed after the lock had cleared the clipboard. It goes with the copy, alone. */
    @Test
    fun theCopiedNoticeGoesWhenTheCopyLeavesTheClipboard() = runTest(dispatcher) {
        val viewModel = detail()
        viewModel.onIntent(DetailIntent.ValueCopied)
        viewModel.onIntent(DetailIntent.CopyCleared)
        assertNull(viewModel.state.value.message)

        viewModel.onIntent(DetailIntent.CopiedSensitive)
        viewModel.onIntent(DetailIntent.CopyCleared)
        assertNull(viewModel.state.value.message, "the YAML's copy too")

        viewModel.onIntent(DetailIntent.Copied)
        viewModel.onIntent(DetailIntent.CopyCleared)
        assertEquals(DetailMessage.Copied, viewModel.state.value.message, "a plain copy is never cleared")
        viewModel.onIntent(DetailIntent.ValueNotCopied)
        viewModel.onIntent(DetailIntent.CopyCleared)
        assertEquals(DetailMessage.ValueNotCopied, viewModel.state.value.message)
    }

    @Test
    fun aKindOtherThanASecretOffersNoReveal() = runTest(dispatcher) {
        val config = ObjectRef(GroupKind.CONFIG_MAP, "shop", "db")
        val viewModel = detail(ref = config, detail = secretDetail().copy(ref = config))
        assertTrue(viewModel.state.value.overview!!.other.none { (it.value as? TreeValue.Hidden)?.reveal != null })
        viewModel.onIntent(DetailIntent.ShowValue(PASSWORD))
        assertTrue(harness.prompted.isEmpty())
    }

    private fun heldValue(viewModel: DetailViewModel, path: ObjectPath): RevealedValue {
        val value = assertNotNull(viewModel.reveal.shown[path]).value
        assertNotNull(value.text(), "shown while the reveal holds")
        return value
    }

    private fun assertEnded(viewModel: DetailViewModel, held: RevealedValue, reason: RevealEnd) {
        assertTrue(viewModel.reveal.shown.isEmpty(), "every value dropped")
        assertEquals(RevealPhase.Closed, viewModel.reveal.phase)
        assertEquals(RevealNotice.Ended(reason), viewModel.reveal.notice)
        assertEquals(RevealAnnouncement.HIDDEN, viewModel.reveal.announcement)
        assertNull(held.text(), "a value kept past its end shows nothing")
    }

    private companion object {
        const val UID = "uid-secret-db"

        /** Obviously fake values: `FAKE-test-password`, `FAKE-test-user`, and four bytes that are no UTF-8. */
        const val PASSWORD_STORED = "RkFLRS10ZXN0LXBhc3N3b3Jk"
        const val BINARY_STORED = "//79/A=="

        /** `FAKE-rotated-test-password`: another length. */
        const val ROTATED_STORED = "RkFLRS1yb3RhdGVkLXRlc3QtcGFzc3dvcmQ="

        /** `FAKE-test-passworx`: the same length as the first. */
        const val SAME_LENGTH_STORED = "RkFLRS10ZXN0LXBhc3N3b3J4"
        val SECRETS = listOf("FAKE-test-password", PASSWORD_STORED, "FAKE-test-user", BINARY_STORED)

        val PASSWORD = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("password")))
        val CERT = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("cert")))
        val EMPTY = ObjectPath(listOf(ObjectPath.Step.Key("data"), ObjectPath.Step.Key("empty")))
        val USER = ObjectPath(listOf(ObjectPath.Step.Key("stringData"), ObjectPath.Step.Key("user")))

        fun secretDetail(
            name: String = "db",
            uid: String = UID,
            password: String = PASSWORD_STORED,
            extra: Map<String, String> = emptyMap(),
            version: String = "9",
            withPassword: Boolean = true,
        ): ObjectDetail = Fixtures.secretDetail(name = name).copy(
            uid = uid,
            resourceVersion = version,
            annotations = emptyMap(),
            content = fields(
                "metadata" to fields("name" to text(name)),
                "type" to text("Opaque"),
                "data" to FieldNode.Fields(
                    listOfNotNull(Field("password", text(password)).takeIf { withPassword }, Field("cert", text(BINARY_STORED))) +
                        extra.map { (k, v) -> Field(k, text(v)) },
                ),
                "stringData" to fields("user" to text("FAKE-test-user")),
            ),
        )
    }
}
