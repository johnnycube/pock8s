package io.github.johnnycube.pock8s.ui.action

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.MetadataEdit
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** The steps of a standard action over a screen and its outcomes, at every width and in both themes. */
class ActionFlowScreenshotTest {
    @Test
    fun scaleConfirm() = ScreenshotMatrix.capture("action-scale-confirm") { Host(it.layoutClass, ActionFlowState(step = SCALE_CONFIRM)) }

    @Test
    fun scaleInput() = ScreenshotMatrix.capture("action-scale-input") {
        Host(it.layoutClass, ActionFlowState(step = ActionStep.ScaleInput(WEB, "40000", before = 4, invalid = true)))
    }

    @Test
    fun labelsInput() = ScreenshotMatrix.capture("action-labels-input") {
        Host(it.layoutClass, ActionFlowState(step = LABELS))
    }

    @Test
    fun undoInput() = ScreenshotMatrix.capture("action-undo-input") { Host(it.layoutClass, ActionFlowState(step = UNDO)) }

    @Test
    fun deleteInput() = ScreenshotMatrix.capture("action-delete-input") {
        Host(it.layoutClass, ActionFlowState(step = ActionStep.DeleteInput(WEB, Propagation.FOREGROUND)))
    }

    @Test
    fun typedWaitsForTheDryRun() = ScreenshotMatrix.capture("action-typed-dry-run", height = 900) {
        Host(it.layoutClass, ActionFlowState(step = TYPED))
    }

    /** No answer to the dry run: said as such, not as a refusal, with Dry run to ask again; the name stays closed. */
    @Test
    fun typedDryRunWithoutAnswer() = ScreenshotMatrix.capture("action-typed-dry-run-unanswered", height = 900) {
        Host(it.layoutClass, ActionFlowState(step = TYPED.copy(dryRun = DryRun.Unanswered)))
    }

    /** An unknown run now names the Job it may have made. */
    @Test
    fun unknownRunNow() = ScreenshotMatrix.capture("action-unknown-run-now", height = 500) {
        val target = LAB.copy(kind = "CronJob", names = listOf("nightly"))
        val job = ObjectRef(GroupKind.JOB, "shop", "nightly-manual-a1b2c")
        Host(it.layoutClass, ActionFlowState(notice = ActionNotice.Unknown(NIGHTLY, StandardAction.RUN_NOW, target, job)))
    }

    @Test
    fun notices() = ScreenshotMatrix.capture("action-notices", height = 1100) { Notices() }

    @Test
    fun largeFont() = ScreenshotMatrix.captureLargeFont("action-scale-confirm", height = 1500) {
        Host(LayoutClass.COMPACT, ActionFlowState(step = SCALE_CONFIRM))
    }

    @Test
    fun labelsLargeFont() = ScreenshotMatrix.captureLargeFont("action-labels-input", height = 1700) {
        Host(LayoutClass.COMPACT, ActionFlowState(step = LABELS))
    }

    @Test
    fun noticesLargeFont() = ScreenshotMatrix.captureLargeFont("action-notices", height = 2800) { Notices() }

    @Composable
    private fun Host(layout: LayoutClass, state: ActionFlowState) = ActionFlowHost(state, layout, onEvent = {})

    /** Each notice on its own strip: a success with Undo, a delete counting down, a failure, a refusal, an unknown outcome. */
    @Composable
    private fun Notices() = Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val states = listOf(
            ActionFlowState(notice = ActionNotice.Done(WEB, StandardAction.SCALE, ActionFacts(StandardAction.SCALE, 4, 2), false, INVERSE)),
            ActionFlowState(
                step = ActionStep.Counting(WEB, StandardAction.DELETE, PROD, ActionFacts(StandardAction.DELETE), 3.2.seconds, 5.seconds),
            ),
            ActionFlowState(notice = ActionNotice.Failed(NODE, StandardAction.CORDON, KubeFailure.Server(409, "the object was modified"))),
            ActionFlowState(notice = ActionNotice.NotSent(NIGHTLY, StandardAction.SUSPEND, NotSentReason.ALREADY_DONE)),
            ActionFlowState(notice = ActionNotice.Unknown(WEB, StandardAction.DELETE, PROD)),
        )
        // The unknown outcome names the object in full, so its strip is the tallest.
        states.forEachIndexed { index, state ->
            val weight = if (index == states.lastIndex) 2.5f else 1f
            Box(Modifier.fillMaxSize().weight(weight)) { ActionFlowHost(state, LayoutClass.COMPACT, onEvent = {}) }
        }
    }

    private companion object {
        val WEB = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        val NODE = ObjectRef(GroupKind.NODE, null, "node-1")
        val NIGHTLY = ObjectRef(GroupKind.CRON_JOB, "shop", "nightly")
        val LAB = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Deployment", listOf("web"))
        val PROD = WriteTarget("PRD", "prod-eu-1", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
        val INVERSE = InverseAction(StandardAction.SCALE, ActionInput.Replicas(4))
        val SCALE_CONFIRM = ActionStep.Confirm(
            WEB,
            StandardAction.SCALE,
            PROD,
            ActionFacts(StandardAction.SCALE, 4, 0),
            Friction.ConfirmSheet(holdToConfirm = true),
        )
        val LABELS = ActionStep.MetadataInput(
            WEB,
            StandardAction.EDIT_LABELS,
            "tier=web\nteam=shop checkout",
            mapOf("app" to "web", "team" to "shop"),
            MetadataEdit.Refused(2, MetadataEdit.Problem.LABEL_VALUE),
        )
        val UNDO = ActionStep.UndoInput(
            WEB,
            listOf(
                RolloutRevision(5, "web-7d9f", null, listOf("registry.example.com/shop/web:1.8.2"), "image to 1.8.2", current = true),
                RolloutRevision(4, "web-6c8e", null, listOf("registry.example.com/shop/web:1.8.1", "envoy:1.30"), null, current = false),
                RolloutRevision(3, "web-5b7d", null, listOf("registry.example.com/shop/web:1.8.0"), "rollback test", current = false),
            ),
            chosen = 4,
        )
        val TYPED = ActionStep.Confirm(
            ObjectRef(GroupKind("example.com", "Gadget"), "shop", "blue"),
            StandardAction.EDIT_LABELS,
            LAB.copy(kind = "Gadget", names = listOf("blue")),
            ActionFacts(StandardAction.EDIT_LABELS, metadata = MetadataEdit.Parsed(mapOf("tier" to "gold"), setOf("old"))),
            Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "blue", false),
            DryRun.Running,
        )
    }
}
