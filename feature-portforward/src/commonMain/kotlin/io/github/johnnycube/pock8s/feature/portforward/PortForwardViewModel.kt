package io.github.johnnycube.pock8s.feature.portforward

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.forward.UrlScheme
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.write.WindowRequest
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.guard.confirmationWithoutSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/**
 * The start screen of a forward (backlog M5-4): from a pod, or from a service, which resolves once to its oldest ready
 * pod, as kubectl does. It lists the ports the pod declares, takes another one, and a local port (empty for a free one).
 *
 * A forward is a write: Start asks [PortForwardUseCases.planWrite] what it needs, shows the confirmation or the
 * read-only notice, and hands the answer to `StartPortForward`, which goes through the write gate. Where the guard asks
 * for no sheet, the tap on Start is the answer. Once confirmed the forward belongs to the app's registry, not to this
 * screen: leaving it keeps the forward, which the activity tray lists and stops. Nothing starts by itself, also not
 * when a saved route comes back after the process died: only the inputs are kept.
 *
 * After the first forward that listens the screen asks for notifications once, while Android still shows its dialog:
 * without them the forward cannot outlive the screen (spec, "Port-forward").
 */
class PortForwardViewModel(
    private val route: Route.PortForward,
    private val useCases: PortForwardUseCases,
    private val navigator: Navigator,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val mutableState = MutableStateFlow(
        PortForwardScreenState(
            ref = route.ref,
            selected = savedState.get<Int>(SELECTED_KEY)?.takeIf { it >= 0 },
            customPort = savedState.get<String>(CUSTOM_KEY).orEmpty(),
            localPort = savedState.get<String>(LOCAL_KEY).orEmpty(),
        ),
    )
    private var follow: Job? = null

    val state: StateFlow<PortForwardScreenState> = mutableState.asStateFlow()

    init {
        resolve()
    }

    fun onIntent(intent: PortForwardIntent) {
        when (intent) {
            is PortForwardIntent.SelectPort -> edit { it.copy(selected = intent.index) }
            is PortForwardIntent.CustomPort -> edit(intent.edit) { it.copy(customPort = cleanPort(intent.text), selected = null) }
            is PortForwardIntent.LocalPort -> edit(intent.edit) { it.copy(localPort = cleanPort(intent.text)) }
            PortForwardIntent.Start -> plan()
            is PortForwardIntent.Confirm -> {
                val step = mutableState.value.step as? StartStep.Confirm ?: return
                start(step.forward, intent.confirmation)
            }
            PortForwardIntent.CancelConfirm -> mutableState.update { it.copy(step = StartStep.Editing) }
            PortForwardIntent.OpenWriteWindow -> openWindow()
            PortForwardIntent.Stop -> (mutableState.value.step as? StartStep.Started)?.let { useCases.stop(it.id) }
            PortForwardIntent.ShowActivity -> navigator.drill(Route.Activity)
            PortForwardIntent.Retry -> if (mutableState.value.choices is ChoicesState.Failed) resolve()
            is PortForwardIntent.Resolve -> Route.resolving(route.cluster, intent.failure)?.let(navigator::drill)
            PortForwardIntent.Back -> navigator.back()
        }
    }

    /** [edit] is the number of a text field's change. It counts also while nothing can be changed. */
    private fun edit(edit: Int = 0, change: (PortForwardScreenState) -> PortForwardScreenState) {
        val now = mutableState.updateAndGet {
            (if (it.step.idle) change(it).copy(step = StartStep.Editing) else it).copy(typed = maxOf(it.typed, edit))
        }
        savedState[SELECTED_KEY] = now.selected ?: -1
        savedState[CUSTOM_KEY] = now.customPort
        savedState[LOCAL_KEY] = now.localPort
    }

    private fun resolve() {
        mutableState.update { it.copy(choices = ChoicesState.Loading, access = AccessState.Checking) }
        viewModelScope.launch {
            when (val choices = useCases.resolve(route.cluster, route.ref)) {
                is PortForwardChoices.Ready -> {
                    val firstForwardable = choices.ports.indexOfFirst { it.forwardable }.takeIf { it >= 0 }
                    mutableState.update { state ->
                        // A saved choice stays when it still points at a port that can be forwarded.
                        val kept = state.selected?.takeIf { choices.ports.getOrNull(it)?.forwardable == true }
                        val selected = if (savedState.contains(SELECTED_KEY)) kept else firstForwardable
                        state.copy(choices = ChoicesState.Ready(choices.pod, choices.via, choices.ports), selected = selected)
                    }
                    checkAccess(choices)
                }
                is PortForwardChoices.Failed -> mutableState.update {
                    it.copy(choices = ChoicesState.Failed(choices.reason), access = AccessState.Unknown)
                }
            }
        }
    }

    /** Both verbs of `pods/portforward` on the pod itself, also when the forward started from a service. */
    private suspend fun checkAccess(choices: PortForwardChoices.Ready) {
        val missing = coroutineScope {
            ActionPermissions.forwarding(choices.pod).map { query ->
                async { (useCases.checkAccess(route.cluster, choices.pod.namespace, query) as? AccessAnswer.Denied)?.missing }
            }.awaitAll().firstOrNull { it != null }
        }
        mutableState.update { it.copy(access = missing?.let(AccessState::Missing) ?: AccessState.Unknown) }
    }

    private fun plan() {
        val current = mutableState.value
        if (!current.canStart) return
        follow?.cancel()
        val forward = current.target ?: return
        mutableState.update { it.copy(step = StartStep.Planning) }
        viewModelScope.launch {
            val request = PortForwardRequests.request(forward)
            when (val plan = useCases.planWrite(route.cluster, request)) {
                is WritePlan.Ready -> {
                    val implicit = confirmationWithoutSheet(plan.friction)
                    if (implicit != null) {
                        start(forward, implicit)
                    } else {
                        mutableState.update {
                            it.copy(step = StartStep.Confirm(WriteTarget.of(plan.cluster, plan.request), plan.friction, forward))
                        }
                    }
                }
                is WritePlan.NeedsWriteWindow ->
                    mutableState.update { it.copy(step = StartStep.NeedsWindow(WriteTarget.of(plan.cluster, request))) }
                is WritePlan.Refused -> failed(StartFailure.Refused(plan.reason))
                is WritePlan.Failed -> failed(StartFailure.Forward(PortForwardFailure.Kube(plan.failure)))
            }
        }
    }

    private fun openWindow() {
        val step = mutableState.value.step as? StartStep.NeedsWindow ?: return
        viewModelScope.launch {
            when (useCases.requestWriteWindow(route.cluster)) {
                // Planned again: inside the window a production forward asks for the typed port.
                is WindowRequest.Opened, is WindowRequest.Failed -> {
                    mutableState.update { it.copy(step = StartStep.Editing) }
                    plan()
                }
                WindowRequest.Cancelled, WindowRequest.ProofRejected -> mutableState.update { it.copy(step = step) }
            }
        }
    }

    private fun start(forward: PortForwardTarget, confirmation: Confirmation) {
        val scheme = if (mutableState.value.choice?.tls == true) UrlScheme.HTTPS else UrlScheme.HTTP
        val via = (mutableState.value.choices as? ChoicesState.Ready)?.via
        follow?.cancel()
        mutableState.update { it.copy(step = StartStep.Connecting) }
        viewModelScope.launch {
            useCases.start(route.cluster, forward, confirmation, via, scheme).collect { progress ->
                when (progress) {
                    is PortForwardStart.Connecting -> Unit
                    is PortForwardStart.Active -> {
                        follow(progress.id, forward.podPort)
                        askForNotifications()
                    }
                    is PortForwardStart.Failed -> failed(StartFailure.Forward(progress.failure))
                    // The window closed meanwhile: planned again, which shows the read-only notice.
                    PortForwardStart.RequiresWriteWindow -> {
                        mutableState.update { it.copy(step = StartStep.Editing) }
                        plan()
                    }
                    is PortForwardStart.Rejected -> failed(StartFailure.Rejected)
                    is PortForwardStart.Refused -> failed(StartFailure.TicketRefused(progress.reason))
                }
            }
        }
    }

    /** The started forward as the registry has it, so this screen says when it stops, from wherever it was stopped. */
    private fun follow(id: String, podPort: Int) {
        follow?.cancel()
        follow = viewModelScope.launch {
            useCases.observe().collect { entries ->
                val entry = entries.firstOrNull { it.id == id } ?: return@collect
                mutableState.update { it.copy(step = StartStep.Started(id, podPort, entry.url, entry.state)) }
            }
        }
    }

    private suspend fun askForNotifications() {
        if (useCases.checkNotifications() == NotificationPermission.NOT_ASKED) useCases.requestNotifications()
    }

    private fun failed(failure: StartFailure) {
        mutableState.update { it.copy(step = StartStep.Failed(failure)) }
    }

    private companion object {
        const val SELECTED_KEY = "portforward.selected"
        const val CUSTOM_KEY = "portforward.custom"
        const val LOCAL_KEY = "portforward.local"
    }
}

/** What a port takes of [text], for its field and its ViewModel: the digits, as many as the largest port has. */
internal fun cleanPort(text: String): String = text.filter(Char::isDigit).take(PORT_DIGITS)

private const val PORT_DIGITS = 5
