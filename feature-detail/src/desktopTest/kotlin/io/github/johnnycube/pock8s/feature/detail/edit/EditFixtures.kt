package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The edit screen's states, made by the real ViewModel over [EditCluster], with the real section editor. */
object EditFixtures {
    /** The ViewModel kept running: for tests that tap and watch the screen follow. */
    class Live(val server: EditCluster = EditCluster(), savedState: SavedStateHandle = SavedStateHandle()) {
        val navigator = RecordingNavigator()
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel: EditViewModel = EditViewModelTest.useCases(server.rig)
            .viewModel(
                EditArgs(server.cluster, server.ref),
                navigator,
                savedState,
                YamlEditorFactory.Sections,
                Dispatchers.Unconfined,
                scope,
            )
            .also { viewModel -> scope.launch { viewModel.state.collect {} } }

        val editor: SectionYamlEditor get() = viewModel.editor as SectionYamlEditor

        /** The user's edit of the open block, as typing it would leave it. */
        fun type(old: String, new: String) {
            val field = editor.openField()!!
            field.setTextAndPlaceCursorAtEnd(field.text.toString().replace(old, new))
        }

        fun review(): EditStep.Review {
            viewModel.onIntent(EditIntent.Review)
            return viewModel.state.value.step as EditStep.Review
        }

        /** [keyboard]: the software keyboard's insets from the window's bottom; none on the desktop. */
        @Composable
        fun Screen(keyboard: WindowInsets = WindowInsets(0, 0, 0, 0)) {
            val state by viewModel.state.collectAsState()
            EditScreen(state, viewModel.editor, viewModel::onIntent, keyboard = keyboard)
        }
    }

    /** Editing on a GitOps-managed object, after a dry run the server refused with a cause at a line. */
    fun editing(): Live = Live(EditCluster().apply { labels = mapOf("kustomize.toolkit.fluxcd.io/name" to "apps") }).apply {
        server.dryRunFailure = KubeFailure.Invalid(
            listOf(InvalidCause("spec.replicas", "FieldValueInvalid", "must be greater than or equal to 0")),
        )
        type("replicas: 2", "replicas: -1")
        viewModel.onIntent(EditIntent.Review)
    }

    /** The dry run's diff on the lab cluster: the user's change and the server's default. */
    fun diff(view: DiffView = DiffView.LIST): Live = Live().apply {
        type("replicas: 2", "replicas: 3")
        type("image: nginx:1.25", "image: nginx:1.27")
        review()
        viewModel.onIntent(EditIntent.ShowDiff(view))
    }

    /** On production after an overwrite: the server's warnings above the diff, and the name to type. */
    fun warnings(): Live {
        val rig = EditRig()
        val live = Live(EditCluster(rig, rig.prod.profile.id))
        kotlinx.coroutines.runBlocking { rig.openWindow(rig.prod.profile.id) }
        live.server.warnings = listOf(
            "spec.template.spec.containers[0].image: the tag latest is not pinned",
            "would violate PodSecurity \"restricted:latest\": allowPrivilegeEscalation != false",
        )
        live.type("image: nginx:1.25", "image: nginx:1.27")
        val review = live.review()
        live.server.change(image = "nginx:1.26")
        live.viewModel.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt, held = true)))
        live.viewModel.onIntent(EditIntent.Overwrite)
        live.review()
        return live
    }

    /** Someone else changed the replicas and the image since the edit opened; the user changed the image too. */
    fun conflict(): Live = Live().apply {
        type("image: nginx:1.25", "image: nginx:1.27")
        val review = review()
        server.change(replicas = 5, image = "nginx:1.26")
        viewModel.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
    }
}
