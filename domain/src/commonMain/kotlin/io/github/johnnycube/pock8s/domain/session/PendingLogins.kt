package io.github.johnnycube.pock8s.domain.session

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The interactive logins that wait for the browser right now. The app lock reads [count]: the user leaves the app for
 * the identity provider's page, and a lock after the background timeout would lock the vault before the tokens arrive.
 * Each login ends on its own (the tokens stored, a cancel, a failure, or the login's five minutes, [LONGEST], which include
 * the wait for the user's return). That bounds the exception the lock makes for it, and the lock counts the same five
 * minutes itself: in a frozen process a login's end is not heard.
 */
@SingleIn(AppScope::class)
@Inject
class PendingLogins {
    private val mutableCount = MutableStateFlow(0)
    val count: StateFlow<Int> = mutableCount.asStateFlow()

    suspend fun <T> during(login: suspend () -> T): T {
        mutableCount.update { it + 1 }
        try {
            return login()
        } finally {
            mutableCount.update { it - 1 }
        }
    }

    companion object {
        /** The longest an interactive login may take, from its start to the code exchange. */
        val LONGEST: Duration = 5.minutes
    }
}
