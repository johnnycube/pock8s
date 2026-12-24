package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealPhase
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A Secret's values sealed when the manifest enters the apply screen (M4-8 A6): the editor, the state, saved state and the
 * reading hold tokens, never a value; the lock drops them and the screen says so; a value is shown only after a fresh
 * verification for this manifest's Secret, one per tap, and Hide all ends it; the clipboard is offered to be cleared once.
 * A failure's message never prints a value, so a value is compared, never asserted equal.
 */
class ApplySealedTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val navigator = RecordingNavigator(Route.Home)
    private val editors = TextEditor.Companion.Factory()
    private var server = ApplyCluster()

    @AfterTest
    fun stop() = scope.cancel()

    /**
     * A test whose screen's work ends with it: a reveal left open by a defect keeps its clock running, and the test's
     * end would wait for it without end (A6 review, item 9). Cancelled first, a failed assertion fails at once.
     */
    private fun sealedTest(block: suspend TestScope.() -> Unit) = runTest(dispatcher, timeout = 30.seconds) {
        try {
            block()
        } finally {
            scope.cancel()
        }
    }

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()): ApplyViewModel =
        server.useCases.viewModel(
            ApplyArgs(server.cluster, "shop"),
            navigator,
            savedState,
            editors,
            DEBOUNCE,
            scope,
            dispatcher,
            revealTicks = emptyFlow(),
        )

    private val draft: TextEditor get() = editors.last!!
    private val ApplyViewModel.now: ApplyState get() = state.value

    private fun pasted(savedState: SavedStateHandle = SavedStateHandle()): ApplyViewModel {
        server.seals(VALUE)
        return viewModel(savedState).also { it.onIntent(ApplyIntent.Paste(SECRET)) }
    }

    @Test
    fun theEditorGetsTokensAndNothingOfAValueIsKept() = sealedTest {
        val savedState = SavedStateHandle()
        val vm = pasted(savedState)
        assertEquals(ApplyStep.Objects, vm.now.step)
        assertFalse(VALUE in draft.text)
        assertTrue("⟪masked:${ApplyCluster.NONCE}:0⟫" in draft.text)
        assertEquals(1, vm.now.sealedCount)
        assertEquals(listOf(SealedRow(PASSWORD, "password", VALUE_SIZE)), vm.now.objects.single().sealedValues)
        assertTrue(server.port.readSeals.last()?.holds() == true, "the reading has the screen's seal")
        val said = listOf(vm.now.toString(), vm.toString()) + savedState.keys().map { savedState.get<Any?>(it).toString() }
        said.forEachIndexed { at, text -> assertFalse(VALUE in text, "said text $at") }
    }

    @Test
    fun aTextThatCannotBeSealedNeverReachesTheEditor() = sealedTest {
        val problem = ManifestProblem(ManifestProblem.Kind.SECRET_NOT_SEALABLE, 6, 13, "data.password")
        server.port.sealing = { _, _ -> ManifestSealing.Refused(problem) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SECRET))
        assertEquals(ApplyNotice.NotSealable(problem), vm.now.notice)
        assertTrue(vm.now.offerClearClipboard && vm.now.clipboardRefused, "the clipboard still holds the pasted text")
        assertEquals(ApplyStep.Start, vm.now.step)
        assertNull(editors.last, "no editor got the text")
        assertTrue(server.reads.isEmpty())
        // An opened file the same.
        val picker = object : TextFilePicker {
            override suspend fun pick(
                reading: () -> Unit,
            ): FilePick = FilePick.Picked((TextIntake.check(SECRET) as TextCheck.Accepted).text)
        }
        vm.onIntent(ApplyIntent.OpenFile(picker))
        assertNull(editors.last)
    }

    @Test
    fun aSealTheDomainRefusesTakesNothing() = sealedTest {
        // Values sealed, yet the text still holds them: the domain finds no token and takes nothing.
        server.port.sealing = { text, factory ->
            ManifestSealing.Sealed(text, factory.sealed(ApplyCluster.NONCE, listOf(SealFactory.Value(PASSWORD, VALUE, quoted = true))))
        }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(SECRET))
        assertIs<ApplyNotice.SealFailed>(vm.now.notice)
        assertNull(editors.last)
    }

    @Test
    fun theLockDropsTheValuesAndTheScreenSaysSo() = sealedTest {
        val vm = pasted()
        val seal = checkNotNull(server.port.readSeals.last())
        server.vault.lock()
        assertFalse(seal.holds(), "dropped at the lock")
        assertTrue(vm.now.sealDropped)
        server.vault.unlock()
        assertTrue(vm.now.sealDropped, "never typed back: said until another text comes in")
        // A new paste takes it away.
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertFalse(vm.now.sealDropped)
        assertEquals(0, vm.now.sealedCount)
    }

    private val db = ObjectRef(GroupKind.SECRET, "shop", "db")

    private fun ApplyViewModel.assertDroppedAtTheLock(index: Int = 0) {
        assertEquals(ApplyStep.Objects, now.step, now.toString())
        assertEquals(ObjectOutcome.Kind.INVALID, now.outcome?.kind)
        assertEquals(listOf(ManifestProblem.Kind.SEALED_VALUES_DROPPED), now.outcome?.problems?.map { it.kind })
        assertEquals(index, now.outcome?.index)
    }

    /** A6 review, item 1: the lock takes the review and with it the prepared body that holds the values put back. */
    @Test
    fun theLockLeavesTheReviewAndItsBodyForGood() = sealedTest {
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        val review = assertIs<ApplyStep.Review>(vm.now.step, vm.now.toString())
        server.vault.lock()
        vm.assertDroppedAtTheLock()
        server.vault.unlock()
        vm.assertDroppedAtTheLock()
        // Nothing of the review can be confirmed after the unlock, not even with its receipt.
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        assertTrue(server.writes.sent.isEmpty())
        // Nor reviewed again: the document's values are gone.
        vm.onIntent(ApplyIntent.Review)
        assertFalse(vm.now.step is ApplyStep.Review, vm.now.toString())
    }

    @Test
    fun theLockLeavesTheWindowsQuestionAndForgetsItsDryRun() = sealedTest {
        server = ApplyCluster { it.prod.id }
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        assertEquals(ApplyStep.NeedsWindow(0), vm.now.step)
        server.vault.lock()
        vm.assertDroppedAtTheLock()
        server.vault.unlock()
        var asked = 0
        server.rig.reauth = {
            asked++
            Outcome.Failure(KubeFailure.AuthenticationCancelled)
        }
        vm.onIntent(ApplyIntent.OpenWindow)
        assertEquals(0, asked, "no window asked for a dry run the lock dropped")
        assertTrue(server.writes.dryRuns.isEmpty())
    }

    @Test
    fun theLockEndsAWindowRequestInFlightThatHoldsItsDryRun() = sealedTest {
        server = ApplyCluster { it.prod.id }
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        val answer = CompletableDeferred<Outcome<ReauthProof>>()
        val prompt = server.rig.reauth
        server.rig.reauth = { purpose ->
            answer.await()
            prompt(purpose)
        }
        vm.onIntent(ApplyIntent.OpenWindow)
        server.vault.lock()
        vm.assertDroppedAtTheLock()
        server.vault.unlock()
        answer.complete(Outcome.Failure(KubeFailure.AuthenticationCancelled))
        vm.assertDroppedAtTheLock()
        assertTrue(server.writes.dryRuns.isEmpty())
    }

    @Test
    fun theLockLeavesTheConflictAndItsBody() = sealedTest {
        server.store(db, SECRET.replace(VALUE, "b2xk"))
        server.owners[db] = listOf(FieldManagerConflict(".data.password", "helm", "Apply"))
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        assertIs<ApplyStep.Conflict>(vm.now.step, vm.now.toString())
        server.vault.lock()
        vm.assertDroppedAtTheLock()
        server.vault.unlock()
        vm.onIntent(ApplyIntent.Force)
        vm.onIntent(ApplyIntent.LeaveToOwners)
        assertEquals(1, server.writes.dryRuns.size, "only the first dry run")
    }

    @Test
    fun anApplyAnsweredAfterTheLockNeverBringsItsReviewBack() = sealedTest {
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        val review = assertIs<ApplyStep.Review>(vm.now.step, vm.now.toString())
        // The lock comes while the apply is on its way; it cannot be called back, its answer comes after.
        server.beforeApply = { scope.launch { server.vault.lock() } }
        vm.onIntent(ApplyIntent.Confirm(Confirmation.Typed("db", review.preview.receipt)))
        assertEquals(1, server.writes.sent.size, "the apply went out")
        assertTrue(vm.now.step == ApplyStep.Objects, vm.now.toString())
        // An answer that would go back to the review (a lapse, a closed window, a ticket refused) finds the values dropped.
        server.vault.unlock()
        vm.onIntent(ApplyIntent.Paste(SECRET))
        vm.onIntent(ApplyIntent.Review)
        val again = assertIs<ApplyStep.Review>(vm.now.step, vm.now.toString())
        server.applyResult = WriteResult.Lapsed
        server.beforeApply = { checkNotNull(server.port.readSeals.last()).drop() }
        vm.onIntent(ApplyIntent.Confirm(Confirmation.Typed("db", again.preview.receipt)))
        assertEquals(2, server.writes.sent.size, "the apply went out")
        vm.assertDroppedAtTheLock()
    }

    @Test
    fun replacingOrDiscardingTheTextDropsItsValues() = sealedTest {
        val vm = pasted()
        val first = checkNotNull(server.port.readSeals.last())
        vm.onIntent(ApplyIntent.Paste(SECRET))
        assertFalse(first.holds(), "the seal of the text before")
        val second = checkNotNull(server.port.readSeals.last())
        assertTrue(second.holds())
        vm.onIntent(ApplyIntent.Discard)
        assertFalse(second.holds())
    }

    @Test
    fun theClipboardIsOfferedToBeClearedOnceAfterAPasteThatHeldValues() = sealedTest {
        val vm = pasted()
        assertTrue(vm.now.offerClearClipboard)
        vm.onIntent(ApplyIntent.DismissClearClipboard)
        assertFalse(vm.now.offerClearClipboard)
        // No offer after a paste without values, nor after an opened file.
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertFalse(vm.now.offerClearClipboard)
    }

    @Test
    fun aSealedValueIsShownAfterAFreshVerificationOfThisManifestsSecret() = sealedTest {
        val vm = pasted()
        val asked = mutableListOf<ReauthPurpose>()
        val prompt = server.rig.reauth
        server.rig.reauth = { purpose ->
            asked += purpose
            prompt(purpose)
        }
        vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
        val seal = checkNotNull(server.port.readSeals.last())
        val purpose = assertIs<ReauthPurpose.RevealSecretValues>(asked.single())
        assertEquals(SecretReveals.sealedUid(seal), purpose.uid)
        assertEquals("db", purpose.ref.name)
        assertEquals(RevealPhase.Open, vm.now.reveal.phase)
        val shown = checkNotNull(vm.now.reveal.shown[PASSWORD])
        assertTrue(shown.value.text() == VALUE, "the value shown is the value sealed")
        assertEquals(SecurityEventKind.SECRET_VALUES_SHOWN, server.securityLog.events.single().kind)
        assertFalse(VALUE in vm.now.toString())
        // Hide all ends it: the value is gone.
        vm.onIntent(ApplyIntent.HideSealed)
        assertTrue(shown.value.text() == null, "the value is gone")
        assertTrue(vm.now.reveal.shown.isEmpty())
    }

    @Test
    fun aChangeOfTheTextOrTheLockEndsTheReveal() = sealedTest {
        val vm = pasted()
        vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
        val shown = checkNotNull(vm.now.reveal.shown[PASSWORD])
        draft.type(draft.text + "# note\n")
        assertTrue(shown.value.text() == null, "the value is gone")
        assertEquals(RevealPhase.Closed, vm.now.reveal.phase)
        advanceTimeBy(DEBOUNCE * 2)
        vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
        val again = checkNotNull(vm.now.reveal.shown[PASSWORD])
        server.vault.lock()
        assertTrue(again.value.text() == null, "the value is gone")
    }

    /** A6 review, item 10: Apply left by any route ends a shown value, not only Settings; a rotation does not. */
    @Test
    fun leavingApplyByAnyRouteEndsTheReveal() = sealedTest {
        val apply = Route.Apply(server.cluster, "shop")
        val leaves = mapOf<String, () -> Unit>(
            "the palette or the dock opens another screen" to { navigator.navigate(Route.Home) },
            "a cluster switch starts another stack" to { navigator.reset(Route.Home) },
            "a drill puts a route on top" to { navigator.drill(Route.Settings) },
        )
        for ((case, leave) in leaves) {
            navigator.navigate(apply)
            val vm = pasted()
            vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
            val shown = checkNotNull(vm.now.reveal.shown[PASSWORD]) { case }
            leave()
            assertTrue(shown.value.text() == null, case)
            assertTrue(vm.now.reveal.shown.isEmpty(), case)
        }
        // The same stack (a rotation keeps it) keeps the value.
        navigator.navigate(apply)
        val vm = pasted()
        vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
        val shown = checkNotNull(vm.now.reveal.shown[PASSWORD])
        navigator.navigate(apply)
        assertTrue(shown.value.text() == VALUE, "the value shown is the value sealed")
    }

    /** The gateway's sealing of a paste into the editor, scripted: each of [values] in clear becomes the next token. */
    private fun sealsInEditor(vararg values: Pair<ObjectPath, String>) {
        server.port.sealingInEditor = { text, factory, screens ->
            val fresh = values.filter { (_, value) -> value in text }
            if (fresh.isEmpty()) {
                ManifestSealing.Sealed(text, null)
            } else {
                val first = screens?.size ?: 0
                var sealedText = text
                fresh.forEachIndexed { at, (_, value) ->
                    sealedText =
                        sealedText.replace(value, "⟪masked:${ApplyCluster.NONCE}:${first + at}⟫")
                }
                val added = fresh.map { (path, value) -> SealFactory.Value(path, value, quoted = true) }
                ManifestSealing.Sealed(
                    sealedText,
                    if (screens ==
                        null
                    ) {
                        factory.sealed(ApplyCluster.NONCE, added)
                    } else {
                        factory.extended(screens, added)
                    },
                )
            }
        }
    }

    /** A6 review, item 5: a whole Secret pasted into the field is sealed before it is the editor's text or its undo. */
    @Test
    fun aSecretPastedIntoTheEditorIsSealedBeforeItIsTheText() = sealedTest {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.StartEmpty)
        sealsInEditor(PASSWORD to VALUE)
        server.sealedEntries = mapOf(0 to listOf(SealedEntry(0, PASSWORD)))
        draft.paste(SECRET)
        advanceTimeBy(DEBOUNCE * 2)
        assertEquals(SECRET, server.port.sealedInEditor.single(), "the gateway sealed the text the paste would have made")
        assertFalse(VALUE in draft.text)
        assertTrue("⟪masked:${ApplyCluster.NONCE}:0⟫" in draft.text)
        assertEquals(1, vm.now.sealedCount)
        assertEquals(listOf(SealedRow(PASSWORD, "password", VALUE_SIZE)), vm.now.objects.single().sealedValues)
        assertTrue(server.port.readSeals.last()?.holds() == true, "the reading has the new seal")
        assertTrue(vm.now.offerClearClipboard)
        // Undo goes back to the text before the paste; nothing in between held the value.
        draft.undo()
        assertEquals("", draft.text)
        assertFalse(VALUE in vm.now.toString())
    }

    @Test
    fun aValuePastedIntoASealedSecretExtendsItsSeal() = sealedTest {
        val vm = pasted()
        val first = checkNotNull(server.port.readSeals.last())
        val extra = ObjectPath.of("data", "extra")
        sealsInEditor(PASSWORD to VALUE, extra to EXTRA)
        server.sealedEntries = mapOf(0 to listOf(SealedEntry(0, PASSWORD), SealedEntry(1, extra)))
        draft.paste(draft.text + "  extra: $EXTRA\n")
        advanceTimeBy(DEBOUNCE * 2)
        assertFalse(EXTRA in draft.text)
        assertTrue("⟪masked:${ApplyCluster.NONCE}:0⟫" in draft.text, "the old token stays")
        assertTrue("⟪masked:${ApplyCluster.NONCE}:1⟫" in draft.text)
        val second = checkNotNull(server.port.readSeals.last())
        assertEquals(2, second.size)
        assertEquals(first.nonce, second.nonce)
        assertFalse(first.holds(), "the screen took the new seal and dropped the old")
        assertEquals(2, vm.now.sealedCount)
        assertEquals(listOf("password", "extra"), vm.now.objects.single().sealedValues.map { it.key })
        // Undo to the text before: its token is one of the new seal's.
        draft.undo()
        advanceTimeBy(DEBOUNCE * 2)
        assertFalse("⟪masked:${ApplyCluster.NONCE}:1⟫" in draft.text)
        assertTrue(server.port.readSeals.last() === second, "read with the new seal, which holds the old token too")
        assertTrue(second.holds())
    }

    @Test
    fun aPasteThatCannotBeSealedLeavesTheTextAsItWas() = sealedTest {
        val vm = pasted()
        val before = draft.text
        val problem = ManifestProblem(ManifestProblem.Kind.SECRET_VALUE_REFERENCED, 7, 10, "data.extra")
        server.port.sealingInEditor = { _, _, _ -> ManifestSealing.Refused(problem) }
        vm.onIntent(ApplyIntent.DismissClearClipboard)
        draft.paste(before + "  extra: *other\n")
        assertEquals(before, draft.text)
        assertEquals(ApplyNotice.NotSealable(problem), vm.now.notice)
        assertTrue(vm.now.offerClearClipboard, "the clipboard still holds what was pasted")
        // A text that changed while the paste was sealed takes nothing, and the new seal goes.
        var made: io.github.johnnycube.pock8s.domain.model.SealedValues? = null
        server.port.sealingInEditor = { text, factory, screens ->
            draft.type(draft.text + "# typed meanwhile\n")
            val added = listOf(SealFactory.Value(ObjectPath.of("data", "extra"), EXTRA, quoted = true))
            ManifestSealing.Sealed(
                text.replace(EXTRA, "⟪masked:${ApplyCluster.NONCE}:1⟫"),
                factory.extended(screens!!, added).also {
                    made =
                        it
                },
            )
        }
        draft.paste(draft.text + "  extra: $EXTRA\n")
        assertEquals(ApplyNotice.PasteOvertaken, vm.now.notice)
        assertFalse(EXTRA in draft.text)
        assertFalse(made!!.holds())
    }

    @Test
    fun aCharacterTypedIntoASecretsValueIsTakenOutAndTheUndoCut() = sealedTest {
        val vm = pasted()
        val before = draft.text
        advanceTimeBy(DEBOUNCE * 2)
        // The gateway's reading finds a value in clear in the Secret for the text with the typed character.
        server.duringRead = {
            server.problems =
                if ("x: 1" in
                    draft.text
                ) {
                    mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.SECRET_VALUES, 7, 6, "data.x")))
                } else {
                    emptyMap()
                }
        }
        draft.type(before + "  x: 1\n")
        advanceTimeBy(DEBOUNCE * 2)
        assertEquals(before, draft.text)
        assertEquals(ApplyNotice.ValueTyped, vm.now.notice)
        assertFalse(draft.canUndo, "the undo that held the character is cut")
        // A change outside a Secret's values is the user's.
        draft.type(before + "# note\n")
        advanceTimeBy(DEBOUNCE * 2)
        assertEquals(before + "# note\n", draft.text)
    }

    /**
     * A6 re-review, item 2: a reading of a text that cannot be read does not move the text a typed value goes back to.
     * A value typed together with a syntax error elsewhere is taken out once the text reads again, back to the last text
     * read whole, which never held it.
     */
    @Test
    fun aValueTypedBesideASyntaxErrorIsTakenOutOnceTheTextReadsAgain() = sealedTest {
        val vm = pasted()
        val before = draft.text
        advanceTimeBy(DEBOUNCE * 2)
        server.duringRead = {
            val text = draft.text
            server.textProblems = if ("broken: [" in text) listOf(ManifestProblem(ManifestProblem.Kind.SYNTAX, 9, 10)) else emptyList()
            server.problems =
                if ("x: 1" in text) mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.SECRET_VALUES, 7, 6, "data.x"))) else emptyMap()
        }
        draft.type(before + "  x: 1\nbroken: [\n")
        advanceTimeBy(DEBOUNCE * 2)
        assertTrue("broken: [" in draft.text, "a text that cannot be read stays as typed")
        draft.type(before + "  x: 1\n")
        advanceTimeBy(DEBOUNCE * 2)
        assertEquals(before, draft.text, "back to the last text read whole")
        assertEquals(ApplyNotice.ValueTyped, vm.now.notice)
    }

    /**
     * A6 re-review, item 5: the lock ends a paste on its way to its seal; the screen says its values went with the lock,
     * not that the text changed, and the paste never becomes the text, also after the unlock.
     */
    @Test
    fun theLockEndsAPasteOnItsWayToItsSeal() = sealedTest {
        val vm = pasted()
        val before = draft.text
        val gate = CompletableDeferred<Unit>()
        server.port.beforeSealInEditor = { gate.await() }
        sealsInEditor(PASSWORD to VALUE, ObjectPath.of("data", "extra") to EXTRA)
        draft.paste(before + "  extra: $EXTRA\n")
        assertEquals(before, draft.text)
        server.vault.lock()
        val dropped = ApplyNotice.NotSealable(ManifestProblem(ManifestProblem.Kind.SEALED_VALUES_DROPPED))
        assertEquals(dropped, vm.now.notice)
        gate.complete(Unit)
        server.vault.unlock()
        advanceTimeBy(DEBOUNCE * 2)
        assertEquals(before, draft.text)
        assertEquals(dropped, vm.now.notice)
    }

    /** Third device walk, S9: "Copied…" stayed after the lock had cleared the clipboard. It goes with the copy, alone. */
    @Test
    fun theCopiedNoticeGoesWhenTheCopyLeavesTheClipboard() = sealedTest {
        val viewModel = pasted()
        viewModel.onIntent(ApplyIntent.SealedValueCopied(true))
        assertEquals(ApplyNotice.ValueCopied, viewModel.state.value.notice)
        viewModel.onIntent(ApplyIntent.CopyCleared)
        assertNull(viewModel.state.value.notice)

        viewModel.onIntent(ApplyIntent.SealedValueCopied(false))
        viewModel.onIntent(ApplyIntent.CopyCleared)
        assertEquals(ApplyNotice.ValueNotCopied, viewModel.state.value.notice, "only the notice of a copy goes")
    }

    @Test
    fun aCancelledPromptShowsNothing() = sealedTest {
        val vm = pasted()
        server.rig.reauth = { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        vm.onIntent(ApplyIntent.ShowSealed(PASSWORD))
        assertTrue(vm.now.reveal.shown.isEmpty())
        assertTrue(server.securityLog.events.isEmpty())
    }

    private companion object {
        const val VALUE = "RkFLRS1zZWFsZWQtcGFzc3dvcmQ="

        /** `FAKE-sealed-password`, in bytes. */
        const val VALUE_SIZE = 20
        const val EXTRA = "RkFLRS1leHRyYS12YWx1ZQ=="
        val DEBOUNCE = 500.milliseconds
        val PASSWORD = ObjectPath.of("data", "password")
        val SECRET = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  password: $VALUE\n"
    }
}
