package io.github.johnnycube.pock8s.domain.action

import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import kotlin.test.Test
import kotlin.test.assertEquals

class OfferedActionsTest {
    private fun actions(detail: ObjectDetail?, type: io.github.johnnycube.pock8s.domain.model.ResourceType) =
        OfferedActions.of(type, detail?.ref?.name ?: "x", detail).map { it.action }

    private fun withSpec(detail: ObjectDetail, vararg spec: Pair<String, FieldNode>) =
        detail.copy(content = fields("spec" to fields(*spec)))

    @Test
    fun eachKindOffersItsActionsInTheSheetOrder() {
        assertEquals(
            listOf(
                StandardAction.SCALE,
                StandardAction.RESTART,
                StandardAction.PAUSE_ROLLOUT,
                StandardAction.UNDO_ROLLOUT,
                StandardAction.EDIT_LABELS,
                StandardAction.EDIT_ANNOTATIONS,
                StandardAction.DELETE,
            ),
            actions(Fixtures.deploymentDetail(), Fixtures.deployments),
        )
        assertEquals(
            listOf(StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS, StandardAction.DELETE),
            actions(null, Fixtures.pods),
        )
        // An unknown CRD with a scale subresource scales; nothing else is offered for it beyond the generic actions.
        assertEquals(
            listOf(StandardAction.SCALE, StandardAction.EDIT_LABELS, StandardAction.EDIT_ANNOTATIONS, StandardAction.DELETE),
            actions(Fixtures.widgetDetail(), Fixtures.widgets),
        )
    }

    @Test
    fun theTogglesFollowTheObjectAndOfferBothWhenNobodyReadIt() {
        val node = ObjectDetail(io.github.johnnycube.pock8s.domain.model.ObjectRef(Fixtures.nodes.groupKind, null, "n1"), "uid", "1")
        assertEquals(StandardAction.CORDON, actions(node, Fixtures.nodes).first())
        assertEquals(StandardAction.UNCORDON, actions(withSpec(node, "unschedulable" to FieldNode.Bool(true)), Fixtures.nodes).first())
        assertEquals(listOf(StandardAction.CORDON, StandardAction.UNCORDON), actions(null, Fixtures.nodes).take(2))

        val cron = ObjectDetail(io.github.johnnycube.pock8s.domain.model.ObjectRef(Fixtures.cronJobs.groupKind, "shop", "c"), "uid", "1")
        assertEquals(listOf(StandardAction.SUSPEND, StandardAction.RUN_NOW), actions(cron, Fixtures.cronJobs).take(2))
        assertEquals(StandardAction.RESUME, actions(withSpec(cron, "suspend" to FieldNode.Bool(true)), Fixtures.cronJobs).first())

        val paused = withSpec(Fixtures.deploymentDetail(), "paused" to FieldNode.Bool(true))
        assertEquals(StandardAction.RESUME_ROLLOUT, actions(paused, Fixtures.deployments)[2])
    }

    @Test
    fun eachActionAsksForItsPermissionOnTheObjectByName() {
        val offered = OfferedActions.of(Fixtures.cronJobs, "nightly").associate { it.action to it.permission }
        assertEquals(AccessQuery("patch", "batch", "cronjobs", name = "nightly"), offered[StandardAction.SUSPEND])
        assertEquals(AccessQuery("create", "batch", "jobs"), offered[StandardAction.RUN_NOW])
        assertEquals(AccessQuery("patch", "batch", "cronjobs", name = "nightly"), offered[StandardAction.EDIT_ANNOTATIONS])
        assertEquals(AccessQuery("delete", "batch", "cronjobs", name = "nightly"), offered[StandardAction.DELETE])
        val scale = OfferedActions.of(Fixtures.deployments, "api").first { it.action == StandardAction.SCALE }
        assertEquals(AccessQuery("patch", "apps", "deployments", subresource = "scale", name = "api"), scale.permission)
    }
}

class MetadataEditTest {
    @Test
    fun linesSetOrRemoveAsKubectlSpellsThem() {
        assertEquals(
            MetadataEdit.Parsed(mapOf("app" to "web", "example.com/tier" to ""), setOf("old")),
            MetadataEdit.parse("app=web\n example.com/tier= \nold-\n", MetadataField.LABELS),
        )
        // An annotation value is the rest of the line, with its own `=` and spaces.
        assertEquals(
            MetadataEdit.Parsed(mapOf("note" to "a = b, c"), emptySet()),
            MetadataEdit.parse("note=a = b, c", MetadataField.ANNOTATIONS),
        )
    }

    @Test
    fun aLineThatIsNotAChangeIsNamed() {
        fun refused(text: String, field: MetadataField = MetadataField.LABELS) = MetadataEdit.parse(text, field) as? MetadataEdit.Refused
        assertEquals(MetadataEdit.Refused(1, MetadataEdit.Problem.EMPTY), refused("\n  \n"))
        assertEquals(MetadataEdit.Refused(2, MetadataEdit.Problem.NOT_A_CHANGE), refused("a=b\njust words"))
        assertEquals(MetadataEdit.Refused(1, MetadataEdit.Problem.NOT_A_CHANGE), refused("=value"))
        assertEquals(MetadataEdit.Refused(1, MetadataEdit.Problem.KEY), refused("Bad/Prefix/x=1"))
        assertEquals(MetadataEdit.Refused(1, MetadataEdit.Problem.LABEL_VALUE), refused("a=not valid"))
        assertEquals(MetadataEdit.Refused(2, MetadataEdit.Problem.DUPLICATE), refused("a=1\na-"))
        assertEquals(
            MetadataEdit.Refused(1, MetadataEdit.Problem.MASKED),
            refused("${SecretMasking.LAST_APPLIED}-", MetadataField.ANNOTATIONS),
        )
        assertEquals(MetadataEdit.Refused(1, MetadataEdit.Problem.TOO_LONG), refused("a=" + "x".repeat(70_000), MetadataField.ANNOTATIONS))
    }
}
