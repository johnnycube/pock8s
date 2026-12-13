package io.github.johnnycube.pock8s.ui.input

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The system's document picker for one text file, read once into memory (M4-8 design 2.2): a platform hook the app
 * provides at its root ([LocalTextFilePicker]), as it provides the keyboard's privacy. Common code
 * and its tests see only this.
 *
 * Contract for implementations:
 * - Opens the file read-only, reads it once into memory, bounded at [TextIntake.MAX_BYTES] and its byte order mark, and
 *   hands it through [TextIntake.check]. No copy in app storage or a cache file, no persisted permission, no log line,
 *   nothing of it in an intent extra or saved state.
 * - Reads nothing while the app is locked: a document picked then is opened once the app is unlocked, and only its
 *   address waits for that. If the caller is gone by then (its coroutine cancelled), nothing is read; if the app locks
 *   before the read ends, what was read is dropped and the pick gives [FilePickFailure.INTERRUPTED]. A provider that
 *   does not deliver within a bound gives [FilePickFailure.TIMED_OUT], a pick while earlier reads still hang
 *   [FilePickFailure.BUSY].
 * - Calls `reading` once the document was picked and its read begins, so the screen can say that a file is being read.
 */
interface TextFilePicker {
    suspend fun pick(reading: () -> Unit = {}): FilePick

    /** For previews, tests and every platform without a picker yet. */
    object Unavailable : TextFilePicker {
        override suspend fun pick(reading: () -> Unit): FilePick = FilePick.Failed(FilePickFailure.UNAVAILABLE)
    }
}

sealed interface FilePick {
    /** The file's text, checked; sensitive until step A6 seals a Secret's values. */
    class Picked(val text: IntakeText) : FilePick {
        override fun toString(): String = "Picked($text)"
    }

    data object Cancelled : FilePick

    /** The file broke a rule of [TextIntake]; nothing of it is kept. */
    data class Refused(val reason: TextRefusal) : FilePick

    data class Failed(val reason: FilePickFailure) : FilePick
}

enum class FilePickFailure {
    /** The document could not be opened or read. */
    UNREADABLE,

    /** The platform has no document picker. */
    UNAVAILABLE,

    /** The app that holds the document did not deliver it within the bound (a cloud file offline, a provider that hangs). */
    TIMED_OUT,

    /**
     * Not opened: earlier picks whose providers never answered still hold every read the app allows, until those
     * providers answer or the app's process ends. Not "unreadable": nothing is wrong with this file.
     */
    BUSY,

    /** The app locked while the document was read: what was read is dropped, and the user opens it again. */
    INTERRUPTED,
}

val LocalTextFilePicker = staticCompositionLocalOf<TextFilePicker> { TextFilePicker.Unavailable }
