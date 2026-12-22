package io.github.johnnycube.pock8s.feature.settings.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.UserDescriptorFixtures
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.feature.settings.StackNavigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.input.FilePick
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M6-4 at the screen: the trust prompt is the one way to a file in use, and a new process never inherits a decision. */
@OptIn(ExperimentalCoroutinesApi::class)
class DescriptorsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val rig = DescriptorsRig()
    private val navigator = StackNavigator()
    private val scopes = mutableListOf<CoroutineScope>()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
        Dispatchers.resetMain()
    }

    /** A view model whose state is collected, as the screen does. */
    private fun viewModel(): DescriptorsViewModel {
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        scopes += scope
        val model = rig.useCases.viewModel(navigator, scope)
        scope.launch { model.state.collect {} }
        return model
    }

    private fun DescriptorsViewModel.import(text: String) = onIntent(DescriptorsIntent.Import(ScriptedPicker.of(text)))

    @Test
    fun anImportOpensTheTrustPromptAndChangesNothingUntilUse() = runTest {
        val model = viewModel()
        model.import("widget")
        val prompt = assertIs<DescriptorPrompt.Trust>(model.state.value.prompt)
        assertEquals("flux-widget", prompt.review.descriptors.single().replacesBuiltIn)
        assertEquals(listOf(DescriptorTrust.PENDING), rig.store.files.map { it.trust })
        assertTrue(rig.runtime.loads.isEmpty())
        assertEquals(
            UserDescriptorState.State.NotTrusted,
            assertIs<UserDescriptors.Listed>(model.state.value.list).files.single().descriptors.single().state,
        )

        model.onIntent(DescriptorsIntent.Trust)
        assertNull(model.state.value.prompt)
        assertEquals(DescriptorsNotice.Trusted(prompt.review.label), model.state.value.notice)
        assertEquals(listOf(prompt.review.label), rig.trusted())
        assertEquals(listOf(rig.sources()), rig.userLoads())
        assertEquals(
            listOf(SecurityEventKind.DESCRIPTOR_IMPORTED, SecurityEventKind.DESCRIPTOR_TRUSTED),
            rig.log.events.map { it.kind },
        )
    }

    @Test
    fun cancelRemovesThePendingFile() = runTest {
        val model = viewModel()
        model.import("widget")
        model.onIntent(DescriptorsIntent.Discard)
        assertNull(model.state.value.prompt)
        assertTrue(rig.store.files.isEmpty())
        assertEquals(SecurityEventKind.DESCRIPTOR_REMOVED, rig.log.events.last().kind)
        assertTrue(rig.runtime.loads.isEmpty())
    }

    /** Process death between the import and the decision: the new screen has no prompt and nothing is trusted. */
    @Test
    fun aNewProcessListsThePendingFileAndNeverTrustsIt() = runTest {
        val before = viewModel()
        before.import("widget")
        assertIs<DescriptorPrompt.Trust>(before.state.value.prompt)
        scopes.forEach { it.cancel() }

        val after = viewModel()
        assertNull(after.state.value.prompt)
        // "Use descriptor" without a prompt does nothing.
        after.onIntent(DescriptorsIntent.Trust)
        val file = assertIs<UserDescriptors.Listed>(after.state.value.list).files.single()
        assertEquals(DescriptorTrust.PENDING, file.trust)
        assertTrue(rig.runtime.loads.isEmpty())

        after.onIntent(DescriptorsIntent.Review(file.id))
        val prompt = assertIs<DescriptorPrompt.Trust>(after.state.value.prompt)
        assertEquals(file.id, prompt.review.id)
        after.onIntent(DescriptorsIntent.Trust)
        assertEquals(listOf(file.label), rig.trusted())
    }

    @Test
    fun aFileWithProblemsIsShownAndNotStored() = runTest {
        val model = viewModel()
        model.import("twice")
        val refused = assertIs<DescriptorPrompt.Refused>(model.state.value.prompt)
        assertEquals(DescriptorProblem.Code.DUPLICATE, refused.issues.single().problem.code)
        assertTrue(rig.store.files.isEmpty())
        model.onIntent(DescriptorsIntent.Discard)
        assertNull(model.state.value.prompt)
    }

    @Test
    fun aPromptWhoseEffectChangedAsksAgain() = runTest {
        val model = viewModel()
        model.import("widget")
        val first = assertIs<DescriptorPrompt.Trust>(model.state.value.prompt).review
        // Another window trusts a file of the same kind meanwhile.
        val other = viewModel()
        rig.texts.readings["widget 2"] = DescriptorTextReading.Read(listOf(UserDescriptorFixtures.tree("other")))
        other.import("widget 2")
        other.onIntent(DescriptorsIntent.Trust)

        model.onIntent(DescriptorsIntent.Trust)
        val again = assertIs<DescriptorPrompt.Trust>(model.state.value.prompt)
        assertTrue(again.changed)
        assertEquals(first.id, again.review.id)
        assertEquals(1, again.review.replaces.size)
        assertEquals(DescriptorTrust.PENDING, rig.store.files.single { it.id == first.id }.trust)
        // A second tap meant for the old prompt does nothing while the new one settles (review item 4).
        assertTrue(again.settling)
        model.onIntent(DescriptorsIntent.Trust)
        assertEquals(DescriptorTrust.PENDING, rig.store.files.single { it.id == first.id }.trust)
        advanceTimeBy(DescriptorsViewModel.SETTLE_MILLIS + 1)
        assertEquals(false, assertIs<DescriptorPrompt.Trust>(model.state.value.prompt).settling)
        model.onIntent(DescriptorsIntent.Trust)
        assertEquals(listOf(first.label), rig.trusted())
    }

    @Test
    fun removalAsksFirstThenRemovesAndLoadsWithoutIt() = runTest {
        val model = viewModel()
        model.import("widget")
        model.onIntent(DescriptorsIntent.Trust)
        val id = rig.store.files.single().id
        model.onIntent(DescriptorsIntent.AskRemove(id))
        assertEquals(id, model.state.value.removing?.id)
        model.onIntent(DescriptorsIntent.CancelRemove)
        assertEquals(1, rig.store.files.size)
        model.onIntent(DescriptorsIntent.AskRemove(id))
        model.onIntent(DescriptorsIntent.ConfirmRemove)
        assertTrue(rig.store.files.isEmpty())
        assertIs<DescriptorsNotice.Removed>(model.state.value.notice)
        assertEquals(emptyList(), rig.userLoads().last())
    }

    @Test
    fun aPickerProblemIsANotice() = runTest {
        val model = viewModel()
        model.onIntent(DescriptorsIntent.Import(ScriptedPicker(FilePick.Refused(TextRefusal.NOT_UTF8))))
        assertEquals(DescriptorsNotice.FileRefused(TextRefusal.NOT_UTF8), model.state.value.notice)
        model.onIntent(DescriptorsIntent.Import(ScriptedPicker(FilePick.Failed(FilePickFailure.TIMED_OUT))))
        assertEquals(DescriptorsNotice.FileFailed(FilePickFailure.TIMED_OUT), model.state.value.notice)
        model.onIntent(DescriptorsIntent.Import(ScriptedPicker(FilePick.Cancelled)))
        assertNull(model.state.value.notice)
        assertTrue(rig.store.files.isEmpty())
    }

    @Test
    fun aFileHandedBackWhileLockedIsNotTaken() = runTest {
        val model = viewModel()
        rig.vault.lock()
        model.import("widget")
        assertTrue(rig.store.files.isEmpty())
        assertNull(model.state.value.prompt)
    }

    @Test
    fun theSameFileTwiceIsSaid() = runTest {
        val model = viewModel()
        model.import("widget")
        model.onIntent(DescriptorsIntent.Trust)
        model.import("widget")
        assertIs<DescriptorsNotice.AlreadyInUse>(model.state.value.notice)
        assertNull(model.state.value.prompt)
    }

    @Test
    fun backClosesTheSheetFirstThenLeaves() = runTest {
        navigator.drill(Route.Settings)
        navigator.drill(Route.Descriptors)
        val model = viewModel()
        model.import("widget")
        model.onIntent(DescriptorsIntent.Back)
        assertNull(model.state.value.prompt)
        assertEquals(Route.Descriptors, navigator.stack.value.top)
        // The file stays pending, listed as not trusted.
        assertEquals(listOf(DescriptorTrust.PENDING), rig.store.files.map { it.trust })
        model.onIntent(DescriptorsIntent.Back)
        assertEquals(Route.Settings, navigator.stack.value.top)
    }

    @Test
    fun aStoredFileThatNoLongerPassesOffersOnlyItsRemoval() = runTest {
        val model = viewModel()
        model.import("widget")
        model.onIntent(DescriptorsIntent.ClosePrompt)
        val id = rig.store.files.single().id
        val problem = DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.colums", 3, listOf("columns"))
        rig.inspector.answer = DescriptorInspection.Refused(listOf(DescriptorIssue(problem, 0, "my-widget", rig.widget)))
        model.onIntent(DescriptorsIntent.Review(id))
        val prompt = assertIs<DescriptorPrompt.NoLongerValid>(model.state.value.prompt)
        assertEquals(id, prompt.file.id)
        model.onIntent(DescriptorsIntent.Discard)
        assertTrue(rig.store.files.isEmpty())
        assertNull(model.state.value.prompt)
    }

    @Test
    fun aReviewOfAFileGoneMeanwhileSaysSo() = runTest {
        val model = viewModel()
        model.onIntent(DescriptorsIntent.Review(42))
        assertEquals(DescriptorsNotice.Gone, model.state.value.notice)
        model.onIntent(DescriptorsIntent.DismissNotice)
        assertNull(model.state.value.notice)
    }

    @Test
    fun aFullListRefusesTheNextFile() = runTest {
        val model = viewModel()
        repeat(ImportDescriptorFile.MAX_FILES) { index ->
            rig.texts.readings["file $index"] = DescriptorTextReading.Read(listOf(UserDescriptorFixtures.tree("d$index", "Kind$index")))
            model.import("file $index")
            model.onIntent(DescriptorsIntent.ClosePrompt)
        }
        model.import("widget")
        assertEquals(DescriptorsNotice.TooMany(ImportDescriptorFile.MAX_FILES), model.state.value.notice)
        assertEquals(ImportDescriptorFile.MAX_FILES, rig.store.files.size)
    }

    @Test
    fun aStoreThatFailsIsANoticeAndChangesNothing() = runTest {
        val model = viewModel()
        model.import("widget")
        rig.store.failure = IllegalStateException("disk")
        model.onIntent(DescriptorsIntent.Trust)
        assertEquals(DescriptorsNotice.Failed, model.state.value.notice)
        assertEquals(listOf(DescriptorTrust.PENDING), rig.store.files.map { it.trust })
        model.onIntent(DescriptorsIntent.ClosePrompt)
        model.import("gadget")
        assertEquals(DescriptorsNotice.Failed, model.state.value.notice)
    }
}
