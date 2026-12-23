package io.github.johnnycube.pock8s.domain.model

/**
 * Where the encrypted local database stands (spec, "Persistence"). The shell, and every screen that reads clusters, shows
 * only while it is [Open]; until then the database screen stands between the unlock and the shell.
 */
sealed interface DatabaseState {
    /** Not opened yet in this process, or moved aside by a reset and not opened since. */
    data object Closed : DatabaseState

    data object Opening : DatabaseState

    data object Open : DatabaseState

    /**
     * The last try did not open it, and nothing was deleted. [mayPass] says that the next try can work as it is: the
     * Keystore or the storage gave no answer. Otherwise the file is damaged, belongs to another key or could not be
     * converted to this version of the app. [inARow] counts the failed tries in a row, this one included.
     */
    data class Failed(val mayPass: Boolean, val inARow: Int = 1) : DatabaseState {
        /** Whether the database screen offers Reset local data: for a lasting failure, or one that keeps coming. */
        val offersReset: Boolean get() = !mayPass || inARow >= TRIES_BEFORE_RESET

        companion object {
            /** Failed tries in a row that may pass before the reset is offered, as the lock screen does for the vault file. */
            const val TRIES_BEFORE_RESET: Int = 3
        }
    }
}
