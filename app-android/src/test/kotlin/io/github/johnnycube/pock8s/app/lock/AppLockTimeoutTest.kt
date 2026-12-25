package io.github.johnnycube.pock8s.app.lock

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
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
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The background timeout as a setting: every choice on both paths, the timer while the app stays away and the check on
 * return after the process was frozen, on a fake monotonic clock, one millisecond either side of the boundary. Every
 * lock keeps what a lock guarantees: sessions disposed and the vault locked. Robolectric for the screen-off broadcast
 * and the keyguard that `LockTriggers` reads.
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

        /** What the login that started last was given (`PendingLogins.newestLimit`). */
        var loginLimit = PendingLogins.LONGEST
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
            loginTimeout = { loginLimit },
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
     * A forward is bound to the lock, so it keeps the lock's deadline itself: the lock's timer may pause in deep sleep
     * and fire late, the registry checks the clock that counts deep sleep. Here the timer never runs (the test's
     * scheduler stays put) while the clock passes the deadline; the forward stops anyway, and one that came back before
     * the deadline keeps running.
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
            assertEquals(
                PortForwardStopReason.LOCKED,
                (
                    app.forwards.entries.value.single {
                        it.id == id
                    }.state as PortForwardState.Stopped
                    ).reason,
            )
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

    /**
     * The process was frozen during a login in the browser, so the login's own five minutes ran out unheard and it
     * still counts as waiting when the app returns. Hours later the app must not open.
     */
    @Test
    fun `a login that ran out while the app was frozen does not keep it open on return`() = runTest {
        for (choice in LockTimeout.entries) {
            val app = unlocked(choice)
            app.pendingLogins.value = 1
            runCurrent()
            app.lock.onBackground()
            app.time.advanceBy(8.hours)
            app.lock.onForeground()
            assertLocked(app, "${choice.name}: the login's end comes after the return")
            app.pendingLogins.value = 0
            runCurrent()
            assertEquals(1, app.sessions.disposeAllCount, "${choice.name}: the late end does not lock a second time")
        }
    }

    @Test
    fun `a login that ran out while the app was frozen locks also when its end comes before the return`() = runTest {
        for (choice in LockTimeout.entries) {
            val app = unlocked(choice)
            app.pendingLogins.value = 1
            runCurrent()
            app.lock.onBackground()
            app.time.advanceBy(8.hours)
            app.pendingLogins.value = 0
            runCurrent()
            assertLocked(app, "${choice.name}: counted from the login's own end, not from the moment it was heard")
            app.lock.onForeground()
            runCurrent()
            assertEquals(1, app.sessions.disposeAllCount, "${choice.name}: one lock")
        }
    }

    @Test
    fun `on return from a login the timeout counts from the end of its five minutes`() = runTest {
        val short = unlocked(LockTimeout.SECONDS_60)
        short.time.advanceBy(1.minutes)
        short.pendingLogins.value = 1
        runCurrent()
        short.time.advanceBy(1.minutes)
        short.lock.onBackground()
        // Four minutes until the login's end, then the 60 seconds.
        short.time.advanceBy(5.minutes - 1.milliseconds)
        short.lock.onForeground()
        runCurrent()
        short.assertUnlocked("one millisecond short")

        val at = unlocked(LockTimeout.SECONDS_60)
        at.pendingLogins.value = 1
        runCurrent()
        at.lock.onBackground()
        at.time.advanceBy(6.minutes)
        at.lock.onForeground()
        assertLocked(at, "at the boundary")
    }

    /** The bound holds without the login's word as well: a timer runs for it, and the forwards know the moment. */
    @Test
    fun `a login that never ends does not hold off the background timer for good`() = runTest {
        val app = unlocked(LockTimeout.SECONDS_60)
        app.pendingLogins.value = 1
        app.lock.onBackground()
        advanceTimeBy(6.minutes - 1.milliseconds)
        runCurrent()
        app.assertUnlocked("five minutes for the login, 60 seconds for the timeout")
        advanceTimeBy(1.milliseconds)
        runCurrent()
        assertLocked(app, "timer")
    }

    @Test
    fun `a second login that starts later gets its own five minutes`() = runTest {
        val app = unlocked(LockTimeout.IMMEDIATELY)
        app.pendingLogins.value = 1
        runCurrent()
        app.time.advanceBy(4.minutes)
        app.pendingLogins.value = 2
        runCurrent()
        app.lock.onBackground()
        app.time.advanceBy(4.minutes)
        app.lock.onForeground()
        runCurrent()
        app.assertUnlocked("the second login has a minute left")
    }

    /** A person who set a longer time to act on the phone has up to eight minutes for a login, and the lock waits as long. */
    @Test
    fun `a login holds the lock off for its own limit and no longer`() = runTest {
        val app = unlocked(LockTimeout.IMMEDIATELY)
        app.loginLimit = 8.minutes
        app.pendingLogins.value = 1
        runCurrent()
        // The setting changed while the login ran: it keeps what it was given.
        app.loginLimit = 5.minutes
        app.lock.onBackground()
        app.time.advanceBy(8.minutes - 1.milliseconds)
        app.lock.onForeground()
        app.assertUnlocked("the login has a millisecond left")
        app.lock.onBackground()
        app.time.advanceBy(1.milliseconds)
        app.lock.onForeground()
        assertLocked(app, "at the login's limit")
    }

    @Test
    fun `a shorter login that starts later takes nothing from the one that waits`() = runTest {
        val app = unlocked(LockTimeout.IMMEDIATELY)
        app.loginLimit = 8.minutes
        app.pendingLogins.value = 1
        runCurrent()
        app.loginLimit = 5.minutes
        app.time.advanceBy(1.minutes)
        app.pendingLogins.value = 2
        runCurrent()
        app.lock.onBackground()
        app.time.advanceBy(6.minutes)
        app.lock.onForeground()
        app.assertUnlocked("the first login has a minute left")
        app.lock.onBackground()
        app.time.advanceBy(1.minutes)
        app.lock.onForeground()
        assertLocked(app, "at the later of the two limits")
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val keyguard get() = shadowOf(application.getSystemService(KeyguardManager::class.java))

    /** The platform's own triggers, not a direct call, for every timeout there is. */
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

    /** Through the platform's triggers, on the device's two clocks: the app goes to the background and is frozen there. */
    private class Away(val app: App) {
        val clocks = FakeDeviceClocks()
        val screen = FakeScreen()
        val owner = Owner()

        init {
            LockTriggers(ApplicationProvider.getApplicationContext<Application>(), app.lock, clocks, screen).register(owner)
        }

        /** The screen-off broadcast the freezer held, delivered now. */
        fun heldScreenOff() {
            ApplicationProvider.getApplicationContext<Application>().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
        }

        fun leave() {
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            owner.lifecycle.currentState = Lifecycle.State.CREATED
        }

        /** Frozen: neither the timer nor a broadcast runs, only the clocks move. */
        fun awake(time: kotlin.time.Duration) {
            clocks.awake(time)
            app.time.advanceBy(time)
        }

        fun asleep(time: kotlin.time.Duration) {
            clocks.asleep(time)
            app.time.advanceBy(time)
        }

        fun comeBack() {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }
    }

    /**
     * Android 14 and newer hold a frozen app's screen-off broadcast until it returns, and it arrived after the first
     * frame. A device that slept had its screen off, so the return locks, before the frame.
     */
    @Test
    fun `a device that slept while the app was away locks it on return within every timeout`() = runTest {
        for (choice in LockTimeout.entries) {
            val away = Away(unlocked(choice))
            away.leave()
            runCurrent()
            if (choice == LockTimeout.IMMEDIATELY) {
                assertLocked(away.app, "IMMEDIATELY: locked as it left")
            } else {
                away.app.assertUnlocked("${choice.name}: away")
            }
            away.awake(1.seconds)
            away.asleep(2.seconds)
            away.awake(1.seconds)
            away.comeBack()
            if (choice == LockTimeout.IMMEDIATELY) {
                // Locked as it left; the return locks once more, as it does on a locked device.
                assertEquals(LockState.Locked(), away.app.lock.state.value, "IMMEDIATELY: still locked")
                runCurrent()
                assertEquals(VaultState.Locked, away.app.vault.state.value, "IMMEDIATELY: the vault is locked")
                assertEquals(2, away.app.sessions.disposeAllCount, "IMMEDIATELY: left, then the return")
                continue
            }
            assertLocked(away.app, "${choice.name}: slept 2 seconds")
        }
    }

    @Test
    fun `a device that stayed awake keeps the app open on return within the timeout`() = runTest {
        for (choice in LockTimeout.entries - LockTimeout.IMMEDIATELY) {
            val away = Away(unlocked(choice))
            away.leave()
            away.awake(choice.duration - 1.milliseconds)
            away.comeBack()
            runCurrent()
            away.app.assertUnlocked("${choice.name}: awake, one millisecond short")
        }
    }

    @Test
    fun `a device that stayed awake past the timeout locks the app on return`() = runTest {
        for (choice in LockTimeout.entries - LockTimeout.IMMEDIATELY) {
            val away = Away(unlocked(choice))
            away.leave()
            away.awake(choice.duration)
            away.comeBack()
            assertLocked(away.app, "${choice.name}: awake, at the timeout")
        }
    }

    /**
     * The lock lands in `ProcessLifecycleOwner`'s ON_START, which runs in the first activity's `onStart`, before its
     * first frame: an observer that starts after the triggers, as every screen does, already sees the lock, and the
     * lock's state never says unlocked after the return.
     */
    @Test
    fun `after a sleep the lock is set before anything that starts with the app sees the state`() = runTest {
        val away = Away(unlocked(LockTimeout.MINUTES_5))
        val seenAtStart = mutableListOf<LockState>()
        away.owner.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    seenAtStart += away.app.lock.state.value
                }
            },
        )
        val emitted = mutableListOf<LockState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { away.app.lock.state.collect { emitted += it } }
        away.leave()
        away.asleep(1.seconds)
        emitted.clear()
        away.comeBack()
        assertEquals(listOf<LockState>(LockState.Unlocked, LockState.Locked()), seenAtStart, "first start, then the return")
        assertEquals(listOf<LockState>(LockState.Locked()), emitted, "no state but the lock after the return")
    }

    /**
     * After the return locked, the prompt opens; the screen-off the freezer held arrives 100 to 390 ms later with the
     * screen on. It must not close that prompt, and it must still lock an app that is unlocked.
     */
    @Test
    fun `the held screen-off after a sleep lock leaves the prompt open`() = runTest {
        val away = Away(unlocked(LockTimeout.SECONDS_60))
        away.leave()
        away.asleep(10.seconds)
        away.comeBack()
        assertLocked(away.app, "slept")
        away.app.lock.unlockOnResume()
        assertEquals(LockState.Unlocking, away.app.lock.state.value, "the prompt is open")
        away.heldScreenOff()
        assertEquals(LockState.Unlocking, away.app.lock.state.value, "the stale screen-off closed nothing")
        runCurrent()
        assertEquals(LockState.Unlocked, away.app.lock.state.value, "the prompt's unlock counts")
        assertEquals(VaultState.Unlocked, away.app.vault.state.value, "the prompt's unlock counts")
        assertEquals(1, away.app.sessions.disposeAllCount, "one lock, the return's")
    }

    @Test
    fun `a screen-off that arrives with the screen on still locks an unlocked app`() = runTest {
        val away = Away(unlocked(LockTimeout.MINUTES_5))
        away.leave()
        away.awake(3.minutes)
        away.comeBack()
        runCurrent()
        away.app.assertUnlocked("back within the timeout, the device awake (music playing)")
        away.heldScreenOff()
        assertLocked(away.app, "the held screen-off")
    }
}
