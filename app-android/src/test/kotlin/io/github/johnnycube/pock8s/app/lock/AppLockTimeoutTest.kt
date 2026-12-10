package io.github.johnnycube.pock8s.app.lock

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.platform.ForwardRig
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The background timeout as a setting (M2-2): every choice on both paths, the timer while the app stays away and the
 * check on return after the process was frozen, on a fake monotonic clock, one millisecond either side of the boundary.
 * Every lock keeps what a lock guarantees: sessions disposed and the vault locked. Robolectric for the screen-off
 * broadcast and the keyguard that `LockTriggers` reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class AppLockTimeoutTest {
    /** One app with its own clock, vault and sessions, so the cases of one test cannot see each other. */
    private class App(
        scope: TestScope,
        choice: LockTimeout,
        registry: (TestTime) -> PortForwards = { idlePortForwards() },
    ) {
        val time = TestTime()
        val forwards = registry(time)
        val vault = FakeCredentialVault(unlocked = false)
        val sessions = FakeClusterSessions()
        val pendingLogins = MutableStateFlow(0)
        val timeout = MutableStateFlow(choice)
        val lock = AppLock(
            unlockApp = UnlockApp(vault, sessions, FakeTokenRefreshes()),
            lockApp = LockApp(sessions, FakeConnectionPool(), vault, forwards, TestWriteAuthority().window, FakeTokenRefreshes()),
            vaultState = vault.state,
            writeWindow = TestWriteAuthority(time).window,
            timeSource = time,
            scope = scope.backgroundScope,
            onLock = {},
            pendingLogins = pendingLogins,
            lockTimeout = { timeout.value },
        )

        fun assertUnlocked(message: String) {
            assertEquals(LockState.Unlocked, lock.state.value, message)
            assertEquals(VaultState.Unlocked, vault.state.value, message)
            assertEquals(0, sessions.disposeAllCount, message)
        }
    }

    private fun TestScope.unlocked(choice: LockTimeout): App = App(this, choice).also {
        it.lock.unlock()
        runCurrent()
        it.assertUnlocked("unlocked")
    }

    private fun TestScope.assertLocked(app: App, message: String) {
        assertEquals(LockState.Locked(), app.lock.state.value, "$message: locked before the next frame")
        runCurrent()
        assertEquals(VaultState.Locked, app.vault.state.value, "$message: the vault is locked")
        assertEquals(1, app.sessions.disposeAllCount, "$message: the sessions are disposed")
    }

    @Test
    fun `without a stored choice the app locks after 60 seconds`() = runTest {
        val time = TestTime()
        val vault = FakeCredentialVault(unlocked = false)
        val sessions = FakeClusterSessions()
        val lock = AppLock(
            UnlockApp(vault, sessions, FakeTokenRefreshes()),
            LockApp(sessions, FakeConnectionPool(), vault, idlePortForwards(), TestWriteAuthority().window, FakeTokenRefreshes()),
            vault.state,
            TestWriteAuthority(time).window,
            time,
            backgroundScope,
            {},
        )
        assertEquals(60.seconds, lock.backgroundTimeout)
    }

    @Test
    fun `immediately locks as soon as the app is in the background`() = runTest {
        val app = unlocked(LockTimeout.IMMEDIATELY)
        app.lock.onBackground()
        assertLocked(app, "immediately")
        app.lock.onForeground()
        runCurrent()
        assertEquals(1, app.sessions.disposeAllCount, "coming back does not lock a second time")
    }

    /** The process was frozen in the background: the timer did not run, only the monotonic clock moved. */
    @Test
    fun `on return, each timeout keeps the app open one millisecond before it and locks at it`() = runTest {
        for (choice in LockTimeout.entries - LockTimeout.IMMEDIATELY) {
            val short = unlocked(choice)
            short.lock.onBackground()
            short.time.advanceBy(choice.duration - 1.milliseconds)
            short.lock.onForeground()
            runCurrent()
            short.assertUnlocked("${choice.name}: one millisecond short")

            val at = unlocked(choice)
            at.lock.onBackground()
            at.time.advanceBy(choice.duration)
            at.lock.onForeground()
            assertLocked(at, "${choice.name}: at the boundary")
        }
    }

    @Test
    fun `while the app stays in the background, the timer of each timeout locks at the boundary`() = runTest {
        for (choice in LockTimeout.entries - LockTimeout.IMMEDIATELY) {
            val app = unlocked(choice)
            app.lock.onBackground()
            advanceTimeBy(choice.duration - 1.milliseconds)
            runCurrent()
            app.assertUnlocked("${choice.name}: one millisecond short")
            advanceTimeBy(1.milliseconds)
            runCurrent()
            assertLocked(app, "${choice.name}: timer at the boundary")
        }
    }

    /**
     * A forward is bound to the lock, so it keeps the lock's deadline itself: the lock's timer may
     * pause in deep sleep and fire late, the registry checks the clock that counts deep sleep. Here the timer never
     * runs (the test's scheduler stays put) while the clock passes the deadline; the forward stops anyway, and one that
     * came back before the deadline keeps running.
     */
    @Test
    fun `a forward stops at the lock's deadline even while the lock's timer is late`() = runTest {
        val registry = TestCoroutineScheduler()
        val app = App(this, LockTimeout.SECONDS_60) { time -> PortForwards(time, StandardTestDispatcher(registry) + Job()) }
        app.lock.unlock()
        runCurrent()
        val rig = ForwardRig(app.forwards)

        val back = rig.forward()
        app.lock.onBackground()
        registry.runCurrent()
        app.time.advanceBy(30.seconds)
        app.lock.onForeground()
        app.time.advanceBy(5.minutes)
        registry.advanceTimeBy(PortForwards.CHECK * 11)
        registry.runCurrent()
        assertIs<PortForwardState.Active>(app.forwards.entries.value.single { it.id == back }.state, "back before the deadline")

        val away = rig.forward()
        app.lock.onBackground()
        registry.runCurrent()
        app.time.advanceBy(60.seconds)
        registry.advanceTimeBy(PortForwards.CHECK)
        registry.runCurrent()
        assertEquals(LockState.Unlocked, app.lock.state.value, "the lock's timer has not fired")
        for (id in listOf(back, away)) {
            assertEquals(PortForwardStopReason.LOCKED, (app.forwards.entries.value.single { it.id == id }.state as PortForwardState.Stopped).reason)
        }
    }

    @Test
    fun `a changed timeout counts from the next trip to the background`() = runTest {
        val app = unlocked(LockTimeout.SECONDS_60)
        app.timeout.value = LockTimeout.MINUTES_5
        app.lock.onBackground()
        advanceTimeBy(5.minutes - 1.milliseconds)
        runCurrent()
        app.assertUnlocked("5 minutes, not the 60 seconds of before")
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertLocked(app, "5 minutes")
    }

    @Test
    fun `immediately waits for a login in the browser and locks when it ends in the background`() = runTest {
        val app = unlocked(LockTimeout.IMMEDIATELY)
        app.pendingLogins.value = 1
        app.lock.onBackground()
        app.time.advanceBy(2.minutes)
        advanceTimeBy(2.minutes)
        runCurrent()
        app.assertUnlocked("the tokens can still be stored")
        app.pendingLogins.value = 0
        runCurrent()
        assertLocked(app, "login ended")
    }

    @Test
    fun `the longest timeout still waits for a login and counts from its end`() = runTest {
        val app = unlocked(LockTimeout.MINUTES_5)
        app.pendingLogins.value = 1
        app.lock.onBackground()
        advanceTimeBy(4.minutes)
        app.pendingLogins.value = 0
        runCurrent()
        advanceTimeBy(5.minutes - 1.milliseconds)
        runCurrent()
        app.assertUnlocked("counts from the login's end")
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertLocked(app, "5 minutes after the login")
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val keyguard get() = shadowOf(application.getSystemService(KeyguardManager::class.java))

    /** Review L4: the platform's own triggers, not a direct call, for every timeout there is. */
    @Test
    fun `the screen turning off locks at once whatever the timeout`() = runTest {
        for (choice in LockTimeout.entries) {
            val app = unlocked(choice)
            val owner = Owner()
            LockTriggers(application, app.lock).register(owner)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            app.assertUnlocked("${choice.name}: in the foreground")
            application.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertLocked(app, "${choice.name}: screen off")
        }
    }

    @Test
    fun `a device locked while the app was away locks it on return whatever the timeout`() = runTest {
        for (choice in LockTimeout.entries) {
            keyguard.setIsDeviceLocked(false)
            val app = unlocked(choice)
            val owner = Owner()
            LockTriggers(application, app.lock).register(owner)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            if (choice == LockTimeout.IMMEDIATELY) {
                // Locked as it left; the locked device on return keeps it locked.
                assertLocked(app, "IMMEDIATELY: away")
                keyguard.setIsDeviceLocked(true)
                owner.lifecycle.currentState = Lifecycle.State.STARTED
                assertEquals(LockState.Locked(), app.lock.state.value, "IMMEDIATELY: back on a locked device")
                assertEquals(VaultState.Locked, app.vault.state.value, "IMMEDIATELY: back on a locked device")
                continue
            }
            runCurrent()
            app.assertUnlocked("${choice.name}: away, within the timeout")
            keyguard.setIsDeviceLocked(true)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            assertLocked(app, "${choice.name}: back on a locked device")
        }
        keyguard.setIsDeviceLocked(false)
    }
}
