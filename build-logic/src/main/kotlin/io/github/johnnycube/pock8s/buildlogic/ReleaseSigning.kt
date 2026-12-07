package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import java.io.IOException

/**
 * Whether a build signs the release APK, and with which key (docs/RELEASING.md). The keystore and its password never
 * live in the repository: by default they sit in `~/keys/pock8s` of the person who releases, and each setting can be
 * overridden by a Gradle property or an environment variable of the same name.
 *
 * Only a build whose command line names the task `releaseApk` signs. Every other build (`build`, `assemble`,
 * `assembleRelease`, an IDE sync) packages an unsigned release APK and looks at no setting, keystore or password, also
 * on the machine that holds the key: a release-signed APK installs over the real app and keeps its vault, so a build
 * of any working tree must not leave one behind by accident. When signing was asked for, settings that are present but
 * incomplete never fall back to an unsigned APK silently.
 */
sealed interface ReleaseSigning {
    /** Store and key share one password (owner decision, docs/RELEASING.md). */
    class Key(val keystore: File, val password: String, val alias: String) : ReleaseSigning {
        // Build logs and exception messages may print this object; the password must never appear there.
        override fun toString(): String = "Key(keystore=$keystore, alias=$alias)"
    }

    /** The build did not ask for a signature, or nothing is configured and the default keystore does not exist. */
    data class Unsigned(val reason: String) : ReleaseSigning

    /** Something is configured, but it cannot sign. Only the tasks that need the key fail, with [problem]. */
    data class Misconfigured(val problem: String) : ReleaseSigning

    companion object {
        const val KEYSTORE = "POCK8S_RELEASE_KEYSTORE"
        const val PASSWORD_FILE = "POCK8S_RELEASE_KEYSTORE_PASSWORD_FILE"
        const val PASSWORD = "POCK8S_RELEASE_KEYSTORE_PASSWORD"
        const val KEY_ALIAS = "POCK8S_RELEASE_KEY_ALIAS"
        const val DEFAULT_ALIAS = "pock8s"

        /** The default keystore, relative to the user's home directory. Its password file sits beside it. */
        const val DEFAULT_KEYSTORE = "keys/pock8s/release.jks"

        /** The only task that signs (app-android/build.gradle.kts). */
        const val SIGNING_TASK = "releaseApk"

        /**
         * Whether a command line asks for a signed APK: one of its [taskNames] (`StartParameter.getTaskNames`) is
         * [SIGNING_TASK], alone or with a project path. Gradle also runs the task for an abbreviation (`relApk`), but it
         * expands abbreviations only after the projects are configured, when the signing configuration is already
         * fixed. So only the full name counts, and the build refuses to run the task without a key. A task excluded
         * with `-x` is not among the names; the value of a task option is (`help --task releaseApk`).
         */
        fun requested(taskNames: List<String>): Boolean = taskNames.any { it.substringAfterLast(':') == SIGNING_TASK }

        /**
         * Why a build must not start, or null: the key and the task go together. [graph] holds the paths of the tasks
         * the build runs, [signingTask] the path of `releaseApk`.
         *
         * A key without the task: the command line is words, and Gradle hands the value of a task option over among
         * the task names, so `assembleRelease help --task releaseApk` is [requested], reads the key and would sign the
         * APK of `assembleRelease`. The task without a key: an abbreviated name (`relApk`) reads none, and a machine
         * may have none. Broken settings are left to `checkReleaseSigning`, which fails the packaging.
         */
        fun refusal(signing: ReleaseSigning, graph: Collection<String>, signingTask: String): String? {
            val runsSigningTask = signingTask in graph
            return when {
                signing is Key && !runsSigningTask ->
                    "Only the task $SIGNING_TASK signs: the command line names it, so the release key was read, " +
                        "but this build does not run $signingTask. See docs/RELEASING.md."
                signing is Unsigned && runsSigningTask ->
                    "$SIGNING_TASK needs the release key. ${signing.reason} See docs/RELEASING.md."
                else -> null
            }
        }

        /**
         * Resolves the signing settings of a build that [requested] a signature; any other is [Unsigned] and nothing
         * is read. [setting] returns the Gradle property or environment variable of a name. Relative paths are resolved
         * against [baseDir], and a leading `~/` against [userHome].
         */
        fun resolve(
            requested: Boolean,
            setting: (String) -> String?,
            userHome: File,
            baseDir: File,
            readText: (File) -> String = File::readText,
        ): ReleaseSigning {
            if (!requested) return Unsigned("Only the task $SIGNING_TASK, named in full, signs.")

            fun value(name: String) = setting(name)?.takeIf { it.isNotBlank() }
            fun path(value: String): File = when {
                value.startsWith("~/") -> File(userHome, value.removePrefix("~/"))
                File(value).isAbsolute -> File(value)
                else -> File(baseDir, value)
            }

            val explicit = listOf(KEYSTORE, PASSWORD_FILE, PASSWORD, KEY_ALIAS).filter { value(it) != null }
            val keystore = value(KEYSTORE)?.let(::path) ?: File(userHome, DEFAULT_KEYSTORE)
            if (!keystore.isFile) {
                return if (explicit.isEmpty()) {
                    Unsigned("No release keystore at $keystore.")
                } else {
                    Misconfigured("${explicit.joinToString()} set, but the release keystore $keystore is not a file.")
                }
            }

            val password = value(PASSWORD) ?: run {
                val file = value(PASSWORD_FILE)?.let(::path) ?: File(keystore.path + ".password")
                if (!file.isFile) {
                    return Misconfigured(
                        "The release keystore $keystore has no password: set $PASSWORD_FILE or $PASSWORD, or put it in $file.",
                    )
                }
                // The message names the file and nothing else: what the exception says is not for a build log.
                val text = try {
                    readText(file)
                } catch (_: IOException) {
                    return Misconfigured("The password file $file cannot be read.")
                }
                // Only the line break an editor or `echo` adds is dropped; any other character belongs to the password.
                text.trimEnd('\n', '\r').ifEmpty { return Misconfigured("The password file $file is empty.") }
            }
            return Key(keystore, password, value(KEY_ALIAS) ?: DEFAULT_ALIAS)
        }
    }
}
