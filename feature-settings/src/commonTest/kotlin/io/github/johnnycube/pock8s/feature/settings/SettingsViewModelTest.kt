package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthProof
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeAppSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeWebBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeLockTimeout
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeRowSize
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeTheme
import io.github.johnnycube.pock8s.domain.usecase.settings.ObserveAppSettings
import io.github.johnnycube.pock8s.domain.usecase.settings.OpenWebLink
import io.github.johnnycube.pock8s.domain.usecase.write.ActionLogCsv
import io.github.johnnycube.pock8s.domain.usecase.write.ExportActionLog
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveActionLogSize
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val store = FakeAppSettingsStore()
    private val verifier = FakeReauthProofVerifier()
    private val prompt = FakeReauthPrompt(verifier)
    private val log = FakeSecurityLog()
    private val navigator = StackNavigator()
    private val actions = FakeActionLogStore()
    private val browser = FakeWebBrowser()
    private var unlocked = true
    private val time = TestTime()
    private val saved = mutableListOf<Pair<String, String>>()
    private var saveResult = SaveResult.SAVED
    private val files = ActionLogFiles { name, csv ->
        saved += name to csv()
        saveResult
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val clusters = FakeClusterRepository()

    private fun useCases(reauth: ReauthPrompt = prompt) = SettingsUseCases(
        observeAppSettings = ObserveAppSettings(store),
        changeTheme = ChangeTheme(store),
        changeRowSize = ChangeRowSize(store),
        changeLockTimeout = ChangeLockTimeout(store, verifier, log, TestTime()),
        reauthenticate = Reauthenticate(reauth),
        observeActionLogSize = ObserveActionLogSize(actions),
        exportActionLog = ExportActionLog(actions),
        openWebLink = OpenWebLink(browser) { unlocked },
        observeClusters = ObserveClusters(clusters),
        actionLogFiles = files,
        clock = time,
        timeSource = time,
    )

    private fun TestScope.settings(reauth: ReauthPrompt = prompt): SettingsViewModel {
        val viewModel = useCases(reauth).viewModel(navigator)
        backgroundScope.launch(dispatcher) { viewModel.state.collect {} }
        return viewModel
    }

    @Test
    fun `shows the stored settings`() = runTest(dispatcher) {
        store.settings.value = AppSettings(ThemeChoice.TRUE_BLACK, LockTimeout.SECONDS_30)
        val state = settings().state.value
        assertEquals(ThemeChoice.TRUE_BLACK, state.theme)
        assertEquals(LockTimeout.SECONDS_30, state.lockTimeout)
        assertEquals(ThemeChoice.entries, state.themes)
        assertEquals(LockTimeout.entries, state.lockTimeouts, "no never, nothing longer than 5 minutes")
        assertFalse(state.busy)
        assertNull(state.notice)
    }

    @Test
    fun `a theme applies at once without a prompt`() = runTest(dispatcher) {
        val settings = settings()
        settings.onIntent(SettingsIntent.SetTheme(ThemeChoice.LIGHT))
        assertEquals(ThemeChoice.LIGHT, store.settings.value.theme)
        assertEquals(ThemeChoice.LIGHT, settings.state.value.theme)
        assertTrue(prompt.asked.isEmpty())
    }

    @Test
    fun `a row size applies at once without a prompt and says when it was not saved`() = runTest(dispatcher) {
        val settings = settings()
        settings.onIntent(SettingsIntent.SetRowSize(RowSize.LARGE))
        assertEquals(RowSize.LARGE, store.settings.value.rowSize)
        assertEquals(RowSize.LARGE, settings.state.value.rowSize)
        assertTrue(prompt.asked.isEmpty())

        store.failure = KubeFailure.Unexpected("settings file not writable")
        settings.onIntent(SettingsIntent.SetRowSize(RowSize.COMPACT))
        assertEquals(RowSize.LARGE, settings.state.value.rowSize)
        assertIs<SettingsNotice.Failed>(settings.state.value.appearanceNotice)
    }

    @Test
    fun `a shorter lock timeout is saved without a prompt`() = runTest(dispatcher) {
        val settings = settings()
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.IMMEDIATELY, settings.state.value.lockTimeout)
        assertTrue(prompt.asked.isEmpty())
        assertNull(settings.state.value.notice)
    }

    @Test
    fun `a longer lock timeout asks for the fingerprint or screen lock first`() = runTest(dispatcher) {
        val settings = settings()
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5))
        assertEquals(listOf<ReauthPurpose>(ReauthPurpose.LengthenLockTimeout(LockTimeout.SECONDS_60, LockTimeout.MINUTES_5)), prompt.asked)
        assertEquals(LockTimeout.MINUTES_5, settings.state.value.lockTimeout)
        assertEquals(SecurityEventKind.LOCK_TIMEOUT_CHANGED, log.events.single().kind)
        assertFalse(settings.state.value.busy)
        assertNull(settings.state.value.notice)
    }

    @Test
    fun `a cancelled prompt changes nothing and says so`() = runTest(dispatcher) {
        prompt.cancel = true
        val settings = settings()
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5))
        assertEquals(LockTimeout.SECONDS_60, settings.state.value.lockTimeout)
        assertEquals(SettingsNotice.Cancelled, settings.state.value.notice)
        assertTrue(log.events.isEmpty())

        settings.onIntent(SettingsIntent.DismissNotice)
        assertNull(settings.state.value.notice)
    }

    @Test
    fun `a prompt that fails says why`() = runTest(dispatcher) {
        val failing = ReauthPrompt { Outcome.Failure(KubeFailure.VaultKeyInvalidated) }
        val settings = settings(failing)
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5))
        assertEquals(SettingsNotice.Failed(KubeFailure.VaultKeyInvalidated), settings.state.value.notice)
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout)
    }

    @Test
    fun `a proof that does not count changes nothing and says so`() = runTest(dispatcher) {
        // A proof the verifier never issued: what a prompt for another change would give.
        val forged = ReauthPrompt { purpose ->
            Outcome.Success(object : ReauthProof {
                override val purpose = purpose
            })
        }
        val settings = settings(forged)
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5))
        assertEquals(SettingsNotice.Refused, settings.state.value.notice)
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout)
    }

    @Test
    fun `while the prompt is open the choices take no taps`() = runTest(dispatcher) {
        val answer = CompletableDeferred<Outcome<ReauthProof>>()
        val waiting = ReauthPrompt { answer.await() }
        val settings = settings(waiting)
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5))
        assertTrue(settings.state.value.busy)
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.SECONDS_60, store.settings.value.lockTimeout)

        answer.complete(Outcome.Failure(KubeFailure.AuthenticationCancelled))
        assertFalse(settings.state.value.busy)
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.IMMEDIATELY, store.settings.value.lockTimeout)
    }

    /** A failed write is a notice in the section it belongs to, not a crash, and nothing changes. */
    @Test
    fun `a setting that cannot be saved says so`() = runTest(dispatcher) {
        store.failure = KubeFailure.Unexpected("settings file not writable")
        val settings = settings()
        settings.onIntent(SettingsIntent.SetTheme(ThemeChoice.LIGHT))
        assertEquals(ThemeChoice.SYSTEM, settings.state.value.theme)
        assertEquals(SettingsNotice.Failed(KubeFailure.Unexpected("settings file not writable")), settings.state.value.appearanceNotice)

        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.SECONDS_60, settings.state.value.lockTimeout)
        assertEquals(SettingsNotice.Failed(KubeFailure.Unexpected("settings file not writable")), settings.state.value.notice)
        assertFalse(settings.state.value.busy)

        settings.onIntent(SettingsIntent.DismissNotice)
        assertNull(settings.state.value.notice)
        assertNull(settings.state.value.appearanceNotice)
    }

    /** A security log that cannot write is a notice too, and the timeout stays. */
    @Test
    fun `a change the security log cannot record says so`() = runTest(dispatcher) {
        log.failure = IllegalStateException("security log not writable")
        val settings = settings()
        settings.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.IMMEDIATELY))
        assertEquals(LockTimeout.SECONDS_60, settings.state.value.lockTimeout)
        assertIs<SettingsNotice.Failed>(settings.state.value.notice)
        assertFalse(settings.state.value.busy)
    }

    /** Rotation or process death: a new ViewModel shows what the store kept, nothing lives only in the old one. */
    @Test
    fun `a recreated screen shows the chosen settings`() = runTest(dispatcher) {
        val first = settings()
        first.onIntent(SettingsIntent.SetTheme(ThemeChoice.DARK))
        first.onIntent(SettingsIntent.SetLockTimeout(LockTimeout.SECONDS_30))
        val second = settings().state.value
        assertEquals(ThemeChoice.DARK, second.theme)
        assertEquals(LockTimeout.SECONDS_30, second.lockTimeout)
    }

    @Test
    fun `the licences open one level deeper so Back returns to the settings`() = runTest(dispatcher) {
        navigator.navigate(Route.Settings)
        val settings = settings()
        settings.onIntent(SettingsIntent.OpenLicences)
        assertEquals(Route.Licences, navigator.stack.value.top)
        navigator.back()
        assertEquals(Route.Settings, navigator.stack.value.top)
    }

    @Test
    fun `the privacy policy opens in the browser and the settings stay`() = runTest(dispatcher) {
        navigator.navigate(Route.Settings)
        val settings = settings()
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(listOf(WebLink.PRIVACY), browser.opened.toList())
        assertNull(settings.state.value.linkNotOpened)
        assertEquals(Route.Settings, navigator.stack.value.top, "Back in the browser returns to the settings")
    }

    @Test
    fun `a link that did not open says so until it opens or is dismissed or the screen is left`() = runTest(dispatcher) {
        navigator.navigate(Route.Home)
        navigator.drill(Route.Settings)
        browser.installed = false
        val settings = settings()
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(WebLink.PRIVACY, settings.state.value.linkNotOpened)
        settings.onIntent(SettingsIntent.DismissNotice)
        assertNull(settings.state.value.linkNotOpened)

        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        browser.installed = true
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(listOf(WebLink.PRIVACY), browser.opened.toList(), "a tap that opened nothing holds the next one not back")
        assertNull(settings.state.value.linkNotOpened)

        time.advanceBy(2.seconds)
        browser.installed = false
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(WebLink.PRIVACY, settings.state.value.linkNotOpened)
        navigator.back()
        assertNull(settings.state.value.linkNotOpened, "system Back goes past the screen")
    }

    @Test
    fun `a double tap opens the address once and a later tap opens it again`() = runTest(dispatcher) {
        val settings = settings()
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        time.advanceBy(150.milliseconds)
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(1, browser.opened.size)
        time.advanceBy(1.seconds)
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(2, browser.opened.size)
    }

    @Test
    fun `a tap that raced the lock opens nothing and says nothing`() = runTest(dispatcher) {
        val settings = settings()
        unlocked = false
        settings.onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY))
        assertEquals(emptyList(), browser.opened.toList())
        assertNull(settings.state.value.linkNotOpened)
    }

    @Test
    fun `back returns to where the user came from or Home`() = runTest(dispatcher) {
        navigator.navigate(Route.Home)
        navigator.drill(Route.Settings)
        settings().onIntent(SettingsIntent.Back)
        assertEquals(Route.Home, navigator.stack.value.top)

        navigator.navigate(Route.Settings)
        settings().onIntent(SettingsIntent.Back)
        assertEquals(Route.Home, navigator.stack.value.top)
    }

    @Test
    fun `the action log knows whether the demo cluster is there`() = runTest(dispatcher) {
        val settings = settings()
        clusters.save(Fixtures.cluster(id = "lab"))
        assertEquals(false, settings.state.value.demo)
        clusters.save(Fixtures.cluster(id = ClusterId.DEMO.value, name = "demo", code = "DEMO"))
        assertEquals(true, settings.state.value.demo)
        clusters.remove(ClusterId.DEMO)
        assertEquals(false, settings.state.value.demo)
    }

    @Test
    fun `the action log shows its size and exports as a CSV named for the day`() = runTest(dispatcher) {
        val settings = settings()
        assertEquals(0, settings.state.value.actionLogSize)
        actions.append(Fixtures.actionLogEntry())
        assertEquals(1, settings.state.value.actionLogSize)

        settings.onIntent(SettingsIntent.ExportActionLog)

        val (name, csv) = saved.single()
        assertEquals("pock8s-actions-2026-12-05.csv", name)
        assertEquals(ActionLogCsv.HEADER.joinToString(",") { "\"$it\"" }, csv.lineSequence().first())
        assertEquals(2, csv.trimEnd().lines().size)
        assertEquals(ExportNotice.SAVED, settings.state.value.exportNotice)
        assertFalse(settings.state.value.exporting)
    }

    @Test
    fun `a cancelled save says nothing and a failed one says so`() = runTest(dispatcher) {
        actions.append(Fixtures.actionLogEntry())
        val settings = settings()
        saveResult = SaveResult.CANCELLED
        settings.onIntent(SettingsIntent.ExportActionLog)
        assertNull(settings.state.value.exportNotice)

        saveResult = SaveResult.FAILED
        settings.onIntent(SettingsIntent.ExportActionLog)
        assertEquals(ExportNotice.FAILED, settings.state.value.exportNotice)
        settings.onIntent(SettingsIntent.DismissNotice)
        assertNull(settings.state.value.exportNotice)
    }
}

internal class StackNavigator : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(Route.Home))
    override val stack: StateFlow<DrillStack> = mutableStack

    override fun navigate(route: Route) {
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun replaceTop(route: Route) {
        mutableStack.value = mutableStack.value.replaceTop(route)
    }

    override fun back(): Boolean {
        val canPop = mutableStack.value.canPop
        mutableStack.value = mutableStack.value.pop()
        return canPop
    }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) = Unit

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}
