package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef

/**
 * A delete as `PrepareAction` builds it from the object it read: the facts its tier rests on, which only the domain may
 * set ([StandardChange.Delete] has a private constructor and an internal factory). [controller] is the kind of the
 * controlling owner.
 */
internal fun readDelete(
    kind: GroupKind,
    namespace: String?,
    name: String,
    controller: GroupKind? = null,
    finalizers: Boolean = false,
    propagation: Propagation = Propagation.BACKGROUND,
    uid: String = "uid-$name",
): ActionRequest = ActionRequest(ActionVerb.DELETE, kind, namespace, listOf(name))
    .revised(change = StandardChange.Delete.read(ObjectRef(kind, namespace, name), propagation, uid, controller, finalizers))
