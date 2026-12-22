package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.edit.TextEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextCheck
import io.github.johnnycube.pock8s.ui.input.TextFilePicker
import io.github.johnnycube.pock8s.ui.input.TextIntake
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * The apply screen up to "ready for review" (M4-8 A4a): the three ways in, the refusals, the reading and its problems,
 * the server's fields removed as one change, the default namespace, the debounced and cancelled reads, the lock, and
 * leaving with a manifest. The text never reaches saved state or a state's `toString`.
 */
class ApplyViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(dispatcher)
    private val navigator = RecordingNavigator(Route.Home)
    private val editors = TextEditor.Companion.Factory()
    private val server = ApplyCluster()

    @AfterTest
    fun stop() = scope.cancel()

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle(), namespace: String? = "shop"): ApplyViewModel =
        server.useCases.viewModel(ApplyArgs(server.cluster, namespace), navigator, savedState, editors, DEBOUNCE, scope, dispatcher)

    private val draft: TextEditor get() = editors.last!!
    private val ApplyViewModel.now: ApplyState get() = state.value

    private class Picker(val pick: FilePick) : TextFilePicker {
        var picks = 0

        override suspend fun pick(reading: () -> Unit): FilePick {
            picks++
            return pick
        }
    }

    private fun accepted(text: String) = (TextIntake.check(text) as TextCheck.Accepted).text

    @Test
    fun aPastedManifestIsReadIntoItsObjects() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(ApplyStep.Start, vm.now.step)
        assertEquals("LAB", vm.now.target?.code)

        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))

        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals(ApplyCluster.TWO, draft.text)
        assertEquals(listOf<Pair<String, String?>>(ApplyCluster.TWO to "shop"), server.reads)
        assertEquals(Reading.CURRENT, vm.now.reading)
        val (web, settings) = vm.now.objects
        assertEquals(listOf("Deployment", "web", "shop"), listOf(web.kind, web.name, web.namespace))
        assertTrue(web.fromDefault)
        assertEquals(1..6, web.lines)
        assertEquals("other", settings.namespace)
        assertTrue(settings.otherThanDefault, "in other, not in shop")
        assertEquals(listOf(ObjectStatus.NotPreviewed, ObjectStatus.NotPreviewed), vm.now.objects.map { it.status })
        assertEquals(0, vm.now.selected)
    }

    @Test
    fun anOpenedFileEntersTheSameWay() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Cancelled)))
        assertEquals(ApplyStep.Start, vm.now.step)
        assertNull(vm.editor)

        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.UNREADABLE))))
        assertEquals(ApplyNotice.FileUnreadable, vm.now.notice)
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.TIMED_OUT))))
        assertEquals(ApplyNotice.FileTimedOut, vm.now.notice)
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.BUSY))))
        assertEquals(ApplyNotice.FileBusy, vm.now.notice)
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.INTERRUPTED))))
        assertEquals(ApplyNotice.FileInterrupted, vm.now.notice)
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Refused(TextRefusal.NOT_UTF8))))
        assertEquals(ApplyNotice.Refused(TextRefusal.NOT_UTF8), vm.now.notice)
        assertNull(vm.editor)

        val picker = Picker(FilePick.Picked(accepted(ApplyCluster.THREE)))
        vm.onIntent(ApplyIntent.OpenFile(picker))
        assertEquals(1, picker.picks)
        assertEquals(ApplyCluster.THREE, draft.text)
        assertNull(vm.now.notice)
        assertEquals(listOf("shop", "shop", "shop"), vm.now.objects.map { it.namespace ?: "shop" })
        assertNull(vm.now.objects[0].namespace, "a Namespace has none")
    }

    @Test
    fun startEmptyOpensAnEmptyDocument() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.StartEmpty)
        assertEquals(ApplyStep.Objects, vm.now.step)
        assertEquals("", draft.text)
        assertEquals(emptyList(), vm.now.objects)
        draft.type(ApplyCluster.TWO)
        advanceTimeBy(DEBOUNCE + 1.milliseconds)
        assertEquals(2, vm.now.objects.size)
    }

    @Test
    fun aTooLargeOrNonTextPasteIsRefusedWithoutAQuote() = runTest(dispatcher) {
        val vm = viewModel()
        val large = "kind: ConfigMap\n" + "a".repeat(TextIntake.MAX_BYTES)
        vm.onIntent(ApplyIntent.Paste(large))
        assertEquals(ApplyNotice.Refused(TextRefusal.TOO_LARGE), vm.now.notice)
        vm.onIntent(ApplyIntent.Paste("kind: ConfigMap\u0007\n"))
        assertEquals(ApplyNotice.Refused(TextRefusal.CONTROL_CHARACTER), vm.now.notice)
        assertEquals(ApplyStep.Start, vm.now.step)
        assertNull(vm.editor, "refused text never reaches the editor")
        assertTrue(server.reads.isEmpty())
        assertFalse("ConfigMap" in vm.now.toString())
        assertFalse("ConfigMap" in ApplyIntent.Paste("kind: ConfigMap").toString())
    }

    @Test
    fun anEmptyClipboardIsANotice() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(null))
        assertEquals(ApplyNotice.ClipboardEmpty, vm.now.notice)
        vm.onIntent(ApplyIntent.DismissNotice)
        vm.onIntent(ApplyIntent.Paste(""))
        assertEquals(ApplyNotice.ClipboardEmpty, vm.now.notice)
        assertEquals(ApplyStep.Start, vm.now.step)
    }

    @Test
    fun problemsStandAtTheirLinesAndHintsDoNotCount() = runTest(dispatcher) {
        server.problems = mapOf(
            1 to listOf(
                ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 14, column = 3, path = "data.mode"),
                ManifestProblem(ManifestProblem.Kind.UNKNOWN_FIELD, line = 13, path = "data"),
            ),
        )
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(listOf(ObjectStatus.NotPreviewed, ObjectStatus.Problems(1)), vm.now.objects.map { it.status })
        assertEquals(listOf(YamlDiagnostic(14, 3, blocking = true), YamlDiagnostic(13, null, blocking = false)), draft.diagnostics)

        vm.onIntent(ApplyIntent.OpenLine(14))
        assertEquals(listOf(13), draft.edited)
    }

    @Test
    fun problemsOfTheWholeTextListNoObjectAndKeepTheTextEditable() = runTest(dispatcher) {
        server.textProblems = listOf(ManifestProblem(ManifestProblem.Kind.SYNTAX, line = 3, column = 1))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste("a: [\n"))
        assertEquals(emptyList(), vm.now.objects)
        assertEquals(server.textProblems, vm.now.textProblems)
        assertNull(vm.now.selected)
        assertEquals(listOf(YamlDiagnostic(3, 1, blocking = true)), draft.diagnostics)

        server.textProblems = emptyList()
        draft.type(ApplyCluster.TWO)
        advanceTimeBy(DEBOUNCE + 1.milliseconds)
        assertEquals(emptyList(), vm.now.textProblems)
        assertEquals(2, vm.now.objects.size)
    }

    @Test
    fun selectingAnObjectBringsItsFirstLineIntoView() = runTest(dispatcher) {
        server.problems = mapOf(2 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_OBJECT, line = 14, document = 1)))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.THREE))
        // The problem points at object 1: the screen selects it, and the editor shows its first line.
        assertEquals(1, vm.now.objects[2].problems.single().document)
        vm.onIntent(ApplyIntent.Select(1))
        assertEquals(1, vm.now.selected)
        assertEquals(listOf(5), draft.revealed)
        vm.onIntent(ApplyIntent.Next)
        vm.onIntent(ApplyIntent.Next)
        assertEquals(2, vm.now.selected, "no step past the last")
        vm.onIntent(ApplyIntent.Previous)
        assertEquals(listOf(5, 13, 5), draft.revealed)
    }

    @Test
    fun theServersFieldsGoAsOneUndoableChange() = runTest(dispatcher) {
        server.problems = mapOf(
            0 to listOf(
                ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 4, path = "metadata.uid"),
                ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 10, path = "status"),
            ),
        )
        val unplaced = listOf(ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 2, path = "metadata.annotations"))
        server.removes(ApplyCluster.SERVER_REMOVED, listOf(4..6, 10..11), unplaced)
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.SERVER))
        assertTrue(vm.now.serverFieldsFound)

        vm.onIntent(ApplyIntent.RemoveServerFields)

        assertEquals(ApplyCluster.SERVER_REMOVED, draft.text)
        assertEquals(listOf(4..6, 10..11), draft.removed)
        assertEquals(unplaced, vm.now.unplaced)
        assertEquals(ApplyNotice.ServerFieldsRemoved(2), vm.now.notice)
        assertEquals(Reading.PENDING, vm.now.reading, "the new text is read again")
        assertTrue(draft.canUndo)

        server.problems = emptyMap()
        advanceTimeBy(DEBOUNCE + 1.milliseconds)
        assertFalse(vm.now.serverFieldsFound)
        assertEquals(ApplyCluster.SERVER_REMOVED, server.reads.last().first)

        draft.undo()
        assertEquals(ApplyCluster.SERVER, draft.text)
        assertEquals(emptyList(), vm.now.unplaced)
    }

    @Test
    fun aFailedRemovalKeepsTheText() = runTest(dispatcher) {
        server.problems = mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 4, path = "metadata.uid")))
        server.port.serverFieldsRemoved = { Outcome.Failure(KubeFailure.Unreachable("down")) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.SERVER))
        vm.onIntent(ApplyIntent.RemoveServerFields)
        assertEquals(ApplyCluster.SERVER, draft.text)
        assertIs<ApplyNotice.RemoveFailed>(vm.now.notice)
    }

    @Test
    fun anotherDefaultNamespaceReadsTheTextAgain() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        vm.onIntent(ApplyIntent.ChooseNamespace(true))
        assertTrue(vm.now.choosingNamespace)
        vm.onIntent(ApplyIntent.SetNamespace("payments"))
        assertFalse(vm.now.choosingNamespace)
        assertEquals<Pair<String, String?>>(ApplyCluster.TWO to "payments", server.reads.last())
        assertEquals("payments", vm.now.objects[0].namespace)
        assertTrue(vm.now.objects[1].otherThanDefault)
        assertEquals("payments", saved.get<String>(ApplyViewModel.NAMESPACE_KEY))

        vm.onIntent(ApplyIntent.SetNamespace(null))
        assertEquals<Pair<String, String?>>(ApplyCluster.TWO to null, server.reads.last())
        assertNull(vm.now.objects[0].namespace)
        assertFalse(vm.now.objects[1].otherThanDefault, "no default to differ from")
    }

    @Test
    fun aChangeIsReadOnlyAfterTheDebounceAndNeverShownAsChecked() = runTest(dispatcher) {
        server.problems = mapOf(1 to listOf(ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 14)))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(ObjectStatus.Problems(1), vm.now.objects[1].status)

        draft.replace("mode: fast", "mode: slow")
        draft.replace("mode: slow", "mode: off")

        assertEquals(Reading.PENDING, vm.now.reading)
        assertEquals(listOf(ObjectStatus.NotPreviewed, ObjectStatus.NotPreviewed), vm.now.objects.map { it.status })
        assertTrue(vm.now.objects.all { it.problems.isEmpty() }, "no problem of the old text shown as current")
        assertEquals(emptyList(), draft.diagnostics)
        advanceTimeBy(DEBOUNCE - 1.milliseconds)
        assertEquals(1, server.reads.size, "not on every keystroke")

        advanceTimeBy(2.milliseconds)
        assertEquals(2, server.reads.size)
        assertEquals(Reading.CURRENT, vm.now.reading)
        assertEquals(ObjectStatus.Problems(1), vm.now.objects[1].status)
    }

    @Test
    fun aNewerTextOvertakesARunningRead() = runTest(dispatcher) {
        val newer = ApplyCluster.TWO.replace("replicas: 2", "replicas: 5")
        var first = true
        server.duringRead = {
            if (first) {
                first = false
                draft.type(newer)
            }
        }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))

        // The answer for the pasted text came after the change: it is not shown.
        assertEquals(Reading.PENDING, vm.now.reading)
        assertTrue(vm.now.objects.isEmpty())

        advanceTimeBy(DEBOUNCE + 1.milliseconds)
        assertEquals(listOf(ApplyCluster.TWO, newer), server.reads.map { it.first })
        assertEquals(Reading.CURRENT, vm.now.reading)
        assertEquals(2, vm.now.objects.size)
    }

    @Test
    fun aFailedReadKeepsTheTextAndTriesAgain() = runTest(dispatcher) {
        server.port.reading = { _, _ -> Outcome.Failure(KubeFailure.Unreachable("down")) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(Reading.FAILED, vm.now.reading)
        assertIs<KubeFailure.Unreachable>(vm.now.readFailure)
        assertEquals(ApplyCluster.TWO, draft.text)

        server.port.reading = { text, namespace -> Outcome.Success(server.reading(text, namespace)) }
        vm.onIntent(ApplyIntent.Retry)
        assertEquals(Reading.CURRENT, vm.now.reading)
        assertNull(vm.now.readFailure)
        assertEquals(2, vm.now.objects.size)
    }

    /** The palette opens Apply for the active cluster: one never pinned opens First connection, as a list does. */
    @Test
    fun aClusterNeverPinnedOpensItsFirstConnection() = runTest(dispatcher) {
        val untrusted = KubeFailure.TlsUntrusted(notPinnedYet = true)
        navigator.navigate(Route.Apply(server.cluster, "shop"))
        server.rig.sessions.failures[server.cluster] = untrusted
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice)
        assertEquals(listOf<Route>(Route.ServerTrust(server.cluster)), navigator.drilled)

        // Back without the pin: the paste again does not drill once more, and the notice's button opens it.
        navigator.back()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(1, navigator.drilled.size)
        vm.onIntent(ApplyIntent.Resolve(untrusted))
        assertEquals(listOf<Route>(Route.ServerTrust(server.cluster), Route.ServerTrust(server.cluster)), navigator.drilled)
    }

    @Test
    fun aReadThatNeedsTheLoginOpensIt() = runTest(dispatcher) {
        val expired = KubeFailure.LoginRequired(IdentityId("i1"))
        navigator.navigate(Route.Apply(server.cluster, "shop"))
        server.port.reading = { _, _ -> Outcome.Failure(expired) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(expired, vm.now.readFailure)
        assertEquals(listOf<Route>(Route.ClusterLogin(server.cluster)), navigator.drilled)
    }

    /**
     * The login done, the cluster is renewed and the login screen goes back to Apply: the text is read again by itself,
     * with no failure and no Log in left on screen (re-review N1).
     */
    @Test
    fun theLoginRenewsTheClusterAndTheTextIsReadAgain() = runTest(dispatcher) {
        val expired = KubeFailure.LoginRequired(IdentityId("i1"))
        navigator.navigate(Route.Apply(server.cluster, "shop"))
        server.port.reading = { _, _ -> Outcome.Failure(expired) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(Reading.FAILED, vm.now.reading)

        server.renew()
        navigator.back()
        assertEquals(Reading.CURRENT, vm.now.reading)
        assertNull(vm.now.readFailure)
        assertEquals(2, vm.now.objects.size)
        assertEquals(listOf<Route>(Route.ClusterLogin(server.cluster)), navigator.drilled)
    }

    /** Another cluster's renewal is not this one's: the failure stays, and nothing is read again. */
    @Test
    fun anotherClustersRenewalReadsNothing() = runTest(dispatcher) {
        val expired = KubeFailure.LoginRequired(IdentityId("i1"))
        server.port.reading = { _, _ -> Outcome.Failure(expired) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        val reads = server.reads.size
        server.rig.sessions.renew(listOf(ClusterId("other")))
        assertEquals(reads, server.reads.size)
        assertEquals(expired, vm.now.readFailure)
    }

    /**
     * The pin after a paste that could not be sealed: the paste was not taken and is not taken now, so the notice says to
     * paste again and no longer offers Review server, which would open a screen already done with (re-review N1).
     */
    @Test
    fun aPinAfterAFailedSealAsksForThePasteAgain() = runTest(dispatcher) {
        val untrusted = KubeFailure.TlsUntrusted(notPinnedYet = true)
        navigator.navigate(Route.Apply(server.cluster, "shop"))
        server.rig.sessions.failures[server.cluster] = untrusted
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice)

        server.rig.sessions.failures.remove(server.cluster)
        server.renew()
        navigator.back()
        assertEquals(ApplyNotice.PasteAgain, vm.now.notice)
        assertEquals(ApplyStep.Start, vm.now.step)
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertNull(vm.now.notice)
        assertEquals(Reading.CURRENT, vm.now.reading)
    }

    /**
     * Only a renewal that resolved the failure asks for the paste again: after a lock, an unlock or changed connection
     * settings the server may still be untrusted, and the notice keeps its way to the trust screen.
     */
    @Test
    fun aLockAnUnlockOrChangedSettingsKeepAFailedSealsWayToItsScreen() = runTest(dispatcher) {
        val untrusted = KubeFailure.TlsUntrusted(notPinnedYet = true)
        server.rig.sessions.failures[server.cluster] = untrusted
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice)

        server.rig.sessions.disposeAll()
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice, "a lock")
        server.rig.sessions.resume()
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice, "an unlock")
        server.renew(resolved = false)
        assertEquals(ApplyNotice.SealFailed(untrusted), vm.now.notice, "changed connection settings")

        server.rig.sessions.failures.remove(server.cluster)
        server.renew()
        assertEquals(ApplyNotice.PasteAgain, vm.now.notice, "the pin")
    }

    @Test
    fun aLockKeepsTheTextAndTheUnlockReadsAgainWithoutAFailureBetween() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        draft.replace("mode: fast", "mode: slow")

        server.vault.lock()
        advanceTimeBy(DEBOUNCE * 3)
        assertEquals(1, server.reads.size, "nothing is read while locked")
        assertEquals(Reading.PENDING, vm.now.reading)
        assertEquals(ApplyCluster.TWO.replace("mode: fast", "mode: slow"), draft.text)

        server.vault.unlock()
        runCurrent()
        assertEquals(2, server.reads.size)
        assertEquals(Reading.CURRENT, vm.now.reading)
    }

    @Test
    fun aFailureAsTheSessionClosesForTheLockIsNotShown() = runTest(dispatcher) {
        server.port.reading = { _, _ -> Outcome.Failure(KubeFailure.VaultLocked) }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        server.vault.lock()
        assertEquals(Reading.PENDING, vm.now.reading)
        assertNull(vm.now.readFailure)

        server.port.reading = { text, namespace -> Outcome.Success(server.reading(text, namespace)) }
        server.vault.unlock()
        runCurrent()
        assertEquals(Reading.CURRENT, vm.now.reading)
    }

    @Test
    fun leavingWithAManifestAsksFirst() = runTest(dispatcher) {
        navigator.drill(Route.Apply(server.cluster, "shop"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        vm.onIntent(ApplyIntent.Leave)
        assertTrue(vm.now.confirmingLeave)
        vm.onIntent(ApplyIntent.KeepEditing)
        assertFalse(vm.now.confirmingLeave)
        assertIs<Route.Apply>(navigator.stack.value.top)

        vm.onIntent(ApplyIntent.Leave)
        vm.onIntent(ApplyIntent.Discard)
        assertEquals(Route.Home, navigator.stack.value.top)
        assertEquals("", draft.text, "dropped, not kept for an undo")
        assertFalse(draft.canUndo)
    }

    @Test
    fun leavingWithoutAManifestDoesNotAsk() = runTest(dispatcher) {
        navigator.drill(Route.Apply(server.cluster, "shop"))
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Leave)
        assertFalse(vm.now.confirmingLeave)
        assertEquals(Route.Home, navigator.stack.value.top)
    }

    @Test
    fun savedStateAndStatesHoldNoText() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        server.problems = mapOf(0 to listOf(ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 4, path = "metadata.uid")))
        val vm = viewModel(saved)
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.SERVER))
        vm.onIntent(ApplyIntent.ShowList(true))
        vm.onIntent(ApplyIntent.SetNamespace("shop"))
        assertTrue(saved.keys().all { it in setOf(ApplyViewModel.OPEN_KEY, ApplyViewModel.NAMESPACE_KEY, ApplyViewModel.LIST_KEY) })
        for (key in saved.keys()) {
            val value = saved.get<Any>(key).toString()
            assertFalse("web" in value || "apps/v1" in value || "uid" in value, "$key holds $value")
        }
        val printed = vm.now.toString() + vm.now.objects.joinToString() + vm.now.step
        assertFalse("web" in printed || "Deployment" in printed || "metadata" in printed, printed)
    }

    @Test
    fun aReadingThatArrivesAfterALockIsDropped() = runTest(dispatcher) {
        val vm = viewModel()
        var first = true
        server.duringRead = {
            if (first) {
                first = false
                // The lock comes while the gateway reads: its answer is the closed session's, not the text's.
                scope.launch(start = CoroutineStart.UNDISPATCHED) { server.vault.lock() }
            }
        }
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        assertEquals(Reading.PENDING, vm.now.reading)
        assertTrue(vm.now.objects.isEmpty(), "the answer that came after the lock is not shown")

        server.vault.unlock()
        runCurrent()
        assertEquals(2, server.reads.size)
        assertEquals(Reading.CURRENT, vm.now.reading)
    }

    /**
     * U1 review: what the picker hands back reaches the screen only while the app is unlocked, as on Add cluster; only the
     * notice that a lock cut the read off passes. "Reading" while the file arrives, and one pick at a time.
     */
    @Test
    fun aFileHandedOverWhileLockedIsNotTakenAndOnlyTheInterruptedNoticePasses() = runTest(dispatcher) {
        val delivered = CompletableDeferred<FilePick>()
        val picker = object : TextFilePicker {
            override suspend fun pick(reading: () -> Unit): FilePick {
                reading()
                return delivered.await()
            }
        }
        val vm = viewModel()
        vm.onIntent(ApplyIntent.OpenFile(picker))
        assertTrue(vm.now.readingFile, "the screen says a file is being read")
        val second = Picker(FilePick.Picked(accepted(ApplyCluster.THREE)))
        vm.onIntent(ApplyIntent.OpenFile(second))
        assertEquals(0, second.picks, "one pick at a time")
        server.vault.lock()
        delivered.complete(FilePick.Picked(accepted(ApplyCluster.TWO)))
        runCurrent()
        assertFalse(vm.now.readingFile)
        server.vault.unlock()
        runCurrent()
        advanceTimeBy(DEBOUNCE * 3)
        assertNull(editors.last, "handed over while locked: never taken")
        assertTrue(server.reads.isEmpty())
        assertNull(vm.now.notice)

        server.vault.lock()
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.TIMED_OUT))))
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Refused(TextRefusal.NOT_UTF8))))
        assertNull(vm.now.notice, "nothing of a pick reaches the screen while locked")
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Failed(FilePickFailure.INTERRUPTED))))
        assertEquals(ApplyNotice.FileInterrupted, vm.now.notice)
        server.vault.unlock()
        runCurrent()
        assertNull(editors.last)

        // Unlocked, the file is taken.
        vm.onIntent(ApplyIntent.OpenFile(second))
        assertEquals(1, second.picks)
        assertEquals(ApplyCluster.THREE, draft.text)
    }

    @Test
    fun anEmptyDocumentIsNotReportedAsLost() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val vm = viewModel(saved)
        vm.onIntent(ApplyIntent.StartEmpty)
        assertEquals(ApplyStep.Start, viewModel(saved).now.step, "nothing typed, nothing lost")

        draft.type("kind: ConfigMap\n")
        assertEquals(ApplyStep.NotStored, viewModel(saved).now.step)
        draft.type("")
        assertEquals(ApplyStep.Start, viewModel(saved).now.step)
    }

    @Test
    fun replacingAManifestAsksFirstAndGoesThroughTheIntake() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onIntent(ApplyIntent.Paste(ApplyCluster.TWO))
        vm.onIntent(ApplyIntent.AskReplace(ReplaceSource.CLIPBOARD))
        assertEquals(ReplaceSource.CLIPBOARD, vm.now.confirmingReplace)
        vm.onIntent(ApplyIntent.KeepEditing)
        assertNull(vm.now.confirmingReplace)
        assertEquals(ApplyCluster.TWO, draft.text)

        vm.onIntent(ApplyIntent.AskReplace(ReplaceSource.FILE))
        vm.onIntent(ApplyIntent.OpenFile(Picker(FilePick.Picked(accepted(ApplyCluster.THREE)))))
        assertNull(vm.now.confirmingReplace)
        assertEquals(ApplyCluster.THREE, draft.text)
        assertEquals(3, vm.now.objects.size)

        vm.onIntent(ApplyIntent.Paste("kind: ConfigMap\u0007\n"))
        assertEquals(ApplyCluster.THREE, draft.text, "a refused text replaces nothing")

        // An accepted paste over the text: through the intake (a BOM dropped), read anew, no undo into the old text.
        vm.onIntent(ApplyIntent.AskReplace(ReplaceSource.CLIPBOARD))
        vm.onIntent(ApplyIntent.Paste("\uFEFF" + ApplyCluster.TWO))
        assertNull(vm.now.confirmingReplace)
        assertEquals(ApplyCluster.TWO, draft.text)
        assertFalse(draft.canUndo, "the replaced text is gone")
        assertEquals(ApplyCluster.TWO to "shop", server.reads.last())
        assertEquals(listOf("web", "settings"), vm.now.objects.map { it.name })
    }

    @Test
    fun aStatesTextIsNeverPrinted() {
        val problem = ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 4, path = "metadata.secretish")
        val state = ApplyState(
            step = ApplyStep.Objects,
            defaultNamespace = "tenant-ns",
            objects = listOf(
                ManifestObject(0, "Deployment", "web-secretish", "tenant-ns", true, false, 1..6, ObjectStatus.Problems(1), listOf(problem)),
            ),
            textProblems = listOf(problem),
            unplaced = listOf(problem),
            readFailure = KubeFailure.Unreachable("host-secretish"),
        )
        val printed = state.toString() + state.objects.single().toString()
        for (word in listOf("secretish", "tenant-ns", "web", "Deployment", "metadata")) assertFalse(word in printed, printed)
    }

    @Test
    fun theNamespacePickerListsFavouritesAndRecentsFirst() {
        val choices = NamespaceChoices(
            names = listOf("alpha", "beta", "gamma", "shop"),
            source = NamespaceSource.LISTED,
            current = null,
            previous = null,
            favourites = listOf("shop"),
            recents = listOf("gamma", "shop"),
            manualEntry = false,
        )
        assertEquals(listOf("shop", "gamma", "alpha", "beta"), pickerNames(choices, ""))
        assertEquals(listOf("gamma", "alpha"), pickerNames(choices, "a").take(2))
        assertEquals(emptyList(), pickerNames(null, ""))
    }

    private companion object {
        val DEBOUNCE = 500.milliseconds
    }
}
