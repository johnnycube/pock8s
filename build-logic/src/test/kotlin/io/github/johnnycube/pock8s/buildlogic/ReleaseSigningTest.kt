package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReleaseSigningTest {
    private val home: File = Files.createTempDirectory("home").toFile()
    private val project: File = Files.createTempDirectory("project").toFile()
    private val keystore = File(home, "keys/release.jks")

    /** The builds of these tests ask for a signature unless they say otherwise. */
    private fun resolve(vararg settings: Pair<String, String>, requested: Boolean = true) =
        ReleaseSigning.resolve(requested = requested, setting = settings.toMap()::get, userHome = home, baseDir = project)

    private val notRequested = ReleaseSigning.Unsigned("Only the task releaseApk, named in full, signs.")

    private fun File.create(content: String = "keystore"): File = apply {
        parentFile.mkdirs()
        writeText(content)
    }

    @Test
    fun `the full name of releaseApk requests signing, alone, with a project path and among other tasks`() {
        val commandLines = listOf(
            listOf("releaseApk"),
            listOf(":app-android:releaseApk"),
            listOf("app-android:releaseApk"),
            listOf(":releaseApk"),
            listOf("clean", "build", ":app-android:releaseApk"),
            listOf("releaseApk", "assembleDebug"),
            // Gradle hands the options of a task over among the task names: `help --task releaseApk` names it too.
            listOf("help", "--task", "releaseApk"),
        )

        for (taskNames in commandLines) assertTrue(ReleaseSigning.requested(taskNames), "$taskNames")
    }

    @Test
    fun `no other task requests signing`() {
        val commandLines = listOf(
            emptyList(), // IDE sync, and `./gradlew` alone
            listOf("build"),
            listOf("check"),
            listOf("assemble"),
            listOf("assembleRelease"),
            listOf(":app-android:assembleRelease"),
            listOf(":app-android:packageRelease"),
            listOf("clean", "build", "assembleRelease"),
            listOf("tasks", "--all"),
        )

        for (taskNames in commandLines) assertFalse(ReleaseSigning.requested(taskNames), "$taskNames")
    }

    @Test
    fun `an abbreviation or another spelling of releaseApk does not request signing`() {
        val commandLines = listOf(
            listOf("relApk"),
            listOf("rA"),
            listOf(":app-android:relApk"),
            listOf("app-android:rA"),
            listOf("releaseapk"),
            listOf("ReleaseApk"),
            listOf("releaseAp"),
            listOf("releaseApks"),
            listOf("myReleaseApk"),
            listOf(" releaseApk"),
            listOf("releaseApk:"),
            // A project of that name does not make its tasks the signing task.
            listOf(":releaseApk:build"),
            listOf("build", "relApk"),
        )

        for (taskNames in commandLines) assertFalse(ReleaseSigning.requested(taskNames), "$taskNames")
    }

    @Test
    fun `a build that did not ask for a signature is unsigned and looks at no setting, keystore or password`() {
        keystore.create()
        File(keystore.path + ".password").create("s3cret\n")

        val signing = ReleaseSigning.resolve(
            requested = false,
            setting = { name -> error("read the setting $name") },
            userHome = home,
            baseDir = project,
            readText = { file -> error("read $file") },
        )

        assertEquals(notRequested, signing)
    }

    @Test
    fun `settings alone do not sign a build that did not ask for a signature`() {
        val other = File(project, "keys/other.p12").create()

        val signing = resolve(ReleaseSigning.KEYSTORE to other.path, ReleaseSigning.PASSWORD to "s3cret", requested = false)

        assertEquals(notRequested, signing)
    }

    @Test
    fun `broken settings are no misconfiguration for a build that did not ask for a signature`() {
        assertEquals(notRequested, resolve(ReleaseSigning.KEYSTORE to "/nowhere/release.jks", requested = false))
    }

    @Test
    fun `without settings the release is unsigned`() {
        val signing = resolve()

        assertIs<ReleaseSigning.Unsigned>(signing)
        assertTrue(signing.reason.contains(ReleaseSigning.KEYSTORE))
    }

    /** The build knows no folder of its own for the key: a keystore where earlier versions looked for it is not read. */
    @Test
    fun `a keystore in a folder of its own is not read without the setting`() {
        val formerDefault = File(File(home, ".config"), "pock8s/release.jks").create()
        File(formerDefault.path + ".password").create("s3cret\n")

        val signing = ReleaseSigning.resolve(
            requested = true,
            setting = { null },
            userHome = home,
            baseDir = project,
            readText = { file -> error("read $file") },
        )

        assertEquals(ReleaseSigning.Unsigned("POCK8S_RELEASE_KEYSTORE is not set, so there is no release keystore."), signing)
    }

    @Test
    fun `a password file or an alias without the keystore setting is a misconfiguration`() {
        val passwordFile = File(home, "pw.txt").create("s3cret")

        assertEquals(
            ReleaseSigning.Misconfigured(
                "POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE set, but POCK8S_RELEASE_KEYSTORE is not.",
            ),
            resolve(ReleaseSigning.PASSWORD_FILE to passwordFile.path),
        )
        assertIs<ReleaseSigning.Misconfigured>(resolve(ReleaseSigning.KEY_ALIAS to "pock8s"))
    }

    @Test
    fun `a keystore signs with the password file beside it and the default alias`() {
        keystore.create()
        File(keystore.path + ".password").create("s3cret\n")

        val key = assertIs<ReleaseSigning.Key>(resolve(ReleaseSigning.KEYSTORE to keystore.path))

        assertEquals(keystore, key.keystore)
        assertEquals("s3cret", key.password)
        assertEquals("pock8s", key.alias)
    }

    @Test
    fun `only the trailing line break of a password file is dropped`() {
        keystore.create()
        File(keystore.path + ".password").create(" pass word \r\n")

        assertEquals(" pass word ", assertIs<ReleaseSigning.Key>(resolve(ReleaseSigning.KEYSTORE to keystore.path)).password)
    }

    @Test
    fun `settings override keystore, password file and alias`() {
        val other = File(project, "keys/other.p12").create()
        File(home, "pw.txt").create("from-file")

        val key = assertIs<ReleaseSigning.Key>(
            resolve(
                ReleaseSigning.KEYSTORE to "keys/other.p12",
                ReleaseSigning.PASSWORD_FILE to "~/pw.txt",
                ReleaseSigning.KEY_ALIAS to "other",
            ),
        )

        assertEquals(other, key.keystore)
        assertEquals("from-file", key.password)
        assertEquals("other", key.alias)
    }

    @Test
    fun `a password setting wins over every password file`() {
        keystore.create()
        File(keystore.path + ".password").create("from-file")

        val key = assertIs<ReleaseSigning.Key>(resolve(ReleaseSigning.KEYSTORE to keystore.path, ReleaseSigning.PASSWORD to "from-setting"))

        assertEquals("from-setting", key.password)
    }

    @Test
    fun `a configured keystore that does not exist is a misconfiguration, not an unsigned release`() {
        val signing = resolve(ReleaseSigning.KEYSTORE to "/nowhere/release.jks")

        assertIs<ReleaseSigning.Misconfigured>(signing)
        assertTrue(signing.problem.contains("/nowhere/release.jks"))
    }

    @Test
    fun `a password without a keystore is a misconfiguration`() {
        assertIs<ReleaseSigning.Misconfigured>(resolve(ReleaseSigning.PASSWORD to "s3cret"))
    }

    @Test
    fun `a keystore without a password is a misconfiguration`() {
        keystore.create()

        assertIs<ReleaseSigning.Misconfigured>(resolve(ReleaseSigning.KEYSTORE to keystore.path))
    }

    @Test
    fun `an empty password file is a misconfiguration`() {
        keystore.create()
        File(keystore.path + ".password").create("\n")

        assertIs<ReleaseSigning.Misconfigured>(resolve(ReleaseSigning.KEYSTORE to keystore.path))
    }

    @Test
    fun `a password file that cannot be read is a misconfiguration that names the file and nothing else`() {
        keystore.create()
        val passwordFile = File(keystore.path + ".password").create("s3cret")

        val signing = ReleaseSigning.resolve(
            requested = true,
            setting = mapOf(ReleaseSigning.KEYSTORE to keystore.path)::get,
            userHome = home,
            baseDir = project,
            readText = { file -> throw FileNotFoundException("$file (Permission denied)") },
        )

        assertEquals(ReleaseSigning.Misconfigured("The password file $passwordFile cannot be read."), signing)
    }

    /** The command line is words: `help --task releaseApk` names the task and does not run it. */
    @Test
    fun `a key that was read stops a build that does not run releaseApk`() {
        val key = ReleaseSigning.Key(keystore, "s3cret", "pock8s")
        val task = ":app-android:releaseApk"

        assertNull(ReleaseSigning.refusal(key, listOf(":app-android:packageRelease", ":app-android:checkReleaseSigning", task), task))

        val graphs = listOf(
            listOf(":help"),
            listOf(":app-android:packageRelease", ":app-android:assembleRelease", ":help"),
            listOf(":other:releaseApk"),
            emptyList(),
        )
        for (graph in graphs) {
            val refusal = assertNotNull(ReleaseSigning.refusal(key, graph, task), graph.toString())
            assertTrue(refusal.startsWith("Only the task releaseApk signs"), refusal)
            assertTrue(refusal.contains("does not run :app-android:releaseApk"), refusal)
            assertFalse(refusal.contains("s3cret"))
        }
    }

    /** An abbreviated name (relApk) runs the task in a build that read no key; so does the full name without a keystore. */
    @Test
    fun `releaseApk without a key stops the build with the reason`() {
        val task = ":app-android:releaseApk"
        val graph = listOf(":app-android:packageRelease", task)

        assertEquals(
            "releaseApk needs the release key. Only the task releaseApk, named in full, signs. See docs/RELEASING.md.",
            ReleaseSigning.refusal(notRequested, graph, task),
        )
        assertEquals(
            "releaseApk needs the release key. No release keystore at /home/release.jks. See docs/RELEASING.md.",
            ReleaseSigning.refusal(ReleaseSigning.Unsigned("No release keystore at /home/release.jks."), graph, task),
        )
    }

    @Test
    fun `a build without the key and without releaseApk runs whatever its graph holds`() {
        val task = ":app-android:releaseApk"

        assertNull(ReleaseSigning.refusal(notRequested, listOf(":app-android:packageRelease", ":app-android:assembleRelease"), task))
        assertNull(ReleaseSigning.refusal(ReleaseSigning.Unsigned("No release keystore."), listOf(":help"), task))
        assertNull(ReleaseSigning.refusal(notRequested, emptyList(), task))
    }

    /** checkReleaseSigning fails the packaging with the problem; help on a task still works. */
    @Test
    fun `broken settings are left to checkReleaseSigning`() {
        val task = ":app-android:releaseApk"
        val broken = ReleaseSigning.Misconfigured("No password.")

        assertNull(ReleaseSigning.refusal(broken, listOf(":help"), task))
        assertNull(ReleaseSigning.refusal(broken, listOf(":app-android:checkReleaseSigning", ":app-android:packageRelease", task), task))
    }

    @Test
    fun `blank settings count as not set`() {
        assertIs<ReleaseSigning.Unsigned>(resolve(ReleaseSigning.KEYSTORE to " ", ReleaseSigning.PASSWORD to ""))
    }

    @Test
    fun `no message names the password`() {
        keystore.create()
        File(keystore.path + ".password").create("s3cret")

        val key = resolve(ReleaseSigning.KEYSTORE to keystore.path)

        assertFalse(key.toString().contains("s3cret"))
        assertFalse(resolve(ReleaseSigning.KEYSTORE to "/nowhere", ReleaseSigning.PASSWORD to "s3cret").toString().contains("s3cret"))
    }
}
