@file:UseSerializers(
    ClusterIdSerializer::class,
    DetailTabSerializer::class,
    GroupKindSerializer::class,
    LabelSelectorSerializer::class,
    ListFilterSerializer::class,
    LogOptionsSerializer::class,
    LogTargetSerializer::class,
    NamespaceScopeSerializer::class,
    ObjectRefSerializer::class,
)

package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * Every screen the app can show, as data. Features navigate by route, never by calling each other, so they stay
 * independent modules. Routes are serializable so the back stack survives process death; the format is the shell's
 * choice (this module depends on serialization core only).
 *
 * Use cases speak [NavTarget], because the domain cannot see this module; [from] is the one mapping.
 */
@Serializable
sealed interface Route {
    @Serializable
    @SerialName("home")
    data object Home : Route

    @Serializable
    @SerialName("clusters")
    data object Clusters : Route

    @Serializable
    @SerialName("import")
    data object ImportCluster : Route

    @Serializable
    @SerialName("settings")
    data object Settings : Route

    /** The fonts and libraries in pock8s and their licences, reached from Settings. */
    @Serializable
    @SerialName("licences")
    data object Licences : Route

    /**
     * The full texts of one entry of [Licences]. [entry] is the id of the index (`kube-kmp`), nothing else, so a route of a
     * saved stack cannot make the screen read another file. Expanded windows show it beside the list.
     */
    @Serializable
    @SerialName("licence")
    data class LicenceText(val entry: String) : Route

    /**
     * The user's descriptor files, reached from Settings. The route holds nothing else: an open trust prompt is the
     * screen's memory only, so a restored route lists a file not yet trusted as such and never trusts it.
     */
    @Serializable
    @SerialName("descriptors")
    data object Descriptors : Route

    /** The app lock screen. No use case leads here; the shell shows it when the vault locks. */
    @Serializable
    @SerialName("lock")
    data object Lock : Route

    /** The activity tray: the port-forwards of every cluster, running or ended. */
    @Serializable
    @SerialName("activity")
    data object Activity : Route

    @Serializable
    @SerialName("list")
    data class ResourceList(
        override val cluster: ClusterId,
        val kind: GroupKind,
        val scope: NamespaceScope,
        val filter: ListFilter? = null,
        val fieldSelector: String? = null,
        val ownerUid: String? = null,
        /**
         * A label selector the user filtered the list by: a tapped label, `team=shop`, or a selector typed in the
         * palette or the filter field. Unlike a [filter] that came with a drill (the pods of a Deployment are the list
         * itself), it is a filter on the list: Back drops it first and stays on the list ([DrillStack.back]). Saved as
         * its text and checked again on restore.
         */
        val labelFilter: LabelSelector? = null,
    ) : ClusterRoute

    @Serializable
    @SerialName("detail")
    data class Detail(override val cluster: ClusterId, val ref: ObjectRef, val tab: DetailTab = DetailTab.OVERVIEW) : ClusterRoute

    @Serializable
    @SerialName("events")
    data class Events(override val cluster: ClusterId, val scope: NamespaceScope) : ClusterRoute

    /**
     * The log of a container, a pod or a workload's pods. Holds the target and the options only: the lines live in the
     * screen's memory and never in saved state, because logs may contain secrets.
     */
    @Serializable
    @SerialName("logs")
    data class Logs(override val cluster: ClusterId, val target: LogTarget, val options: LogOptions = LogOptions()) : ClusterRoute

    /**
     * A shell in [container] of [pod]. Holds the target only: what the shell prints lives in the screen's memory and
     * never in saved state, and a route restored after the process died shows the closed state, never a new shell.
     */
    @Serializable
    @SerialName("terminal")
    data class Terminal(override val cluster: ClusterId, val pod: ObjectRef, val container: String) : ClusterRoute

    /**
     * Starting a port-forward from [ref], a pod or a service. Holds the object only: the ports are chosen on the screen,
     * and a route restored after the process died starts nothing until the user taps Start again.
     */
    @Serializable
    @SerialName("port-forward")
    data class PortForward(override val cluster: ClusterId, val ref: ObjectRef) : ClusterRoute

    /**
     * Editing the YAML of [ref]. Holds the object only: the draft lives in the screen's memory and never in saved
     * state, because it may hold what the user typed into a Secret. A route restored after the process died says the
     * draft is gone and opens the object again.
     */
    @Serializable
    @SerialName("edit")
    data class Edit(override val cluster: ClusterId, val ref: ObjectRef) : ClusterRoute

    /**
     * Applying a manifest on [cluster]. Holds the cluster and the default [namespace] for objects that name none, and
     * nothing else: the manifest's text, its objects and their problems live in the screen's memory and never in saved
     * state, because the text may hold a Secret. [namespace] is null when the screen was opened from a list of all
     * namespaces. A route restored after the process died says the manifest was not stored.
     */
    @Serializable
    @SerialName("apply")
    data class Apply(override val cluster: ClusterId, val namespace: String? = null) : ClusterRoute

    /**
     * The Helm releases of [scope] on [cluster], from the labels of Helm's storage Secrets. Holds the scope only: what
     * the list read lives in the screen's memory.
     */
    @Serializable
    @SerialName("helm-releases")
    data class HelmReleases(override val cluster: ClusterId, val scope: NamespaceScope) : ClusterRoute

    /**
     * One Helm release: its overview, history, manifest and values, at [revision] or the newest when null. Holds the
     * names only, which the screen checks as Helm's before it reads; the values shown through a reveal are the screen's
     * memory only and never saved, as a Secret's are.
     */
    @Serializable
    @SerialName("helm-release")
    data class HelmRelease(
        override val cluster: ClusterId,
        val namespace: String,
        val release: String,
        val revision: Int? = null,
    ) : ClusterRoute

    /** Name, environment, server and TLS of one cluster, and its removal. [section] is the part to open at, null for the top. */
    @Serializable
    @SerialName("cluster-settings")
    data class ClusterSettings(override val cluster: ClusterId, val section: ClusterSettingsSection? = null) : ClusterRoute

    /**
     * The CA the cluster's server presents: confirm it on first use, or see why a changed CA blocks the cluster. Cluster
     * screens open it on `CaChanged` and `TlsUntrusted` ([FailurePrompt]).
     */
    @Serializable
    @SerialName("server-trust")
    data class ServerTrust(override val cluster: ClusterId) : ClusterRoute

    /**
     * The cluster's OIDC identity: its state, the login in the browser and the consent for this server. Cluster screens
     * open it on `LoginRequired` and `ConsentRequired` ([FailurePrompt]).
     */
    @Serializable
    @SerialName("cluster-login")
    data class ClusterLogin(override val cluster: ClusterId) : ClusterRoute

    /**
     * The phone's prompt for the key of the cluster's client certificate, after `ClientKeyNeedsAuthentication`. It asks as
     * soon as it opens, so only a tap opens it, never [FailurePrompt].
     */
    @Serializable
    @SerialName("confirm-identity")
    data class ConfirmIdentity(override val cluster: ClusterId) : ClusterRoute

    /**
     * Adds the token or client certificate the vault no longer has for the cluster. Cluster screens open it on
     * `CredentialMissing` ([FailurePrompt]).
     */
    @Serializable
    @SerialName("cluster-credential")
    data class ClusterCredential(override val cluster: ClusterId) : ClusterRoute

    /**
     * My Access: what the cluster's credential may do in [namespace], as `kubectl auth can-i --list` prints it. One
     * namespace by name, because a rules review describes exactly one.
     */
    @Serializable
    @SerialName("access")
    data class Access(override val cluster: ClusterId, val namespace: String) : ClusterRoute

    companion object {
        fun from(target: NavTarget): Route = when (target) {
            NavTarget.Home -> Home
            NavTarget.Clusters -> Clusters
            NavTarget.ImportCluster -> ImportCluster
            NavTarget.Settings -> Settings
            NavTarget.Activity -> Activity
            is NavTarget.ResourceList ->
                ResourceList(target.cluster, target.kind, target.scope, target.filter, target.fieldSelector, target.ownerUid)
            is NavTarget.Detail -> Detail(target.cluster, target.ref, target.tab)
            is NavTarget.Events -> Events(target.cluster, target.scope)
            is NavTarget.Logs -> Logs(target.cluster, target.target, target.options)
            is NavTarget.Access -> Access(target.cluster, target.namespace)
            is NavTarget.Apply -> Apply(target.cluster, target.namespace)
            is NavTarget.HelmReleases -> HelmReleases(target.cluster, target.scope)
        }

        /**
         * The screen that resolves [failure] for [cluster] when only the user can (`KubeFailure.resolution`), else null.
         * Local network access has no screen: the failure's own state explains it and its action asks in place.
         */
        fun resolving(cluster: ClusterId, failure: KubeFailure): Route? = when (failure.resolution) {
            FailureResolution.LOGIN -> ClusterLogin(cluster)
            FailureResolution.SERVER_TRUST -> ServerTrust(cluster)
            FailureResolution.CONFIRM_IDENTITY -> ConfirmIdentity(cluster)
            FailureResolution.ADD_CREDENTIAL -> ClusterCredential(cluster)
            FailureResolution.LOCAL_NETWORK, null -> null
        }
    }
}

/**
 * A route that shows objects of one cluster. It carries the cluster id instead of following the active cluster, so a
 * restored or deep back stack never shows one cluster's objects under another cluster's chip, and the shell can drop
 * the routes of a removed cluster.
 */
@Serializable
sealed interface ClusterRoute : Route {
    val cluster: ClusterId
}

/** A part of the cluster's settings another screen can open it at. */
@Serializable
enum class ClusterSettingsSection {
    @SerialName("metrics")
    METRICS,
}
