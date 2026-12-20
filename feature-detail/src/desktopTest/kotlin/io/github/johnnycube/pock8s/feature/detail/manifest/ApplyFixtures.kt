package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.feature.detail.RecordingNavigator
import io.github.johnnycube.pock8s.feature.detail.yaml.SectionYamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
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
            .viewModel(
                ApplyArgs(server.cluster, namespace),
                navigator,
                savedState,
                YamlEditorFactory.Sections,
                Duration.ZERO,
                scope,
                Dispatchers.Unconfined,
                // No countdown ticks: a golden shows the same seconds every run.
                revealTicks = emptyFlow(),
            )
            .also { viewModel -> scope.launch { viewModel.state.collect {} } }

        /** What the clipboard holds when Paste is tapped; null for no text. */
        var clipboard: String? = null

        /** How often the screen asked for the clipboard: only a tap on Paste may. */
        var clipboardReads = 0

        /** What Copy below a shown sealed value hands the clipboard, and whether the clipboard takes it. */
        val copies = mutableListOf<String>()
        var copyTaken = true

        val editor: SectionYamlEditor get() = viewModel.editor as SectionYamlEditor

        fun paste(text: String) = viewModel.onIntent(ApplyIntent.Paste(text))

        /** [keyboard]: the software keyboard's insets from the window's bottom; none on the desktop. */
        @Composable
        fun Screen(keyboard: WindowInsets = WindowInsets(0, 0, 0, 0)) {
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
                onCopySecret = {
                    copies += it
                    copyTaken
                },
                keyboard = keyboard,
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

    // A Secret's values sealed at entry (A6); every value is fake test data ---------------------------------------------

    /** A pasted Secret: its value a token in the editor, its line under "Sealed values", and the offer to clear the clipboard. */
    fun sealed(): Live = Live(ApplyCluster().apply { seals(SEALED_VALUE) }).apply { paste(SEALED_SECRET) }

    /** The sealed value shown after the verification, inline, with the countdown and Hide all. */
    fun sealedRevealed(): Live = sealed().apply {
        viewModel.onIntent(ApplyIntent.DismissClearClipboard)
        viewModel.onIntent(ApplyIntent.ShowSealed(ObjectPath.of("data", "password")))
    }

    /** After a lock: the values were dropped, and the screen says to paste or open the manifest again. */
    fun sealDropped(): Live = sealed().apply {
        viewModel.onIntent(ApplyIntent.DismissClearClipboard)
        kotlinx.coroutines.runBlocking {
            server.vault.lock()
            server.vault.unlock()
        }
    }

    const val SEALED_VALUE = "RkFLRS1leGFtcGxlLXBhc3N3b3Jk"
    val SEALED_SECRET = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n  namespace: shop\ndata:\n  password: $SEALED_VALUE\n" +
        "type: Opaque\n"

    // The review (A4b) -----------------------------------------------------------------------------------------------

    private val WEB = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")

    /** The review of a new Deployment: its stored YAML, every line added. */
    fun reviewNew(): Live = Live().apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
    }

    /** The review of a change of an existing Deployment, with a warning from the server. */
    fun reviewChange(): Live = Live(
        ApplyCluster().apply {
            store(WEB, ApplyCluster.TWO.substringBefore("---").replace("replicas: 2", "replicas: 1"))
            warnings = listOf("spec.template: the pod template sets no resource limits")
        },
    ).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
    }

    /** A cluster-wide grant: T3, the notice of what it controls, and the name typed below the diff. */
    fun reviewGrant(): Live = Live().apply {
        paste(GRANT)
        viewModel.onIntent(ApplyIntent.Review)
    }

    /** Another manager owns a field the manifest sets: Leave, Force, Back to editing. */
    fun conflict(): Live = Live(
        ApplyCluster().apply {
            store(WEB, ApplyCluster.TWO.substringBefore("---").replace("replicas: 2", "replicas: 1"))
            owners[WEB] = listOf(
                FieldManagerConflict(
                    ".spec.replicas",
                    "horizontal-pod-autoscaler",
                    "Update",
                    apiVersion = "autoscaling/v2",
                    subresource = "scale",
                ),
                FieldManagerConflict(".metadata.labels.team", "argocd-controller", "Apply"),
            )
        },
    ).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
    }

    /** [conflict] after Take them over: the forced review names the fields it takes and asks for the name. */
    fun forced(): Live = conflict().apply { viewModel.onIntent(ApplyIntent.Force) }

    /** A policy refused the dry run: one refusal with its name and its reason at its line. */
    fun refused(): Live = Live(
        ApplyCluster().apply {
            dryRunFailure = KubeFailure.AdmissionDenied(
                403,
                "admission webhook \"policy.example.com\" denied the request: replicas above 1 need an approval label",
                listOf(InvalidCause("spec.replicas", "FieldValueForbidden", "needs the label approved=true")),
                byWebhookOrPolicy = true,
            )
        },
    ).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
    }

    /** Three objects: the Namespace applied, the next one offered; the list shows the statuses. */
    fun applied(): Live = Live().apply {
        paste(ApplyCluster.THREE)
        viewModel.onIntent(ApplyIntent.Review)
        val review = viewModel.state.value.step as ApplyStep.Review
        viewModel.onIntent(ApplyIntent.Confirm(Confirmation.Typed("shop", review.preview.receipt)))
        viewModel.onIntent(ApplyIntent.ShowList(true))
    }

    /** The apply went out and no answer came back. */
    fun unknown(): Live = Live(ApplyCluster().apply { applyResult = WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
        val review = viewModel.state.value.step as ApplyStep.Review
        viewModel.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
    }

    /** The default namespace's picker open. (A dialog is a second root, which the screenshot matrix does not capture.) */
    fun picker(): Live = Live().apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.ChooseNamespace(true))
    }

    /** The cluster could not be asked: the text stays, with Try again. */
    fun failedRead(): Live = Live(
        ApplyCluster().apply { port.reading = { _, _ -> Outcome.Failure(KubeFailure.Unreachable()) } },
    ).apply { paste(ApplyCluster.TWO) }

    /** On production the dry run needs the write window first. */
    fun needsWindow(): Live = Live(ApplyCluster { it.prod.id }).apply {
        paste(ApplyCluster.TWO)
        viewModel.onIntent(ApplyIntent.Review)
    }

    val GRANT = """
        apiVersion: rbac.authorization.k8s.io/v1
        kind: ClusterRole
        metadata:
          name: pod-reader
        rules:
          - apiGroups: ""
            resources: pods
            verbs: get
    """.trimIndent() + "\n"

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
        ObjectStatus.Unknown,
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
                kind = if (index % 3 == 0) {
                    "ConfigMap"
                } else if (index % 3 == 1) {
                    "Deployment"
                } else {
                    "Service"
                },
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
