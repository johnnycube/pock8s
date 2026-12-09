package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * One request per verb of the reviewed table, in the shape its row accepts, for tests that walk every write. Only `domain`
 * attaches a standard change in main code (`PrepareAction`); these fixtures build requests with one for tests, so they
 * sit behind the test fixtures' marker, which only test compilations enable.
 */
@WriteAuthorityFixture
object StandardFixtures {
    /** A request with [change] on one object, as `PrepareAction` builds it, or any other a test needs to see refused. */
    fun request(verb: ActionVerb, kind: GroupKind, namespace: String?, name: String, change: StandardChange?): ActionRequest =
        ActionRequest.forTests(verb, kind, namespace, listOf(name), change = change)

    fun reviewed(verb: ActionVerb): ActionRequest? {
        fun on(kind: GroupKind, namespace: String?, name: String, change: StandardChange) =
            request(verb, kind, namespace, name, change)
        return when (verb) {
            ActionVerb.RESTART -> on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.Restart("2026-12-08T10:00:00Z"))
            ActionVerb.PAUSE_ROLLOUT -> on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.Paused(true))
            ActionVerb.RESUME_ROLLOUT -> on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.Paused(false))
            ActionVerb.UNDO_ROLLOUT -> on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.UndoTo(2, "api-5d4f", "uid-api"))
            ActionVerb.CORDON -> on(GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(true))
            ActionVerb.UNCORDON -> on(GroupKind.NODE, null, "node-1", StandardChange.Unschedulable(false))
            ActionVerb.SUSPEND -> on(GroupKind.CRON_JOB, "shop", "nightly", StandardChange.Suspended(true))
            ActionVerb.RESUME -> on(GroupKind.CRON_JOB, "shop", "nightly", StandardChange.Suspended(false))
            ActionVerb.RUN_NOW -> on(GroupKind.CRON_JOB, "shop", "nightly", StandardChange.RunJob("nightly-manual-a1b2c", "uid-nightly"))
            ActionVerb.LABEL ->
                on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet()))
            ActionVerb.ANNOTATE ->
                on(GroupKind.DEPLOYMENT, "shop", "api", StandardChange.Metadata(MetadataField.ANNOTATIONS, emptyMap(), setOf("note")))
            else -> null
        }
    }
}
