package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ApplyEditTest {
    private val h = EditHarness()
    private val body = """{"apiVersion":"apps/v1","kind":"Deployment","spec":{"replicas":3}}"""

    private suspend fun previewed(): EditPreview.Ready {
        h.writes().result =
            { request -> WriteResult.Accepted(answer = WriteAnswer(deployment(replicas = 3), if (request.body == body) "101" else null)) }
        return assertIs(h.preview(h.lab.id, h.prepared(base(), deployment(replicas = 3), body)))
    }

    @Test
    fun savesExactlyThePreviewedRequestOnItsReceipt() = runTest {
        val ready = previewed()
        val result = h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last()
        assertIs<WriteResult.Accepted>(assertIs<WriteProgress.Finished>(result).result)
        assertEquals(listOf(ready.request), h.writes().sent)
        assertEquals(body, h.writes().sent.single().body)
    }

    @Test
    fun theActionLogKeepsTheHashNotTheBody() = runTest {
        val ready = previewed()
        h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last()
        val (dryRun, started, outcome) = h.log.entries
        assertTrue(dryRun.dryRun)
        assertEquals(ActionOutcome.STARTED, started.outcome)
        assertEquals(ActionOutcome.SUCCEEDED, outcome.outcome)
        val hash = "sha256=${ready.receipt.bodyDigest}"
        assertEquals("$hash fields=1 rv=100→101", outcome.detail)
        assertEquals("$hash fields=1 rv=100", started.detail)
        assertTrue(dryRun.detail.orEmpty().startsWith(hash))
        h.log.entries.forEach { entry -> assertTrue("replicas" !in entry.toString() && "spec" !in entry.detail.orEmpty(), "$entry") }
    }

    /** For a Secret the log keeps no hash of the body: of a short value it would be a guessing oracle (review L3). */
    @Test
    fun aSecretsEditIsLoggedWithoutAHash() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        fun content(tier: String) = obj(
            "apiVersion" to text("v1"),
            "kind" to text("Secret"),
            "metadata" to obj("name" to text("db"), "namespace" to text("shop"), "labels" to obj("tier" to text(tier))),
            "data" to obj("password" to FieldNode.Masked(8, "f1")),
        )
        val secretBase = EditBase.of(secret, "v1", "u-9", "5", "yaml", content("a"))
        h.writes().result = { WriteResult.Accepted(answer = WriteAnswer(content("b"), "6")) }
        val ready =
            assertIs<EditPreview.Ready>(
                h.preview(h.lab.id, h.prepared(secretBase, content("b"), """{"data":{"password":"aHVudGVyMg=="}}""")),
            )
        assertIs<WriteProgress.Finished>(h.apply(h.lab.id, ready, Confirmation.Typed("db", ready.receipt)).last())
        assertEquals(listOf(null, "fields=1 rv=5", "fields=1 rv=5→6"), h.log.entries.map { it.detail })
        h.log.entries.forEach { entry -> assertTrue("sha256" !in entry.toString() && "aHVudGVyMg" !in entry.toString(), "$entry") }
    }

    @Test
    fun withoutItsReceiptNothingIsSent() = runTest {
        val ready = previewed()
        assertEquals(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN), h.apply(h.lab.id, ready, Confirmation.DiffAccepted()).last())
        assertTrue(h.writes().sent.isEmpty())
    }

    @Test
    fun aLockOrTenMinutesNeedANewDryRun() = runTest {
        val ready = previewed()
        h.authority.window.closeAll()
        assertEquals(
            WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN),
            h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last(),
        )
        val again = previewed()
        h.time.advanceBy(11.minutes)
        assertEquals(
            WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN),
            h.apply(h.lab.id, again, Confirmation.DiffAccepted(again.receipt)).last(),
        )
        assertTrue(h.writes().sent.isEmpty())
    }

    @Test
    fun aLapsedSaveIsConfirmedAgainWithoutANewDryRun() = runTest {
        val ready = previewed()
        h.writes().result = { WriteResult.Lapsed }
        assertEquals(WriteProgress.Finished(WriteResult.Lapsed), h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
        h.writes().result = { WriteResult.Accepted() }
        assertIs<WriteProgress.Finished>(h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
        assertEquals(1, h.writes().dryRuns.size, "one dry run for both")
        assertEquals(2, h.writes().sent.size)
    }
}
