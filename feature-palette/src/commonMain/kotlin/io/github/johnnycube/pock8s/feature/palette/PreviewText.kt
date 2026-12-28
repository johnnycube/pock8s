package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.usecase.browse.Unavailable
import io.github.johnnycube.pock8s.feature.palette.resources.Res
import io.github.johnnycube.pock8s.feature.palette.resources.palette_all_namespaces
import io.github.johnnycube.pock8s.feature.palette.resources.palette_choose
import io.github.johnnycube.pock8s.feature.palette.resources.palette_denied
import io.github.johnnycube.pock8s.feature.palette.resources.palette_filter
import io.github.johnnycube.pock8s.feature.palette.resources.palette_filter_inverse
import io.github.johnnycube.pock8s.feature.palette.resources.palette_filter_labels
import io.github.johnnycube.pock8s.feature.palette.resources.palette_filter_labels_and_text
import io.github.johnnycube.pock8s.feature.palette.resources.palette_filtered
import io.github.johnnycube.pock8s.feature.palette.resources.palette_go_to
import io.github.johnnycube.pock8s.feature.palette.resources.palette_go_to_in
import io.github.johnnycube.pock8s.feature.palette.resources.palette_go_to_in_on
import io.github.johnnycube.pock8s.feature.palette.resources.palette_go_to_on
import io.github.johnnycube.pock8s.feature.palette.resources.palette_invalid
import io.github.johnnycube.pock8s.feature.palette.resources.palette_invalid_selector
import io.github.johnnycube.pock8s.feature.palette.resources.palette_needs_selection
import io.github.johnnycube.pock8s.feature.palette.resources.palette_needs_selection_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_no_logs
import io.github.johnnycube.pock8s.feature.palette.resources.palette_no_logs_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_not_here
import io.github.johnnycube.pock8s.feature.palette.resources.palette_not_in_demo
import io.github.johnnycube.pock8s.feature.palette.resources.palette_not_in_demo_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_access
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_activity
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_add_cluster
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_apply
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_detail
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_helm
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_home
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_logs
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_port_forwards
import io.github.johnnycube.pock8s.feature.palette.resources.palette_open_settings
import io.github.johnnycube.pock8s.feature.palette.resources.palette_pick_cluster
import io.github.johnnycube.pock8s.feature.palette.resources.palette_pick_kind
import io.github.johnnycube.pock8s.feature.palette.resources.palette_pick_namespace
import io.github.johnnycube.pock8s.feature.palette.resources.palette_reconcile_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_restricted_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_search
import io.github.johnnycube.pock8s.feature.palette.resources.palette_session_where_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_suspend_where_body
import io.github.johnnycube.pock8s.feature.palette.resources.palette_switch_cluster
import io.github.johnnycube.pock8s.feature.palette.resources.palette_switch_namespace
import io.github.johnnycube.pock8s.feature.palette.resources.palette_write_where_body
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.labels.selectorProblemText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Words and icons for a [Preview]. Names from the cluster are passed through as arguments, never translated. */
internal object PreviewText {
    fun icon(preview: Preview): ImageVector = when (preview) {
        is Preview.GoTo -> if (preview.restricted) Pock8sIcons.Lock else Pock8sIcons.Kind
        is Preview.Choose -> Pock8sIcons.Kind
        is Preview.SwitchCluster -> Pock8sIcons.Cluster
        is Preview.SwitchNamespace -> Pock8sIcons.Namespace
        is Preview.OpenPicker -> when (preview.slot) {
            ContextSlot.CLUSTER -> Pock8sIcons.Cluster
            ContextSlot.NAMESPACE -> Pock8sIcons.Namespace
            ContextSlot.KIND -> Pock8sIcons.Kind
        }
        is Preview.Open -> when (preview.destination) {
            Destination.HOME -> Pock8sIcons.Home
            Destination.SETTINGS -> Pock8sIcons.Settings
            Destination.ADD_CLUSTER -> Pock8sIcons.Add
            Destination.ACCESS -> Pock8sIcons.Key
            Destination.APPLY -> Pock8sIcons.Add
            Destination.HELM -> Pock8sIcons.Kind
            Destination.ACTIVITY, Destination.PORT_FORWARDS -> Pock8sIcons.Activity
        }
        is Preview.Filter, is Preview.Search -> Pock8sIcons.Search
        is Preview.OpenDetail, is Preview.OpenLogs -> Pock8sIcons.ChevronRight
        is Preview.NotAvailable, is Preview.Invalid, is Preview.InvalidSelector -> Pock8sIcons.Blocked
        is Preview.Denied -> Pock8sIcons.Lock
    }

    @Composable
    fun tint(preview: Preview): Color = when (preview) {
        is Preview.NotAvailable, is Preview.Invalid, is Preview.InvalidSelector, is Preview.Denied -> Pock8sTheme.colors.textMuted
        is Preview.GoTo -> if (preview.restricted) Pock8sTheme.colors.textMuted else Pock8sTheme.colors.text
        else -> Pock8sTheme.colors.text
    }

    @Composable
    fun title(preview: Preview): String = when (preview) {
        is Preview.GoTo -> {
            val namespace = preview.namespace?.let { namespaceText(it) }
            val cluster = preview.cluster?.name
            val base = when {
                namespace != null && cluster != null -> stringResource(Res.string.palette_go_to_in_on, preview.plural, namespace, cluster)
                namespace != null -> stringResource(Res.string.palette_go_to_in, preview.plural, namespace)
                cluster != null -> stringResource(Res.string.palette_go_to_on, preview.plural, cluster)
                else -> stringResource(Res.string.palette_go_to, preview.plural)
            }
            filterText(preview.filter, preview.labels)?.let { "$base, ${stringResource(Res.string.palette_filtered, it)}" } ?: base
        }
        is Preview.SwitchCluster -> stringResource(Res.string.palette_switch_cluster, preview.cluster.name)
        is Preview.SwitchNamespace -> stringResource(Res.string.palette_switch_namespace, namespaceText(preview.scope))
        is Preview.OpenPicker -> stringResource(
            when (preview.slot) {
                ContextSlot.CLUSTER -> Res.string.palette_pick_cluster
                ContextSlot.NAMESPACE -> Res.string.palette_pick_namespace
                ContextSlot.KIND -> Res.string.palette_pick_kind
            },
        )
        is Preview.Open -> stringResource(
            when (preview.destination) {
                Destination.HOME -> Res.string.palette_open_home
                Destination.ACTIVITY -> Res.string.palette_open_activity
                Destination.SETTINGS -> Res.string.palette_open_settings
                Destination.PORT_FORWARDS -> Res.string.palette_open_port_forwards
                Destination.ADD_CLUSTER -> Res.string.palette_open_add_cluster
                Destination.ACCESS -> Res.string.palette_open_access
                Destination.APPLY -> Res.string.palette_open_apply
                Destination.HELM -> Res.string.palette_open_helm
            },
        )
        is Preview.Filter -> {
            val text = preview.filter
            val labels = preview.labels
            val inverse = text?.inverse == true
            when {
                labels != null && text != null ->
                    stringResource(Res.string.palette_filter_labels_and_text, labels.text, filterText(text, null).orEmpty())
                labels != null -> stringResource(Res.string.palette_filter_labels, labels.text)
                text != null -> stringResource(if (inverse) Res.string.palette_filter_inverse else Res.string.palette_filter, text.pattern)
                else -> ""
            }
        }
        is Preview.Search -> stringResource(Res.string.palette_search, preview.text)
        is Preview.OpenDetail -> stringResource(Res.string.palette_open_detail, preview.ref.label)
        is Preview.OpenLogs -> stringResource(Res.string.palette_open_logs, preview.ref.label)
        is Preview.NotAvailable -> stringResource(
            when (preview.reason) {
                Unavailable.WRITE_NOT_IN_PALETTE, Unavailable.SESSION_NOT_IN_PALETTE, Unavailable.FLUX_ONLY,
                Unavailable.CRON_JOBS_AND_FLUX,
                -> Res.string.palette_not_here
                Unavailable.NEEDS_SELECTION -> Res.string.palette_needs_selection
                Unavailable.NO_LOGS -> Res.string.palette_no_logs
                Unavailable.NOT_IN_DEMO -> Res.string.palette_not_in_demo
            },
            preview.verb,
        )
        is Preview.Denied -> stringResource(Res.string.palette_denied, preview.verb)
        is Preview.Choose -> stringResource(Res.string.palette_choose, preview.word)
        is Preview.Invalid -> stringResource(Res.string.palette_invalid, preview.input)
        is Preview.InvalidSelector -> stringResource(Res.string.palette_invalid_selector)
    }

    @Composable
    fun body(preview: Preview): String? = when (preview) {
        is Preview.NotAvailable -> stringResource(
            when (preview.reason) {
                Unavailable.WRITE_NOT_IN_PALETTE -> Res.string.palette_write_where_body
                Unavailable.SESSION_NOT_IN_PALETTE -> Res.string.palette_session_where_body
                Unavailable.FLUX_ONLY -> Res.string.palette_reconcile_body
                Unavailable.CRON_JOBS_AND_FLUX -> Res.string.palette_suspend_where_body
                Unavailable.NEEDS_SELECTION -> Res.string.palette_needs_selection_body
                Unavailable.NO_LOGS -> Res.string.palette_no_logs_body
                Unavailable.NOT_IN_DEMO -> Res.string.palette_not_in_demo_body
            },
        )
        is Preview.GoTo -> if (preview.restricted) stringResource(Res.string.palette_restricted_body) else null
        // Worded as on a disabled action: "needs get on pods/log in namespace shop".
        is Preview.Denied -> missingPermissionText(preview.missing)
        is Preview.InvalidSelector -> selectorProblemText(preview.problem)
        else -> null
    }

    @Composable
    private fun namespaceText(scope: NamespaceScope): String = when (scope) {
        is NamespaceScope.Named -> scope.name
        NamespaceScope.All, NamespaceScope.ClusterWide -> stringResource(Res.string.palette_all_namespaces)
    }

    /** As typed: `-l app=api /crash`. */
    private fun filterText(filter: ListFilter.Text?, labels: LabelSelector?): String? = listOfNotNull(
        labels?.let { "-l ${it.text}" },
        filter?.let { (if (it.inverse) "/!" else "/") + it.pattern },
    ).joinToString(" ").ifEmpty { null }
}
