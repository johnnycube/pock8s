package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.palette.PaletteCommand
import io.github.johnnycube.pock8s.domain.palette.PaletteParser
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess

/**
 * Asks RBAC about the verb a palette line would run on the object on screen, before it runs, so the palette names the
 * missing permission instead of opening a screen that fails (spec, "RBAC-aware UI": a forbidden action stays visible,
 * disabled, with the reason).
 *
 * It fills [PaletteContext.denied] for that one verb; [ResolvePaletteCommand] decides what a denied verb becomes. The
 * answer comes from the permission cache of the cluster's session, and unknown is not denied. The question names the
 * object, so a permission granted for that object alone counts. Every verb with an action goes through
 * [ActionPermissions].
 */
@Inject
class CheckPaletteVerb(private val checkAccess: CheckAccess) {
    suspend operator fun invoke(input: String, context: PaletteContext): PaletteContext {
        val selection = context.selection ?: return context
        val cluster = context.browse?.cluster?.id ?: return context
        // Verb words are reserved, so no kind can take one and the parser needs no catalog to see it.
        val verb = (PaletteParser { false }.parse(input) as? PaletteCommand.Verb)?.verb ?: return context
        val action = verb.actionVerb ?: return context
        val type = context.catalog?.find(selection.kind) ?: return context
        return when (val answer = checkAccess(cluster, selection.namespace, ActionPermissions.of(action, type, selection.name))) {
            is AccessAnswer.Denied -> context.copy(denied = context.denied + (verb to answer.missing))
            AccessAnswer.Allowed, AccessAnswer.Unknown -> context
        }
    }
}
