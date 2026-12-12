package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.time.Duration

/** The apply screen's states, made by the real ViewModel over [ApplyCluster], with the real section editor; fixture text only. */
object ApplyFixtures {
    /** The ViewModel kept running, reading at once after a change (no debounce), for tests that tap and watch. */
    class Live(
        val server: ApplyCluster = ApplyCluster(),
        savedState: SavedStateHandle = SavedStateHandle(),
        namespace: String? = "shop",
    ) {
        val navigator = RecordingNavigator(Route.Home)
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel: ApplyViewModel = server.useCases
            .viewModel(ApplyArgs(server.cluster, namespace), navigator, savedState, YamlEditorFactory.Sections, Duration.ZERO, scope)
            .also { viewModel -> scope.launch { viewModel.state.collect {} } }

        /** What the clipboard holds when Paste is tapped; null for no text. */
        var clipboard: String? = null

        /** How often the screen asked for the clipboard: only a tap on Paste may. */
        var clipboardReads = 0

        val editor: SectionYamlEditor get() = viewModel.editor as SectionYamlEditor

        fun paste(text: String) = viewModel.onIntent(ApplyIntent.Paste(text))

        @Composable
        fun Screen() {
            val state by viewModel.state.collectAsState()
            ApplyScreen(
                state,
                viewModel.editor,
                viewModel::onIntent,
                onPaste = {
                    clipboardReads++
                    viewModel.onIntent(ApplyIntent.Paste(clipboard))
                },
                onOpenFile = {},
            )
        }
    }

    fun start(): Live = Live()

    /** After the process died with a manifest open. */
    fun notStored(): Live = Live(savedState = SavedStateHandle(mapOf(ApplyViewModel.OPEN_KEY to true)))

    /** Two objects, the second with a blocking problem at its line and a hint; the second selected. */
    fun problems(): Live = Live(
        ApplyCluster().apply {
            problems = mapOf(
                1 to listOf(
                    ManifestProblem(ManifestProblem.Kind.DUPLICATE_KEY, line = 14, column = 3, path = "data.mode"),
                    ManifestProblem(ManifestProblem.Kind.UNKNOWN_FIELD, line = 13, path = "data"),
                ),
            )
        },
    ).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Select(1))
    }

    /** A Deployment as `kubectl get` prints it: the server's fields, and the button that removes them. */
    fun serverFields(): Live = Live(
        ApplyCluster().apply {
            problems = mapOf(
                0 to listOf(
                    ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 4, path = "metadata.uid"),
                    ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 5, path = "metadata.resourceVersion"),
                    ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 6, path = "metadata.generation"),
                    ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 10, path = "status"),
                ),
            )
            removes(
                ApplyCluster.SERVER_REMOVED,
                listOf(4..6, 10..11),
                listOf(ManifestProblem(ManifestProblem.Kind.SERVER_FIELD, line = 3, path = "metadata.managedFields")),
            )
        },
    ).apply { paste(ApplyCluster.SERVER) }

    /** [serverFields] after the button: the text without them, their places marked, one listed for removal by hand. */
    fun removed(): Live = serverFields().apply {
        server.problems = emptyMap()
        viewModel.onIntent(ApplyIntent.RemoveServerFields)
    }

    /** Three objects of a namespace, the Service selected. */
    fun three(): Live = Live().apply {
        paste(ApplyCluster.THREE)
        viewModel.onIntent(ApplyIntent.Select(2))
    }

    /** Every status of the vocabulary, drawn from state: the ones A4b sets as well as this step's. */
    val STATUSES: List<ObjectStatus> = listOf(
        ObjectStatus.Problems(2),
        ObjectStatus.NotPreviewed,
        ObjectStatus.New,
        ObjectStatus.Changes(3),
        ObjectStatus.NoChange,
        ObjectStatus.Applied,
        ObjectStatus.Conflict,
        ObjectStatus.Failed,
        ObjectStatus.Skipped,
    )

    fun statusesState(): ApplyState = ApplyState(
        step = ApplyStep.Objects,
        target = ApplyTarget("LAB", "homelab", Environment.LAB),
        defaultNamespace = "shop",
        reading = Reading.CURRENT,
        selected = 1,
        listOpen = true,
        objects = STATUSES.mapIndexed { index, status ->
            ManifestObject(
                index = index,
                kind = if (index % 3 == 0) "ConfigMap" else if (index % 3 == 1) "Deployment" else "Service",
                name = "app-$index",
                namespace = if (index == 4) "other" else "shop",
                fromDefault = index != 4,
                otherThanDefault = index == 4,
                lines = (index * 6 + 1)..(index * 6 + 5),
                status = status,
                problems = emptyList(),
            )
        },
    )

    fun statusesEditor(): YamlEditor = SectionYamlEditor(
        buildString {
            for (index in ApplyFixtures.STATUSES.indices) {
                if (index > 0) appendLine("---")
                appendLine("apiVersion: v1")
                appendLine("kind: ConfigMap")
                appendLine("metadata:")
                appendLine("  name: app-$index")
                appendLine("data: {}")
            }
        },
        onChange = {},
    )
}
