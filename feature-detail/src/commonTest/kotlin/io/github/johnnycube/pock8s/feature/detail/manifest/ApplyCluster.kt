package io.github.johnnycube.pock8s.feature.detail.manifest

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeManifestPort
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields

/**
 * A fake cluster for the apply screen: the domain's [EditRig] with a read gateway that splits a fixture manifest at its
 * `---` lines and reads each document's kind, name and namespace, as the real one does for these simple texts. Tests
 * add problems per document ([problems]) or for the whole text ([textProblems]), and count the reads ([reads]).
 */
class ApplyCluster {
    val rig = EditRig()
    val vault = FakeCredentialVault()
    val cluster = rig.lab.id
    val port: FakeManifestPort get() = rig.sessions.session(cluster).manifests

    /** Every text the gateway read, with its default namespace, in order. */
    val reads = ArrayList<Pair<String, String?>>()

    /** Problems per document index, given to the reading. */
    var problems: Map<Int, List<ManifestProblem>> = emptyMap()

    var textProblems: List<ManifestProblem> = emptyList()

    /** Runs inside a read, before it answers: a test changes the text here, as a user typing while the read runs. */
    var duringRead: () -> Unit = {}

    init {
        port.reading = { text, namespace ->
            reads += text to namespace
            duringRead()
            Outcome.Success(reading(text, namespace))
        }
    }

    val useCases = ApplyUseCases(
        rig.authority.readManifest(rig.sessions),
        RemoveServerFields(rig.sessions),
        rig.observeClusters,
        ObserveNamespaces(rig.sessions, rig.clusters, FakeNavigationStateStore()),
        ObserveVaultState(vault),
    )

    fun reading(text: String, namespace: String?): ManifestReading {
        if (textProblems.isNotEmpty()) return rig.authority.edits.manifestReading(text, namespace, emptyList(), textProblems)
        val documents = split(text).mapIndexed { index, (lines, body) -> document(text, namespace, index, lines, body) }
        return rig.authority.edits.manifestReading(text, namespace, documents)
    }

    /** The server's fields of [text] removed by the gateway: [removed] are the lines it took out. */
    fun removes(text: String, removed: List<IntRange>, unplaced: List<ManifestProblem> = emptyList()) {
        port.serverFieldsRemoved = { Outcome.Success(ServerFieldsRemoved(text, removed, unplaced)) }
    }

    private fun document(text: String, namespace: String?, index: Int, lines: IntRange, body: List<String>): ManifestDocument {
        fun field(key: String, indent: String = ""): String? =
            body.firstOrNull { it.startsWith("$indent$key: ") }?.substringAfter(": ")?.trim()
        val apiVersion = field("apiVersion")
        val kind = field("kind")
        val name = field("name", "  ")
        val own = field("namespace", "  ")
        val clusterScoped = kind == "Namespace" || kind == "ClusterRole"
        val target = if (apiVersion != null && kind != null && name != null) {
            ObjectRef(GroupKind.fromApiVersion(apiVersion, kind), if (clusterScoped) null else own ?: namespace, name)
        } else {
            null
        }
        return rig.authority.edits.manifestDocument(
            text,
            namespace,
            index,
            lines,
            apiVersion,
            target,
            namespaceFromDefault = !clusterScoped && own == null && namespace != null,
            problems = problems[index].orEmpty(),
        )
    }

    companion object {
        /** The documents of [text] with their lines (from 1), split at `---` lines. */
        fun split(text: String): List<Pair<IntRange, List<String>>> {
            val lines = text.removeSuffix("\n").split('\n')
            val result = ArrayList<Pair<IntRange, List<String>>>()
            var start = 0
            for (index in 0..lines.size) {
                if (index == lines.size || lines[index] == "---") {
                    val chunk = lines.subList(start, index)
                    if (chunk.any { it.isNotBlank() }) result += (start + 1..index) to chunk
                    start = index + 1
                }
            }
            return result
        }

        /** Two objects: a Deployment in the default namespace and a ConfigMap that names its own. */
        val TWO = """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
            spec:
              replicas: 2
            ---
            apiVersion: v1
            kind: ConfigMap
            metadata:
              name: settings
              namespace: other
            data:
              mode: fast
        """.trimIndent() + "\n"

        /** A Deployment as `kubectl get -o yaml` prints it: the server's fields at lines 4 to 6 and 9 to 10. */
        val SERVER = """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              uid: 7c1e
              resourceVersion: "41"
              generation: 3
              name: web
            spec:
              replicas: 2
            status:
              replicas: 2
        """.trimIndent() + "\n"

        /** [SERVER] without the server's fields. */
        val SERVER_REMOVED = """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
            spec:
              replicas: 2
        """.trimIndent() + "\n"

        /** Three objects: a Namespace, a Deployment in it and a Service. */
        val THREE = """
            apiVersion: v1
            kind: Namespace
            metadata:
              name: shop
            ---
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
              namespace: shop
            spec:
              replicas: 2
            ---
            apiVersion: v1
            kind: Service
            metadata:
              name: web
            spec:
              ports:
                - port: 80
        """.trimIndent() + "\n"
    }
}
