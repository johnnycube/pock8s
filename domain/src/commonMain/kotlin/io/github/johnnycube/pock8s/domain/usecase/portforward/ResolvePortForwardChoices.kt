package io.github.johnnycube.pock8s.domain.usecase.portforward

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** One port the start screen offers. */
data class PortChoice(
    /** The pod's port; null when a service names a port that no container of the chosen pod declares. */
    val podPort: Int?,
    /** The port's name, as the container or the service names it. Untrusted text. */
    val name: String?,
    /** The container that declares it, or null for a service port. Untrusted text. */
    val container: String?,
    /** `TCP`, `UDP` or `SCTP`, as declared. */
    val protocol: String,
    /** The service's own port, when the choice came from a service. */
    val servicePort: Int? = null,
) {
    /** Port-forward carries TCP to one known port. */
    val forwardable: Boolean get() = podPort != null && protocol == TCP

    /** A port named for TLS, or a usual TLS port: the address to open starts with `https://`. A guess for comfort only. */
    val tls: Boolean get() = name?.lowercase()?.let { it == "https" || it.endsWith("-https") || it == "tls" } == true ||
        (podPort ?: servicePort) in TLS_PORTS

    companion object {
        const val TCP: String = "TCP"
        private val TLS_PORTS = setOf(443, 8443, 6443, 9443)
    }
}

/** What a port-forward can reach from an object. */
sealed interface PortForwardChoices {
    /** [pod] is the target; [via] the service it was resolved from. [ports] may be empty: the user types one. */
    data class Ready(val pod: ObjectRef, val via: ObjectRef?, val ports: List<PortChoice>) : PortForwardChoices

    data class Failed(val reason: Reason) : PortForwardChoices

    sealed interface Reason {
        data class Kube(val failure: KubeFailure) : Reason

        /** The service selects no pods by label (an external or headless service without a selector). */
        data object NoSelector : Reason

        /** No pod the service selects is ready. */
        data object NoReadyPod : Reason

        /** Neither a pod nor a service. */
        data object NotForwardable : Reason
    }
}

/**
 * The ports a forward from [ref] can reach (spec, "Port-forward", "Where it starts"). A pod offers the ports its
 * containers declare. A service resolves to a pod once, as `kubectl port-forward svc/…` does: among the pods its
 * selector matches the ready ones, the oldest first, and each service port maps to that pod's port: its `targetPort`
 * as a number, a named one looked up in the pod's containers, none given as the service's port. Reads only.
 */
@Inject
class ResolvePortForwardChoices(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef): PortForwardChoices {
        if (ref.namespace == null || (ref.kind != GroupKind.POD && ref.kind != GroupKind.SERVICE)) {
            return PortForwardChoices.Failed(PortForwardChoices.Reason.NotForwardable)
        }
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return failed(opened.failure)
        }
        val detail = when (val read = read(session, ref)) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> return failed(read.failure)
        }
        if (ref.kind == GroupKind.POD) return PortForwardChoices.Ready(ref, null, containerPorts(detail))
        return service(session, ref, detail)
    }

    private suspend fun service(session: ClusterSession, ref: ObjectRef, service: ObjectDetail): PortForwardChoices {
        val namespace = ref.namespace ?: return PortForwardChoices.Failed(PortForwardChoices.Reason.NotForwardable)
        val selector = (service.content.at("spec", "selector") as? FieldNode.Fields)?.entries.orEmpty()
            .mapNotNull { field -> (field.value as? FieldNode.Text)?.value?.let { field.name to it } }
        if (selector.isEmpty()) return PortForwardChoices.Failed(PortForwardChoices.Reason.NoSelector)
        val labels = selector.joinToString(",") { (key, value) -> "$key=$value" }
        val listed = withTimeoutOrNull(READ_WAIT) {
            session.resources.watchTable(PODS, NamespaceScope.Named(namespace), Selectors(labels = labels))
                .first { it is ListState.Ready || it is ListState.Forbidden || it is ListState.Failed || it is ListState.Unreachable }
        } ?: return failed(KubeFailure.Timeout)
        val rows = when (listed) {
            is ListState.Ready -> listed.table.rows
            is ListState.Forbidden -> return failed(listed.failure)
            is ListState.Failed -> return failed(listed.failure)
            is ListState.Unreachable -> return failed(listed.cause)
            is ListState.Syncing -> return failed(KubeFailure.Timeout)
        }
        // kubectl takes the best pod; here only a ready one, the oldest first, since it has served the longest.
        val pod = rows.filter { it.health.state == HealthState.HEALTHY }
            .sortedWith(compareBy(nullsLast()) { it.createdAt })
            .firstOrNull()?.ref ?: return PortForwardChoices.Failed(PortForwardChoices.Reason.NoReadyPod)
        val podDetail = when (val read = read(session, pod)) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> return failed(read.failure)
        }
        val declared = containerPorts(podDetail)
        val ports = items(service.content.at("spec", "ports")).map { port ->
            val number = number(port["port"])
            val name = text(port["name"])
            val protocol = text(port["protocol"]) ?: PortChoice.TCP
            val podPort = when (val target = port["targetPort"]) {
                null -> number
                is FieldNode.Text -> declared.firstOrNull { it.name == target.value && it.protocol == protocol }?.podPort
                else -> number(target)
            }
            PortChoice(podPort?.takeIf(PortForwardTarget::isPodPort), name, null, protocol, servicePort = number)
        }
        return PortForwardChoices.Ready(pod, ref, ports)
    }

    private suspend fun read(session: ClusterSession, ref: ObjectRef): Outcome<ObjectDetail> {
        val state = withTimeoutOrNull(READ_WAIT) { session.resources.observe(ref).first { it !is ObjectState.Loading } }
            ?: return Outcome.Failure(KubeFailure.Timeout)
        return when (state) {
            is ObjectState.Ready -> Outcome.Success(state.detail)
            is ObjectState.Deleted -> Outcome.Failure(KubeFailure.NotFound(ref))
            is ObjectState.Forbidden -> Outcome.Failure(state.failure)
            is ObjectState.Unreachable -> Outcome.Failure(state.cause)
            is ObjectState.Failed -> Outcome.Failure(state.failure)
            ObjectState.Loading -> Outcome.Failure(KubeFailure.Timeout)
        }
    }

    /** The ports of the main containers. Init containers end before anyone could connect. */
    private fun containerPorts(pod: ObjectDetail): List<PortChoice> = items(pod.content.at("spec", "containers")).flatMap { container ->
        val name = text(container["name"])
        items(container["ports"]).mapNotNull { port ->
            val number = number(port["containerPort"])?.takeIf(PortForwardTarget::isPodPort) ?: return@mapNotNull null
            PortChoice(number, text(port["name"]), name, text(port["protocol"]) ?: PortChoice.TCP)
        }
    }

    private fun failed(failure: KubeFailure) = PortForwardChoices.Failed(PortForwardChoices.Reason.Kube(failure))

    private fun items(node: FieldNode?): List<FieldNode.Fields> =
        (node as? FieldNode.Items)?.values.orEmpty().filterIsInstance<FieldNode.Fields>()

    private fun text(node: FieldNode?): String? = (node as? FieldNode.Text)?.value

    private fun number(node: FieldNode?): Int? = (node as? FieldNode.Numeric)?.literal?.toIntOrNull()

    private companion object {
        val PODS = ResourceType(GroupVersionKind(GroupKind.POD, "v1"), "pods", namespaced = true, verbs = setOf("get", "list", "watch"))

        /** A read for the start screen; the list and the detail use the same ports with their own waits. */
        val READ_WAIT = 15.seconds
    }
}
