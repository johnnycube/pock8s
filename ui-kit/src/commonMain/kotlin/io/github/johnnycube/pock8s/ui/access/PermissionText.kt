package io.github.johnnycube.pock8s.ui.access

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.permission
import io.github.johnnycube.pock8s.ui.resources.permission_in_namespace
import io.github.johnnycube.pock8s.ui.resources.permission_needs
import org.jetbrains.compose.resources.stringResource

/**
 * A permission in words, the same on every screen: `patch on deployments.apps/scale in namespace shop`. The resource
 * is spelled as `kubectl auth can-i --list` and My Access spell it. The parts are the cluster's text, so the result
 * must be drawn with `UntrustedText`.
 *
 * The object's name is left out on purpose: what a user asks an admin for is the permission on the resource.
 */
@Composable
fun permissionText(query: AccessQuery, namespace: String?): String = if (namespace == null) {
    stringResource(Res.string.permission, query.verb, query.target)
} else {
    stringResource(Res.string.permission_in_namespace, query.verb, query.target, namespace)
}

/** What a disabled action shows: `needs patch on deployments.apps/scale in namespace shop`. */
@Composable
fun missingPermissionText(missing: MissingPermission): String =
    stringResource(Res.string.permission_needs, permissionText(missing.query, missing.namespace))
