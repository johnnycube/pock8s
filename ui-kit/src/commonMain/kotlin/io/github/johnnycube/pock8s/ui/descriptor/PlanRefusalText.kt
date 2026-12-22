package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_body_too_large
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_controls_the_cluster
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_grants_rights
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_imported
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_invalid_name
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_namespace_changed
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_namespace_on_cluster_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_no_descriptor
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_no_name
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_no_namespace
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_no_such_action
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_not_declared
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_not_in_use
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_not_offered
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_not_this_object
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_object_unreadable
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_other_kind
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_other_version
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_scope_not_declared
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_target_not_served
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_unsupported_call
import io.github.johnnycube.pock8s.ui.resources.descriptor_refusal_writes_a_secret
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Why a descriptor's action was not prepared, in the screen's words (M6-1 leftover, A1 re-review): the domain and the
 * engine hold the code only, and no code carries text of the object or the file.
 */
@Composable
fun planRefusalText(refusal: PlanRefusal): String = stringResource(planRefusalWords(refusal))

internal fun planRefusalWords(refusal: PlanRefusal): StringResource = when (refusal) {
    PlanRefusal.NO_DESCRIPTOR -> Res.string.descriptor_refusal_no_descriptor
    PlanRefusal.NOT_IN_USE -> Res.string.descriptor_refusal_not_in_use
    PlanRefusal.NO_SUCH_ACTION -> Res.string.descriptor_refusal_no_such_action
    PlanRefusal.OBJECT_UNREADABLE -> Res.string.descriptor_refusal_object_unreadable
    PlanRefusal.OTHER_KIND -> Res.string.descriptor_refusal_other_kind
    PlanRefusal.OTHER_VERSION -> Res.string.descriptor_refusal_other_version
    PlanRefusal.NO_NAME -> Res.string.descriptor_refusal_no_name
    PlanRefusal.NO_NAMESPACE -> Res.string.descriptor_refusal_no_namespace
    PlanRefusal.NAMESPACE_CHANGED -> Res.string.descriptor_refusal_namespace_changed
    PlanRefusal.INVALID_NAME -> Res.string.descriptor_refusal_invalid_name
    PlanRefusal.IMPORTED -> Res.string.descriptor_refusal_imported
    PlanRefusal.NOT_OFFERED -> Res.string.descriptor_refusal_not_offered
    PlanRefusal.GRANTS_RIGHTS -> Res.string.descriptor_refusal_grants_rights
    PlanRefusal.NOT_THIS_OBJECT -> Res.string.descriptor_refusal_not_this_object
    PlanRefusal.UNSUPPORTED_CALL -> Res.string.descriptor_refusal_unsupported_call
    PlanRefusal.TARGET_NOT_SERVED -> Res.string.descriptor_refusal_target_not_served
    PlanRefusal.CONTROLS_THE_CLUSTER -> Res.string.descriptor_refusal_controls_the_cluster
    PlanRefusal.NOT_DECLARED -> Res.string.descriptor_refusal_not_declared
    PlanRefusal.SCOPE_NOT_DECLARED -> Res.string.descriptor_refusal_scope_not_declared
    PlanRefusal.NAMESPACE_ON_CLUSTER_KIND -> Res.string.descriptor_refusal_namespace_on_cluster_kind
    PlanRefusal.WRITES_A_SECRET -> Res.string.descriptor_refusal_writes_a_secret
    PlanRefusal.BODY_TOO_LARGE -> Res.string.descriptor_refusal_body_too_large
}
