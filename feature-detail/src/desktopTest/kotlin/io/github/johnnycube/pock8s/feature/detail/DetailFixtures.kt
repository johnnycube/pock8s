package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.pod
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.podDetail
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSet
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.replicaSetDetail
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

/**
 * Screen states produced by the real ViewModel over fakes, so screenshots show what the pipeline builds, not a
 * hand-made state that could drift from it.
 */
object DetailFixtures {
    /** Deletes on Deployments are denied, so the overview shows a disabled action with its missing permission. */
    private val access = DetailAccess { namespace, query ->
        if (query.verb == "delete") AccessAnswer.Denied(MissingPermission(query, namespace, Fixtures.ada)) else AccessAnswer.Allowed
    }

    /** [access] null asks the permission cache of the harness's session, as the app does. */
    fun state(
        ref: ObjectRef,
        tab: DetailTab = DetailTab.OVERVIEW,
        access: DetailAccess? = this.access,
        setup: DetailHarness.() -> Unit,
    ): DetailState {
        val harness = DetailHarness()
        harness.setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val viewModel = harness.viewModel(
                ref,
                Dispatchers.Unconfined,
                DetailArgs(harness.cluster, ref, tab, clusterLabel = "LAB"),
                access,
                SavedStateHandle(),
                scope,
            )
            scope.launch { viewModel.state.collect {} }
            return viewModel.state.value
        } finally {
            scope.cancel()
        }
    }

    fun deploymentOverview(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** A deployment as one of the three test roles sees it (backlog M4-3): the role's rules review answers the actions. */
    fun deploymentAs(role: AccessRole): DetailState = state(deployment, access = null) {
        session.actAs(role, "shop")
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** A cert-manager Certificate whose order failed: its condition message runs far past four lines. */
    fun longConditionOverview(): DetailState = state(deployment) {
        val failed = ConditionView("Ready", "False", "Failed", LONG_CONDITION_MESSAGE)
        obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(conditions = listOf(failed) + deploymentDetail.conditions))
    }

    const val LONG_CONDITION_MESSAGE = "The certificate request has failed to complete and will be retried: Failed to wait for order " +
        "resource \"wildcard-internal-example-tls-8-898649572\" to become ready: order is in \"errored\" state: Failed to create " +
        "Order: 400 urn:ietf:params:acme:error:malformed: Error creating new order :: Domain name \"vault.internal.example.com\" is " +
        "redundant with a wildcard domain in the same request. Remove one or the other from the certificate request."

    fun widgetOverview(): DetailState = state(DetailHarness.widget) {
        obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
    }

    fun podOverview(tab: DetailTab = DetailTab.OVERVIEW): DetailState = state(pod, tab) {
        obj(replicaSet).value = ObjectState.Ready(replicaSetDetail)
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        obj(pod).value = ObjectState.Ready(podDetail)
    }

    /** `get pods/log` is denied: Logs stays, disabled, with the permission to ask for; containers do not open. */
    fun logsDenied(tab: DetailTab = DetailTab.OVERVIEW): DetailState = podOverview(tab).let {
        val denied = LogsActionModel(MissingPermission(ActionPermissions.logs(it.ref), "shop", Fixtures.ada))
        it.copy(actions = it.actions.copy(logs = denied))
    }

    fun secretOverview(): DetailState = state(DetailHarness.secret) {
        obj(DetailHarness.secret).value = ObjectState.Ready(Fixtures.secretDetail())
    }

    fun deploymentEvents(): DetailState = state(deployment, DetailTab.EVENTS) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        session.events.stream(NamespaceScope.Named("shop"), deployment).value = EventsState.Ready(
            listOf(
                Fixtures.event("FailedCreate", deployment, EventType.WARNING, count = 4, lastSeen = Fixtures.Now - 2.minutes,
                    message = "Error creating: pods \"api-7d9c-\" is forbidden: exceeded quota: compute, requested: cpu=500m"),
                Fixtures.event("ScalingReplicaSet", deployment, count = 2, lastSeen = Fixtures.Now - 9.minutes,
                    message = "Scaled up replica set api-7d9c to 3"),
            ),
        )
    }

    fun deploymentYaml(text: String = YamlSamples.deployment): DetailState = state(deployment, DetailTab.YAML) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        session.resources.yamls[deployment] = Outcome.Success(text)
    }

    fun unreachable(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        time.advanceBy(3.minutes)
        obj(deployment).value = ObjectState.Unreachable(null, Fixtures.Now, KubeFailure.Unreachable("connection refused"))
    }

    /** The object has not arrived yet. */
    fun loading(): DetailState = state(deployment) {}

    /** The object is there; the Events tab waits for the first sync of its watch. */
    fun eventsLoading(): DetailState = state(deployment, DetailTab.EVENTS) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
    }

    /** The object is there; the YAML request has not answered. */
    fun yamlLoading(): DetailState = deploymentYaml().copy(yaml = YamlTabState.Loading)

    fun caChanged(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Failed(KubeFailure.CaChanged(CaFingerprint("a1".repeat(32)), CaFingerprint("b2".repeat(32))))
    }

    fun forbidden(): DetailState = state(DetailHarness.secret) {
        // Who the read was denied to: the command to copy asks for that subject.
        session.access.subject = Fixtures.ada
        obj(DetailHarness.secret).value = ObjectState.Forbidden(KubeFailure.Forbidden(AccessQuery("get", "", "secrets"), "shop"))
    }

    fun deleted(): DetailState = state(deployment) {
        obj(deployment).value = ObjectState.Ready(deploymentDetail)
        obj(deployment).value = ObjectState.Deleted(null)
    }

    @Composable
    fun Screen(state: DetailState, size: ScreenshotSize, onCopy: (String) -> Unit = {}, onIntent: (DetailIntent) -> Unit = {}) {
        // Phones show the detail full screen with back; tablets show it in the list's pane with close.
        val compact = size == ScreenshotSize.COMPACT
        DetailScreen(state, onIntent, onCopy = onCopy, onBack = if (compact) ({}) else null, onClose = if (compact) null else ({}))
    }
}
