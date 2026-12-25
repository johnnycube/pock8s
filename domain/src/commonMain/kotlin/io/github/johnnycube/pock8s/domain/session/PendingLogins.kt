package io.github.johnnycube.pock8s.domain.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.port.TimeToAct
import io.github.johnnycube.pock8s.domain.time.LONGEST_ASKED
import io.github.johnnycube.pock8s.domain.time.waitLimit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The interactive logins that wait for the browser right now. The app lock reads [count]: the user leaves the app for
 * the identity provider's page, and a lock after the background timeout would lock the vault before the tokens arrive.
 * Each login ends on its own (the tokens stored, a cancel, a failure, or the login's time limit, which includes the wait for
 * the user's return). That bounds the exception the lock makes for it, and the lock counts the same time itself
 * ([newestLimit]): in a frozen process a login's end is not heard.
 *
 * The limit is five minutes ([LONGEST]), and longer for a person who set a longer time to act on the phone: a login is
 * counted as [LOGIN_ACTIONS] actions, so it is at most [LONGEST_EVER], eight minutes (decision 0007). It is a whole number of
 * minutes, rounded up, as the message of a login that ran out counts in them. It is read once,
 * before the login starts: a change of the setting never moves a login that runs.
 */
@SingleIn(AppScope::class)
@Inject
class PendingLogins(private val timeToAct: TimeToAct) {
    private val mutableCount = MutableStateFlow(0)
    val count: StateFlow<Int> = mutableCount.asStateFlow()

    /** The time limit of the login that started last, set before [count] rises for it. */
    @Volatile
    var newestLimit: Duration = LONGEST
        private set

    /** Runs [login] with the time it has, from its start to the code exchange. */
    suspend fun <T> during(login: suspend (limit: Duration) -> T): T {
        val limit = ceil(waitLimit(LONGEST, timeToAct.asked(), LOGIN_ACTIONS) / 1.minutes).minutes
        newestLimit = limit
        mutableCount.update { it + 1 }
        try {
            return login(limit)
        } finally {
            mutableCount.update { it - 1 }
        }
    }

    companion object {
        /** How long an interactive login may take unless the person asked for more time. */
        val LONGEST: Duration = 5.minutes

        /** What a person does in a login, at the most: the account, the password, a second factor, the consent. */
        const val LOGIN_ACTIONS: Int = 4

        /** The longest any login may take, whatever was asked for. */
        val LONGEST_EVER: Duration = waitLimit(LONGEST, LONGEST_ASKED, LOGIN_ACTIONS)
    }
}
