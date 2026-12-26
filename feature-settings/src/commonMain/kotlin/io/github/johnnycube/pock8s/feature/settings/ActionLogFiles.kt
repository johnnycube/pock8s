package io.github.johnnycube.pock8s.feature.settings

/**
 * Where an exported action log goes, implemented by the app with the system's "create document" dialog: the user picks
 * the place and the name, the app writes there once and keeps no copy and no permission to the file afterwards.
 *
 * The dialog is another app, so pock8s may lock while it is open. `csv` makes the file's text and is called only once a
 * place is picked and the app is unlocked, so the log is never held in memory across a lock.
 */
fun interface ActionLogFiles {
    suspend fun save(suggestedName: String, csv: suspend () -> String): SaveResult

    /** For previews and tests: there is nowhere to save. */
    object Unavailable : ActionLogFiles {
        override suspend fun save(suggestedName: String, csv: suspend () -> String): SaveResult = SaveResult.FAILED
    }
}

enum class SaveResult { SAVED, CANCELLED, FAILED }
