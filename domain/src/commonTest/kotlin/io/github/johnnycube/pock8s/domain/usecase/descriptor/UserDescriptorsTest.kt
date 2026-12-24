package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortConflict
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorInspector
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.FakeUserDescriptorStore
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.UserDescriptorFixtures.tree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M6-4: an imported descriptor applies only after the trust prompt; nothing else stores, trusts or loads one. */
class UserDescriptorsTest {
    private val widget = GroupKind("example.com", "Widget")
    private val gadget = GroupKind("example.com", "Gadget")
    private val texts = FakeDescriptorTexts(
        mutableMapOf(
            "widget" to DescriptorTextReading.Read(listOf(tree("my-widget"))),
            "widget v2" to DescriptorTextReading.Read(listOf(tree("my-widget-2"))),
            "both" to DescriptorTextReading.Read(listOf(tree("my-widget"), tree("my-gadget", "Gadget"))),
            "gadget" to DescriptorTextReading.Read(listOf(tree("my-gadget", "Gadget"))),
            "twice" to DescriptorTextReading.Read(listOf(tree("a"), tree("b"))),
            "seventeen" to DescriptorTextReading.Read(List(17) { tree("d$it", "K$it") }),
            "empty" to DescriptorTextReading.Read(emptyList()),
            "bad yaml" to DescriptorTextReading.Refused(DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 3)),
        ),
    )
    private val inspector = FakeDescriptorInspector()
    private val builtIn = ComfortEntry(widget, "flux-widget", DescriptorOrigin.BUILT_IN, "flux")
    private val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(builtIn), revision = 1))
    private val log = FakeSecurityLog()
    private val store = FakeUserDescriptorStore(log = log)
    private val time = TestTime()
    private val reload = ReloadDescriptors(store, LoadDescriptors(texts, FakeDescriptorPacks(), runtime), Dispatchers.Unconfined)
    private val import = ImportDescriptorFile(texts, inspector, FakeSha256, store, runtime, time)
    private val review = ReviewStoredDescriptor(texts, inspector, FakeSha256, store, runtime)
    private val trust = TrustDescriptor(review, store, reload, time)
    private val remove = RemoveDescriptor(store, reload, time)

    private fun observe() = ObserveUserDescriptors(store, runtime, reload)()

    private fun sourceOf(review: DescriptorReview) = StoredDescriptor.sourceOf(review.sha256)

    private suspend fun imported(text: String): DescriptorReview = assertIs<ImportOutcome.Review>(import(text)).review

    private fun userLoads(): List<List<String>> = runtime.loads.map { load -> load.user.map(SourcedTree::source) }

    @Test
    fun anImportIsStoredNotTrustedLoggedAndChangesNothing() = runTest {
        val review = imported("widget")
        val stored = store.files.single()
        assertEquals(DescriptorTrust.PENDING, stored.trust)
        assertEquals(listOf(DescribedKind("my-widget", widget)), stored.describes)
        assertEquals("widget", stored.text)
        assertEquals(stored.label, review.label)
        assertTrue(runtime.loads.isEmpty(), "an import loads nothing")
        val line = log.events.single()
        assertEquals(SecurityEventKind.DESCRIPTOR_IMPORTED, line.kind)
        assertEquals("${stored.sha256}: my-widget (example.com/Widget); not trusted yet", line.detail)
        // The prompt names the built-in descriptor it would turn off.
        assertEquals("flux-widget", review.descriptors.single().replacesBuiltIn)
    }

    @Test
    fun aFileThatDoesNotPassIsNeverStored() = runTest {
        val syntax = assertIs<ImportOutcome.Refused>(import("bad yaml"))
        assertEquals(listOf(DescriptorIssue(DescriptorProblem(DescriptorProblem.Code.YAML_SYNTAX, line = 3))), syntax.issues)
        assertEquals(DescriptorProblem.Code.TOO_MANY, assertIs<ImportOutcome.Refused>(import("seventeen")).issues.single().problem.code)
        assertEquals(DescriptorProblem.Code.AT_LEAST_ONE, assertIs<ImportOutcome.Refused>(import("empty")).issues.single().problem.code)
        val twice = assertIs<ImportOutcome.Refused>(import("twice")).issues.single()
        assertEquals(DescriptorProblem.Code.DUPLICATE, twice.problem.code)
        assertEquals(1, twice.document)
        val big = assertIs<ImportOutcome.Refused>(import("x".repeat(DescriptorFileReader.MAX_BYTES + 1))).issues.single()
        assertEquals(DescriptorIssue(DescriptorProblem(DescriptorProblem.Code.TEXT_TOO_LARGE, args = listOf("256"))), big)
        val parser = DescriptorIssue(DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.colums", 7, listOf("columns")), 0, "w")
        inspector.answer = DescriptorInspection.Refused(listOf(parser))
        assertEquals(listOf(parser), assertIs<ImportOutcome.Refused>(import("widget")).issues)
        assertTrue(store.files.isEmpty())
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun aReaderOrInspectorThatThrowsIsTheFilesProblem() = runTest {
        val throwing = ImportDescriptorFile({ error("boom") }, inspector, FakeSha256, store, runtime, time)
        assertEquals(DescriptorProblem.Code.COULD_NOT_READ, assertIs<ImportOutcome.Refused>(throwing("x")).issues.single().problem.code)
        assertTrue(store.files.isEmpty())
    }

    @Test
    fun trustLoadsExactlyThatFileAndLogsIt() = runTest {
        val review = imported("widget")
        assertEquals(TrustOutcome.Trusted, trust(review))
        assertEquals(DescriptorTrust.TRUSTED, store.files.single().trust)
        assertEquals(time.now(), store.files.single().trustedAt)
        assertEquals(listOf(listOf(sourceOf(review))), userLoads())
        val line = log.events.last()
        assertEquals(SecurityEventKind.DESCRIPTOR_TRUSTED, line.kind)
        assertEquals("${review.sha256}: my-widget (example.com/Widget); replaces built-in flux-widget", line.detail)
    }

    /** Process death between the import and the prompt: the pending file stays pending and never loads. */
    @Test
    fun aPendingFileNeverLoadsAfterARestart() = runTest {
        val review = imported("widget")
        assertTrue(reload())
        assertEquals(listOf(emptyList<String>()), userLoads())
        // The prompt is read again from the stored bytes, the same as before.
        assertEquals(StoredReview.Review(review), this@UserDescriptorsTest.review(review.id))
    }

    @Test
    fun theSameBytesAgainShowTheSamePromptWithoutASecondLine() = runTest {
        val first = imported("widget")
        assertEquals(first, imported("widget"))
        assertEquals(1, log.events.size)
        trust(first)
        assertEquals(ImportOutcome.AlreadyTrusted(first.label), import("widget"))
    }

    @Test
    fun aChangedFileAsksAgainAndReplacesTheOldOneOnlyWhenTrusted() = runTest {
        val old = imported("widget")
        trust(old)
        val new = imported("widget v2")
        assertEquals(listOf(ReplacedImport(old.id, old.label, listOf(DescribedKind("my-widget", widget)))), new.replaces)
        // Before the trust the old file is the one in use.
        assertEquals(listOf(DescriptorTrust.TRUSTED, DescriptorTrust.PENDING), store.files.map { it.trust })
        assertEquals(listOf(listOf(sourceOf(old))), userLoads())
        assertEquals(TrustOutcome.Trusted, trust(new))
        assertEquals(listOf(new.id), store.files.map { it.id })
        assertEquals(listOf(sourceOf(old)), userLoads()[0])
        assertEquals(listOf(sourceOf(new)), userLoads()[1])
        val removed = log.events.single { it.kind == SecurityEventKind.DESCRIPTOR_REMOVED }
        assertEquals("${old.sha256}: my-widget (example.com/Widget); replaced by ${sourceOf(new)}", removed.detail)
    }

    @Test
    fun aTrustOfAReviewThatNoLongerHoldsChangesNothing() = runTest {
        val widgetFile = imported("widget")
        val both = imported("both")
        // Another file of the same kind was trusted meanwhile: what "both" does is no longer what its prompt said.
        trust(widgetFile)
        val changed = assertIs<TrustOutcome.Changed>(trust(both))
        assertEquals(listOf(widgetFile.id), changed.review.replaces.map { it.id })
        assertEquals(DescriptorTrust.PENDING, store.files.single { it.id == both.id }.trust)
        assertEquals(TrustOutcome.Trusted, trust(changed.review))
    }

    @Test
    fun aRemovedOrTrustedFileCannotBeTrusted() = runTest {
        val review = imported("widget")
        trust(review)
        assertEquals(TrustOutcome.Gone, trust(review))
        remove(review.id)
        assertEquals(TrustOutcome.Gone, trust(review))
        assertEquals(StoredReview.Gone, this@UserDescriptorsTest.review(review.id))
    }

    @Test
    fun aLineTheLogCannotTakeLeavesEverythingAsItWas() = runTest {
        log.failure = IllegalStateException("disk full")
        assertEquals(ImportOutcome.Failed, import("widget"))
        assertTrue(store.files.isEmpty())
        log.failure = null
        val review = imported("widget")
        log.failure = IllegalStateException("disk full")
        assertEquals(TrustOutcome.Failed, trust(review))
        assertEquals(DescriptorTrust.PENDING, store.files.single().trust)
        assertEquals(false, remove(review.id))
        assertEquals(1, store.files.size)
        assertTrue(runtime.loads.isEmpty())
    }

    @Test
    fun removalOfATrustedFileBringsTheBuiltInBack() = runTest {
        val review = imported("widget")
        trust(review)
        assertTrue(remove(review.id))
        assertTrue(store.files.isEmpty())
        assertEquals(listOf(listOf(sourceOf(review)), emptyList()), userLoads())
        assertEquals(SecurityEventKind.DESCRIPTOR_REMOVED, log.events.last().kind)
    }

    @Test
    fun cancellingAPromptRemovesThePendingFileWithoutALoad() = runTest {
        val review = imported("gadget")
        assertTrue(remove(review.id))
        assertTrue(store.files.isEmpty())
        assertTrue(runtime.loads.isEmpty())
        assertEquals("${review.sha256}: my-gadget (example.com/Gadget); not trusted yet", log.events.last().detail)
    }

    @Test
    fun theNumberOfFilesIsBounded() = runTest {
        repeat(ImportDescriptorFile.MAX_FILES) { index ->
            texts.readings["file $index"] = DescriptorTextReading.Read(listOf(tree("f$index", "K$index")))
            imported("file $index")
        }
        assertEquals(ImportOutcome.TooMany(ImportDescriptorFile.MAX_FILES), import("gadget"))
    }

    @Test
    fun aStoreThatFailsIsSaid() = runTest {
        store.failure = IllegalStateException("closed")
        assertEquals(ImportOutcome.Failed, import("widget"))
        assertEquals(StoredReview.Failed, review(1))
        assertEquals(false, reload())
        // The packs load alone.
        assertEquals(listOf(emptyList<String>()), userLoads())
    }

    @Test
    fun theListSaysWhatEachDescriptorDoes() = runTest {
        val pending = imported("gadget")
        val trusted = imported("widget")
        trust(trusted)
        val inUse = ComfortEntry(widget, "my-widget", DescriptorOrigin.USER, sourceOf(trusted), replacesBuiltIn = "flux-widget")
        runtime.publish(ComfortCatalog(listOf(inUse), revision = 2))
        val listed = assertIs<UserDescriptors.Listed>(observe().first())
        assertEquals(
            listOf(UserDescriptorState.State.NotTrusted),
            listed.files.single { it.id == pending.id }.descriptors.map { it.state },
        )
        assertEquals(
            listOf(UserDescriptorState.State.InUse("flux-widget")),
            listed.files.single { it.id == trusted.id }.descriptors.map { it.state },
        )
        val broken =
            BrokenDescriptor(
                DescriptorOrigin.USER,
                sourceOf(trusted),
                0,
                "my-widget",
                widget,
                DescriptorProblem(DescriptorProblem.Code.RISK),
            )
        runtime.publish(ComfortCatalog(broken = listOf(broken), revision = 3))
        assertEquals(
            UserDescriptorState.State.Broken(broken.problem),
            assertIs<UserDescriptors.Listed>(observe().first()).files.last().descriptors.single().state,
        )
        runtime.publish(
            ComfortCatalog(
                conflicts = listOf(ComfortConflict(widget, "my-widget", DescriptorOrigin.USER, sourceOf(trusted))),
                revision = 4,
            ),
        )
        assertEquals(
            UserDescriptorState.State.Conflict,
            assertIs<UserDescriptors.Listed>(observe().first()).files.last().descriptors.single().state,
        )
        runtime.publish(ComfortCatalog(revision = 5))
        assertEquals(
            UserDescriptorState.State.Loading,
            assertIs<UserDescriptors.Listed>(observe().first()).files.last().descriptors.single().state,
        )
        store.failure = IllegalStateException("closed")
        assertEquals(UserDescriptors.Unavailable, observe().first())
    }

    @Test
    fun aUserDescriptorReplacingTheBuiltInStillNamesItInTheNextPrompt() = runTest {
        runtime.publish(
            ComfortCatalog(listOf(ComfortEntry(widget, "mine", DescriptorOrigin.USER, "sha256:x", replacesBuiltIn = "flux-widget"))),
        )
        assertEquals("flux-widget", imported("widget").descriptors.single().replacesBuiltIn)
        val brokenPack =
            BrokenDescriptor(DescriptorOrigin.BUILT_IN, "flux", 0, "flux-gadget", gadget, DescriptorProblem(DescriptorProblem.Code.RISK))
        runtime.publish(ComfortCatalog(broken = listOf(brokenPack)))
        assertEquals("flux-gadget", imported("gadget").descriptors.single().replacesBuiltIn)
        runtime.publish(ComfortCatalog())
        assertNull(imported("both").descriptors.first().replacesBuiltIn)
    }

    @Test
    fun aStoredDescriptorNeverPrintsItsText() {
        val stored = StoredDescriptor(1, "ab".repeat(32), "secret-looking text", 19, time.now(), DescriptorTrust.PENDING)
        assertEquals("StoredDescriptor(1, sha256:abababababababab, PENDING, 19 bytes)", stored.toString())
    }

    /**
     * Review item 1: two files whose hashes share the shown digits. Everything matches on the whole hash, so neither wears
     * the other's state, and the prompt of the second says that its short name is taken.
     */
    @Test
    fun twoFilesSharingTheShortNameAreToldApartByTheWholeHash() = runTest {
        val prefix = "5d".repeat(StoredDescriptor.LABEL_DIGITS / 2)
        val hashes = mapOf("widget" to prefix + "01".repeat(24), "gadget" to prefix + "02".repeat(24))
        val sha = Sha256 { input -> hexBytes(hashes.getValue(input.decodeToString())) }
        val importing = ImportDescriptorFile(texts, inspector, sha, store, runtime, time)
        val reviewing = ReviewStoredDescriptor(texts, inspector, sha, store, runtime)
        val trusting = TrustDescriptor(reviewing, store, reload, time)
        val widgetFile = assertIs<ImportOutcome.Review>(importing("widget")).review
        assertEquals(false, widgetFile.labelShared)
        trusting(widgetFile)
        val gadgetFile = assertIs<ImportOutcome.Review>(importing("gadget")).review
        assertEquals(widgetFile.label, gadgetFile.label)
        assertTrue(gadgetFile.labelShared, "the prompt says the short name is taken")
        assertTrue(gadgetFile.replaces.isEmpty(), "another kind: nothing replaced")
        // The catalog holds the widget file only: the gadget file, of the same short name, is not in use.
        runtime.publish(
            ComfortCatalog(listOf(ComfortEntry(widget, "my-widget", DescriptorOrigin.USER, sourceOf(widgetFile))), revision = 2),
        )
        val listed = assertIs<UserDescriptors.Listed>(observe().first())
        assertEquals(UserDescriptorState.State.InUse(null), listed.files.single { it.id == widgetFile.id }.descriptors.single().state)
        assertEquals(UserDescriptorState.State.NotTrusted, listed.files.single { it.id == gadgetFile.id }.descriptors.single().state)
    }

    /** Review item 2: two trusts for one kind at once leave exactly one trusted file; the other prompt asks again. */
    @Test
    fun twoTrustsForOneKindAtOnceLeaveOne() = runTest {
        val first = imported("widget")
        val second = imported("widget v2")
        val gate = CompletableDeferred<Unit>()
        store.duringTrust = { gate.await() }
        val a = async { trust(first) }
        val b = async { trust(second) }
        testScheduler.runCurrent()
        store.duringTrust = null
        gate.complete(Unit)
        val outcomes = listOf(a.await(), b.await())
        assertEquals(1, outcomes.count { it == TrustOutcome.Trusted })
        assertIs<TrustOutcome.Changed>(outcomes.single { it != TrustOutcome.Trusted })
        assertEquals(1, store.files.count { it.trust == DescriptorTrust.TRUSTED })
        assertEquals(1, log.events.count { it.kind == SecurityEventKind.DESCRIPTOR_TRUSTED })
    }

    /** Review item 6: a load that could not read the store says so for every trusted file, never "loading" for ever. */
    @Test
    fun aLoadThatCouldNotReadTheFilesIsSaid() = runTest {
        val review = imported("widget")
        trust(review)
        val unreadable = object : UserDescriptorStore by store {
            override suspend fun all(): List<StoredDescriptor> = error("closed")
        }
        val failing = ReloadDescriptors(unreadable, LoadDescriptors(texts, FakeDescriptorPacks(), runtime), Dispatchers.Unconfined)
        assertEquals(false, failing())
        assertEquals(ReloadDescriptors.UserFiles.NOT_READ, failing.userFiles.value)
        val listed = assertIs<UserDescriptors.Listed>(ObserveUserDescriptors(store, runtime, failing)().first())
        assertEquals(UserDescriptorState.State.NotLoaded, listed.files.single().descriptors.single().state)
    }

    /** Review item 6: the start's packs-only load runs under the same lock and never undoes a load with the user's files. */
    @Test
    fun thePacksOnlyLoadNeverFollowsALoadWithTheFiles() = runTest {
        reload.packsOnly()
        assertEquals(listOf(emptyList<String>()), userLoads())
        val review = imported("widget")
        trust(review)
        reload.packsOnly()
        assertEquals(listOf(sourceOf(review)), userLoads().last())
        assertEquals(2, runtime.loads.size)
    }

    /** The shell waits for the load after the open, so one that would give the packs alone again does not parse them again. */
    @Test
    fun thePacksAloneLoadOnceUntilAFileOrAFailureChangesThem() = runTest {
        reload.packsOnly()
        assertEquals(true, reload())
        assertEquals(1, runtime.loads.size)
        assertEquals(ReloadDescriptors.UserFiles.LOADED, reload.userFiles.value)

        val review = imported("widget")
        trust(review)
        remove(review.id)
        assertEquals(listOf(emptyList(), listOf(sourceOf(review)), emptyList()), userLoads())
        reload()
        assertEquals(3, runtime.loads.size)
    }

    @Test
    fun packsThatDidNotLoadAreTriedAgain() = runTest {
        runtime.loadThrows = IllegalStateException("the engine failed")
        reload.packsOnly()
        runtime.loadThrows = null
        reload()
        assertEquals(2, runtime.loads.size)
    }

    private fun hexBytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
