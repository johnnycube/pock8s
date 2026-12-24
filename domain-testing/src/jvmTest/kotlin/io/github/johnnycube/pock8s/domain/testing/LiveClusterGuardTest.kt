package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard.Target
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The live tests run on a throwaway `k3d-pock8s-...` cluster on this computer and on nothing else. */
class LiveClusterGuardTest {
    private val folder = Files.createTempDirectory("pock8s-guard").toFile()

    @AfterTest
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun target(server: String = "https://127.0.0.1:6550", proxied: Boolean = false, plugin: Boolean = false) =
        Target(server, proxied, plugin)

    private fun file(text: String = "text"): File = folder.resolve("kubeconfig").apply { writeText(text) }

    private fun refused(path: String, context: String = CONTEXT, read: (String) -> Target? = { target() }): String {
        val refusal = assertFailsWith<IllegalStateException> { LiveClusterGuard.take(path, context, read) }
        assertNull(refusal.cause, "a parser's message may quote the file")
        return refusal.message.orEmpty().also { assertTrue(it.startsWith("refused: "), it) }
    }

    @Test
    fun aThrowawayClusterOnThisComputerIsTaken() {
        for (context in listOf(CONTEXT, "k3d-pock8s-packs", "k3d-pock8s-a4b-flux")) {
            for (server in listOf("https://127.0.0.1:6550", "https://127.0.0.1", "https://127.1.2.3:1/", "https://[::1]:6550")) {
                assertNull(LiveClusterGuard.refusal(context, target(server)), "$context $server")
            }
        }
        assertEquals("text", LiveClusterGuard.take(file().path, CONTEXT) { target() })
    }

    @Test
    fun everyOtherContextIsRefused() {
        val others = listOf(
            "", "prod-eu-1", "default", "admin@prod-eu-1", "k3d-other", "k3d-pock8s", "k3d-pock8s-", "pock8s-test", "kind-pock8s-test",
            "admin@k3d-pock8s-test", "K3D-pock8s-test", " k3d-pock8s-test", "k3d-pock8s-test ", "k3d-pock8s-test\n", "k3d-pock8s-a/b",
        )
        for (context in others) assertNotNull(LiveClusterGuard.refusal(context, target()), context)
    }

    @Test
    fun everyOtherServerIsRefusedWhateverTheContextIsCalled() {
        val others = listOf(
            "", "https://192.0.2.10:6443", "https://198.51.100.20:6443", "https://k8s.example.com:6443", "https://[2001:db8::1]:6443",
            // Names and unspecified addresses are no loopback address.
            "https://localhost:6550", "https://0.0.0.0:6550", "https://[::]:6550",
            // What only looks like one.
            "https://127.0.0.1.example.com:6443", "https://127.0.0.1@192.0.2.10:6443", "https://127.0.0.1:6550@192.0.2.10",
            "https://127.0.0.1\\@192.0.2.10", "https://192.0.2.10/127.0.0.1", "https://192.0.2.10#https://127.0.0.1:6550",
            "https://127.0.0.256:6550", "https://127.0.0.1:6550\nhttps://192.0.2.10", " https://127.0.0.1:6550",
            "http://127.0.0.1:6550", "127.0.0.1:6550", "https://2130706433:6550",
            // Other spellings of a loopback address, which not every reader takes for the same one.
            "https://0x7f.1", "https://127.1:6550", "https://0177.0.0.1", "https://127.0.0.01", "https://127.0.0.1.",
            "https://[::ffff:127.0.0.1]", "https://[0:0:0:0:0:0:0:1]", "HTTPS://127.0.0.1",
        )
        for (server in others) assertNotNull(LiveClusterGuard.refusal(CONTEXT, target(server)), server)
    }

    @Test
    fun aProxyOrAPluginIsRefusedOnALoopbackServerToo() {
        assertTrue("proxy-url" in LiveClusterGuard.refusal(CONTEXT, target(proxied = true)).orEmpty())
        assertTrue("plugin" in LiveClusterGuard.refusal(CONTEXT, target(plugin = true)).orEmpty())
    }

    @Test
    fun whatIsMissingOrCannotBeReadIsRefused() {
        refused(folder.resolve("gone").path)
        refused(folder.path)
        refused("")
        // A list of files, as KUBECONFIG takes it, is no file.
        refused(file().path + File.pathSeparator + file().path)
        refused(file().path) { null }
        assertFalse("hunter2" in refused(file("hunter2").path) { throw IllegalArgumentException("near hunter2") })
        val locked = file().apply { setReadable(false) }
        // Root reads it all the same.
        if (!locked.canRead()) refused(locked.path)
    }

    /** The default kubeconfig may hold any cluster beside the throwaway one, so it is refused by its place, link or not. */
    @Test
    fun theDefaultKubeconfigIsNeverOpened() {
        val home = System.getProperty("user.home")
        // A home of the test's own: the computer's is not looked at here either.
        System.setProperty("user.home", folder.path)
        try {
            val default = folder.resolve(".kube/config").apply { parentFile.mkdirs() }.apply { writeText("text") }
            val link = Files.createSymbolicLink(folder.toPath().resolve("link"), default.toPath()).toFile()
            for (path in listOf(default.path, link.path)) {
                assertEquals("refused: never the default kubeconfig", refused(path) { error("opened") })
            }
        } finally {
            System.setProperty("user.home", home)
        }
    }

    @Test
    fun theNameIsJudgedBeforeTheFileIsOpened() {
        assertTrue("context" in refused(folder.resolve("gone").path, "prod-eu-1") { error("opened") })
    }

    /** A refusal ends up in a test report, so it says the rule and not what it was given. */
    @Test
    fun aRefusalRepeatsNothingItWasGiven() {
        assertFalse("prod-eu-1" in LiveClusterGuard.refusal("prod-eu-1", target()).orEmpty())
        assertFalse("192.0.2.10" in LiveClusterGuard.refusal(CONTEXT, target("https://192.0.2.10:6443")).orEmpty())
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
    }
}
