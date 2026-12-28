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
     *
     * [keystore]: it was the Keystore that did not give the key. Android 12 to 14 does that until the phone is locked and
     * unlocked with its PIN, pattern, password or a fingerprint, so then a reset is offered only once the row went on after
     * a lock of the phone ([acrossDeviceLock]).
     *
     * [softwareKeys]: the device has no secure hardware for the key, and a new database would need it as well. So neither
     * another try nor a reset is offered.
     */
    data class Failed(
        val mayPass: Boolean,
        val inARow: Int = 1,
        val keystore: Boolean = false,
        val acrossDeviceLock: Boolean = false,
        val softwareKeys: Boolean = false,
    ) : DatabaseState {
        /** Whether the database screen offers Reset local data: for a lasting failure, or one that keeps coming. */
        val offersReset: Boolean
            get() = !softwareKeys && (!mayPass || (inARow >= TRIES_BEFORE_RESET && (!keystore || acrossDeviceLock)))

        companion object {
            /** Failed tries in a row that may pass before the reset is offered, as the lock screen does for the vault file. */
            const val TRIES_BEFORE_RESET: Int = 3
        }
    }
}
