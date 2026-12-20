package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertIs
import kotlin.time.TestTimeSource

/** Kinds as discovery serves them, and a rig around the manifest port on the library's fake client (M4-8 step A2). */
internal object ManifestFixtures {
    private val VERBS = setOf("get", "list", "watch", "create", "update", "patch", "delete")

    val SERVICES =
        ResourceType(
            GroupVersionKind(GroupKind.SERVICE, "v1"),
            "services",
            namespaced = true,
            verbs = VERBS,
            subresources = setOf("status"),
        )
    val NAMESPACES = ResourceType(GroupVersionKind(GroupKind.NAMESPACE, "v1"), "namespaces", namespaced = false, verbs = VERBS)
    val TOKEN_REVIEWS = ResourceType(
        GroupVersionKind(GroupKind("authentication.k8s.io", "TokenReview"), "v1"),
        "tokenreviews",
        namespaced = false,
        verbs = setOf("create"),
    )
    val CRDS = ResourceType(
        GroupVersionKind(GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"), "v1"),
        "customresourcedefinitions",
        namespaced = false,
        verbs = VERBS,
    )
    val WIDGETS = ResourceType(GroupVersionKind(GroupKind("example.com", "Widget"), "v1"), "widgets", namespaced = true, verbs = VERBS)

    /** A kind served in two versions: `v2` preferred, `v1` not. */
    val AUTOSCALERS_V2 = ResourceType(
        GroupVersionKind(GroupKind("autoscaling", "HorizontalPodAutoscaler"), "v2"),
        "horizontalpodautoscalers",
        namespaced = true,
        verbs = VERBS,
        subresources = setOf("status"),
    )
    val AUTOSCALERS_V1 = AUTOSCALERS_V2.copy(
        gvk = GroupVersionKind(GroupKind("autoscaling", "HorizontalPodAutoscaler"), "v1"),
        preferred = false,
    )

    val CATALOG = KindCatalog(EditFixtures.CATALOG.types + SERVICES + NAMESPACES + TOKEN_REVIEWS + CRDS + AUTOSCALERS_V2 + AUTOSCALERS_V1)

    val NAMESPACES_RESOURCE = GroupVersionResource("", "v1", "namespaces")

    /** The values no problem, failure, tree or text a test looks at may hold. */
    const val SECRET_VALUE = "c3VwZXJzZWNyZXQ="

    const val CONFIG_MAP = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings\ndata:\n  mode: fast\n"

    /**
     * A discovery that serves [catalog] and, after a refresh, [afterRefresh]: the cluster after a CRD of the manifest was
     * applied.
     */
    class RefreshingDiscovery(catalog: KindCatalog, var afterRefresh: KindCatalog = catalog) : DiscoveryPort {
        val state = MutableStateFlow<DiscoveryState>(DiscoveryState.Ready(catalog))
        var refreshes = 0
            private set

        override fun catalog(): Flow<DiscoveryState> = state

        override suspend fun refresh() {
            refreshes++
            state.value = DiscoveryState.Ready(afterRefresh)
        }
    }

    class Rig(
        val discovery: RefreshingDiscovery = RefreshingDiscovery(CATALOG),
        val schema: SchemaReader = SchemaReader.None,
        /** The session's monotonic time, which only the test moves. */
        val time: TestTimeSource = TestTimeSource(),
    ) {
        val client = FakeKubeClient()
        val masking = KubeFixtures.editMasking()
        private val edits = KubeEditPort(ClientHolder { client }, discovery, schema, masking, AuthContext.None, EmptyCoroutineContext)
        val port = KubeManifestPort(discovery, edits, masking, EmptyCoroutineContext, time)

        /** The domain's factory as a test has it. */
        val factory = TestWriteAuthority().edits

        suspend fun read(text: String, defaultNamespace: String? = "team-a"): ManifestReading =
            assertIs<Outcome.Success<ManifestReading>>(port.read(text, defaultNamespace, null, factory)).value

        suspend fun document(text: String, index: Int = 0, defaultNamespace: String? = "team-a"): ManifestDocument =
            read(text, defaultNamespace).documents[index]

        suspend fun prepare(document: ManifestDocument): ManifestPreparation = port.prepare(document, factory)

        /** The prepared manifest with its body, which the domain keeps to itself. */
        suspend fun ready(text: String, index: Int = 0, defaultNamespace: String? = "team-a"): RenderedManifest.Body {
            val document = document(text, index, defaultNamespace)
            return assertIs<RenderedManifest.Body>(port.rendered(document, factory), "${document.problems}")
        }

        suspend fun invalid(document: ManifestDocument): List<ManifestProblem> = assertIs<ManifestPreparation.Invalid>(
            prepare(document),
        ).problems

        suspend fun leave(document: ManifestDocument, vararg fields: String): FieldsLeft =
            assertIs<Outcome.Success<FieldsLeft>>(port.leave(document, fields.map { FieldManagerConflict(it, "other", "Apply") })).value

        suspend fun withoutServerFields(text: String): ServerFieldsRemoved =
            assertIs<Outcome.Success<ServerFieldsRemoved>>(port.withoutServerFields(text)).value
    }

    fun ManifestReading.kinds(): List<ManifestProblem.Kind> = (problems + documents.flatMap { it.problems }).map { it.kind }
}
