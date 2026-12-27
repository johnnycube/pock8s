package io.github.johnnycube.pock8s.app.security

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The system prompt names what the user confirms: a reveal names the Secret, its namespace and the cluster's code,
 * without the characters a system dialog would draw misleadingly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class ReauthPromptsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val prod = Fixtures.cluster("prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val prompts = ReauthPrompts(context, FakeClusterRepository(listOf(prod)))

    @Test
    fun `a reveal's prompt names the Secret, its namespace and the cluster by name and code`(): Unit = runBlocking {
        val prompt = prompts.promptFor(
            ReauthPurpose.RevealSecretValues(prod.id, ObjectRef(GroupKind.SECRET, "shop", "db-credentials"), "uid"),
        )
        assertEquals("Show values of Secret db-credentials", prompt.title)
        assertEquals("In shop on prod-eu (PRD), for two minutes", prompt.subtitle)
    }

    @Test
    fun `a reveal of a manifest's sealed Secret says it is the manifest's`(): Unit = runBlocking {
        val purpose = ReauthPurpose.RevealSecretValues(
            prod.id,
            ObjectRef(GroupKind.SECRET, "shop", "db"),
            SecretReveals.SEALED_UID + "0123",
        )
        val prompt = prompts.promptFor(purpose)
        assertEquals("Show values of Secret db from the manifest", prompt.title)
        assertEquals("In shop on prod-eu (PRD), for two minutes", prompt.subtitle)
    }

    @Test
    fun `a cluster whose name and code do not both fit is named by its code`(): Unit = runBlocking {
        val long = Fixtures.cluster("long", "a".repeat(60), "LNG", Environment.LAB, WritePolicy.OPEN)
        val named = ReauthPrompts(context, FakeClusterRepository(listOf(long)))
        val prompt = named.promptFor(ReauthPurpose.RevealSecretValues(long.id, ObjectRef(GroupKind.SECRET, "shop", "db"), "uid"))
        assertEquals("In shop on LNG, for two minutes", prompt.subtitle)
    }

    @Test
    fun `a repository that fails names no cluster, not even by its id, and the prompt still shows`(): Unit = runBlocking {
        // Nothing but cancellation leaves the prompt's text, so authenticate() does not throw.
        val failing = object : ClusterRepository by FakeClusterRepository() {
            override suspend fun find(id: ClusterId) = throw IllegalStateException("database closed")
        }
        val prompt = ReauthPrompts(context, failing)
            .promptFor(ReauthPurpose.RevealSecretValues(prod.id, ObjectRef(GroupKind.SECRET, "shop", "db"), "uid"))
        assertEquals("In shop, for two minutes. The cluster's name could not be read.", prompt.subtitle)
    }

    @Test
    fun `a cluster the repository no longer has is not named by its id`(): Unit = runBlocking {
        val prompt = prompts.promptFor(
            ReauthPurpose.RevealSecretValues(ClusterId("gone"), ObjectRef(GroupKind.SECRET, "shop", "db"), "uid"),
        )
        assertEquals("In shop, for two minutes. The cluster's name could not be read.", prompt.subtitle)
        assertEquals("The cluster's name could not be read.", prompts.promptFor(ReauthPurpose.UseClientKey(ClusterId("gone"))).subtitle)
    }

    @Test
    fun `a write window's prompt names the cluster by name and code and how long it stays open`(): Unit = runBlocking {
        val prompt = prompts.promptFor(ReauthPurpose.OpenWriteWindow(prod.id))
        assertEquals("Open a write window", prompt.title)
        assertEquals("On prod-eu (PRD), for 10 minutes", prompt.subtitle)
    }

    @Test
    fun `a write window on a cluster that cannot be read says so and never names its id`(): Unit = runBlocking {
        val prompt = prompts.promptFor(ReauthPurpose.OpenWriteWindow(ClusterId("gone")))
        assertEquals("For 10 minutes. The cluster's name could not be read.", prompt.subtitle)
    }

    @Test
    fun `the other purposes keep their prompts`(): Unit = runBlocking {
        assertEquals("Open a write window", prompts.promptFor(ReauthPurpose.OpenWriteWindow(prod.id)).title)
        assertEquals("Confirm it is you", prompts.promptFor(ReauthPurpose.UseClientKey(prod.id)).title)
    }

    @Test
    fun `controls, bidi, zero-width and combining characters do not reach the system's dialog`() {
        assertEquals("dbcredentials", ReauthPrompts.plain("db\u202Ecred\u200Bentials\u0007"))
        assertEquals("a b", ReauthPrompts.plain("a\u2028 b\u2066"))
        assertEquals("\uD83D\uDE00x", ReauthPrompts.plain("\uD83D\uDE00x\uE000"))
        assertEquals("db", ReauthPrompts.plain("d\u0336\u0336b\u20DD"), "combining marks (Mn, Me) stack on the text")
        assertFalse('\u202E' in ReauthPrompts.plain("\u202E".repeat(300)))
    }

    /** The braille blank and the Hangul fillers are letters and symbols to the platform, and look like nothing. */
    @Test
    fun `invisible fillers do not pad a name in the system's dialog`() {
        assertEquals("prod", ReauthPrompts.plain("pr\u2800od\u3164\u115F\u1160\uFFA0"))
    }

    @Test
    fun `a long name is cut in the middle, so its start and its end show`() {
        val long = "db-" + "x".repeat(240) + "-prod"
        val cut = ReauthPrompts.plain(long)
        assertEquals(ReauthPrompts.MAX_NAME, cut.codePointCount(0, cut.length))
        assertTrue(cut.startsWith("db-xx"), cut)
        assertTrue(cut.endsWith("xx-prod"), cut)
        assertEquals(1, cut.count { it == '\u2026' })
        assertEquals("a".repeat(63), ReauthPrompts.plain("a".repeat(63)), "63 characters fit")
    }
}
