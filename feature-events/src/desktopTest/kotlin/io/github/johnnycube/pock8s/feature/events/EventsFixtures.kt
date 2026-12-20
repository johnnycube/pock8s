package io.github.johnnycube.pock8s.feature.events

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Screen states produced by the real ViewModel over fakes. */
object EventsFixtures {
    fun state(
        port: EventsState,
        warningsOnly: Boolean = false,
        grouped: Boolean = true,
        subject: AccessSubject? = null,
    ): EventsScreenState {
        val harness = EventsHarness()
        // Who the server says the credential is: a 403 names that subject in the command to copy.
        harness.session.access.subject = subject
        harness.stream().value = port
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val saved = SavedStateHandle(mapOf("events.warningsOnly" to warningsOnly, "events.grouped" to grouped))
            val viewModel = harness.viewModel(Dispatchers.Unconfined, savedState = saved, viewModelScope = scope)
            scope.launch { viewModel.state.collect {} }
            return viewModel.state.value
        } finally {
            scope.cancel()
        }
    }

    fun ready(events: List<KubeEvent> = EventsHarness.stream, warningsOnly: Boolean = false, grouped: Boolean = true): EventsScreenState =
        state(EventsState.Ready(events), warningsOnly, grouped)

    fun unreachable(): EventsScreenState = state(
        EventsState.Unreachable(
            EventsHarness.stream,
            Fixtures.Now,
            KubeFailure.Unreachable("no route to host"),
        ),
    )
        .let { it.copy(now = Fixtures.Now + kotlin.time.Duration.parse("4m")) }

    fun forbidden(subject: AccessSubject? = Fixtures.ada): EventsScreenState =
        state(EventsState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "events"), "shop")), subject = subject)

    fun failed(): EventsScreenState = state(EventsState.Failed(KubeFailure.Server(500, "etcdserver: request timed out")))

    fun loginRequired(): EventsScreenState = state(EventsState.Failed(KubeFailure.LoginRequired(IdentityId("ada"))))
}
