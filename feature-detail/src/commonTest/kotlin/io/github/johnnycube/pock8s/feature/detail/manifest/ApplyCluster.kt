package io.github.johnnycube.pock8s.feature.detail.manifest

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.model.AnswerManager
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeManifestPort
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeWritePort
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveSessionRenewals
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSealedReveal
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite

/**
 * A fake cluster for the apply screen: the domain's [EditRig] with a read gateway that splits a fixture manifest at its
 * `---` lines and reads each document's kind, name and namespace, as the real one does for these simple texts. Tests
 * add problems per document ([problems]) or for the whole text ([textProblems]), and count the reads ([reads]).
 *
 * It is a small server too: [objects] are what the cluster stores; the gateway prepares a document into its body
 * (canonical JSON of the fixture's YAML, the default namespace filled in, the stored `resourceVersion` for an object that
 * exists) and the write channel answers its dry runs and applies as the API server would: a stale version is a 409,
 * fields [owners] holds are a field-manager conflict unless the apply forces, and an apply stores the object. Tests
 * script other answers ([dryRunFailure], [applyResult]).
 */
class ApplyCluster(clusterId: (EditRig) -> ClusterId = { it.lab.id }) {
    val rig = EditRig()
    val vault = FakeCredentialVault()
    val cluster = clusterId(rig)
    val port: FakeManifestPort get() = rig.sessions.session(cluster).manifests
    val writes: FakeWritePort get() = rig.sessions.session(cluster).writes

    /** The security log the reveal of a sealed value writes its line to. */
    val securityLog = FakeSecurityLog()

    /** One object the cluster stores: its version, its content, and who else wrote it. */
    data class Stored(val version: Int, val content: FieldNode.Fields, val managers: List<String> = emptyList())

    val objects = LinkedHashMap<ObjectRef, Stored>()

    /** Fields of an object that other managers own: an apply without `force` that sets them is a conflict. */
    val owners = HashMap<ObjectRef, List<FieldManagerConflict>>()

    /** What a dry run answers instead of the object; what the apply answers instead of storing it. */
    var dryRunFailure: KubeFailure? = null
    var applyResult: WriteResult? = null

    /** Values the server sets under `data` that the manifest does not (a defaulting webhook): its answer holds them. */
    var defaults: Map<String, String> = emptyMap()

    /** Warnings every dry run answers with. */
    var warnings: List<String> = emptyList()

    /** Runs right before the apply is answered: someone else's change in between. */
    var beforeApply: () -> Unit = {}

    private var answeredSends = 0

    /** The canonical body of every document prepared, by body. */
    private val bodies = HashMap<String, ObjectRef>()

    /** Every text the gateway read, with its default namespace, in order. */
    val reads = ArrayList<Pair<String, String?>>()

    /** Problems per document index, given to the reading. */
    var problems: Map<Int, List<ManifestProblem>> = emptyMap()

    var textProblems: List<ManifestProblem> = emptyList()

    /** The sealed values whose tokens stand in each document, by index; the read's seal is the screen's. */
    var sealedEntries: Map<Int, List<SealedEntry>> = emptyMap()

    /**
     * Seals [value] at [path] of every text that holds it, as the gateway would: the text with a token in its place and
     * the seal of the rig's authority; document 0 carries the token.
     */
    fun seals(value: String, path: ObjectPath = ObjectPath.of("data", "password"), nonce: String = NONCE) {
        unsealed = "⟪masked:$nonce:0⟫" to value
        port.sealing = { text, factory ->
            if (value !in text) {
                ManifestSealing.Sealed(text, null)
            } else {
                ManifestSealing.Sealed(
                    text.replace(value, "⟪masked:$nonce:0⟫"),
                    factory.sealed(nonce, listOf(SealFactory.Value(path, value, quoted = true))),
                )
            }
        }
        sealedEntries = mapOf(0 to listOf(SealedEntry(0, path)))
    }

    /** The token [seals] put in and the value the gateway's prepare puts back while the document's seal holds. */
    private var unsealed: Pair<String, String>? = null

    /** Runs inside a read, before it answers: a test changes the text here, as a user typing while the read runs. */
    var duringRead: () -> Unit = {}

    /** The gateway's read of this fake: each document's kind, name and namespace. */
    private val read: (String, String?) -> Outcome<ManifestReading> = { text, namespace ->
        reads += text to namespace
        duringRead()
        Outcome.Success(reading(text, namespace))
    }

    init {
        // The session a renewal opens answers the same.
        rig.sessions.scriptNew = { session ->
            if (session.clusterId == cluster) {
                session.manifests.reading = read
                session.manifests.prepared = ::prepare
                session.writes.result = ::answer
            }
        }
        port.reading = read
    }

    private val previewWrite = rig.authority.previewWrite(rig.clusters, rig.sessions, rig.log, rig.time, SequentialIds("dry"))
    private val plan = PlanWrite(rig.clusters, rig.authority.guard, FakeClusterSettingsStore())

    val useCases = ApplyUseCases(
        rig.authority.readManifest(rig.sessions),
        RemoveServerFields(rig.sessions),
        rig.observeClusters,
        ObserveNamespaces(rig.sessions, rig.clusters, FakeNavigationStateStore()),
        ObserveVaultState(vault),
        ObserveSessionRenewals(rig.sessions),
        rig.authority.prepareManifest(rig.sessions),
        PreviewManifest(previewWrite, plan),
        rig.authority.forceManifest(previewWrite, plan),
        LeaveFieldsToOwners(rig.sessions),
        ApplyManifest(rig.authority.writeGate(rig.clusters, rig.sessions, rig.log, rig.time, SequentialIds("send")), rig.sessions),
        rig.requestWriteWindow,
        rig.authority.sealManifest(rig.sessions),
        RequestSealedReveal({ purpose -> rig.reauth(purpose) }, rig.authority.openSealedReveal),
        rig.authority.revealSealedValue(securityLog, rig.time),
    )

    init {
        port.prepared = ::prepare
        writes.result = ::answer
    }

    /**
     * A pin or a login renews the cluster ([resolved]), or changed connection settings do: its session closes, and the new
     * one answers as this fake does from the start.
     */
    suspend fun renew(resolved: Boolean = true) = rig.sessions.renew(listOf(cluster), resolved)

    /** Someone else stores [ref] as [text] says, as `kubectl apply` would: a new version, written by [manager]. */
    fun store(ref: ObjectRef, text: String, manager: String = "kubectl-client-side-apply") {
        val content = withMetadata(Yaml.parse(text.lines()), ref.namespace, null)
        objects[ref] = Stored((objects[ref]?.version ?: 6) + 1, content, listOf(manager))
    }

    /** The fields of [ref] the gateway takes out for "Leave those fields to their owners": the text after it. */
    fun leaves(text: String, removed: List<IntRange>, unplaced: List<FieldManagerConflict> = emptyList()) {
        port.left = { _, _ -> Outcome.Success(FieldsLeft(text, removed, unplaced)) }
    }

    private fun prepare(document: ManifestDocument): ManifestPreparation {
        val ref = document.target ?: return ManifestPreparation.Invalid(listOf(ManifestProblem(ManifestProblem.Kind.IDENTITY_MISSING)))
        val text =
            unsealed?.takeIf { document.sealed?.holds() == true }?.let { (token, value) -> document.text.replace(token, value) }
                ?: document.text
        val lines = text.removeSuffix("\n").split('\n').subList(document.lines.first - 1, document.lines.last)
        val stored = objects[ref]
        val content = withMetadata(Yaml.parse(lines), ref.namespace, stored?.version)
        val live = stored?.let {
            rig.authority.edits.base(
                ref,
                document.apiVersion!!,
                "u-${ref.name}",
                it.version.toString(),
                lines.joinToString("\n"),
                withMetadata(it.content, ref.namespace, it.version, uid = "u-${ref.name}"),
            )
        }
        val body = Json.of(content)
        bodies[body] = ref
        trees[body] = content
        return ManifestPreparation.Ready(rig.authority.edits.manifest(document, document.apiVersion!!, ref, live, body, content))
    }

    private fun answer(request: ActionRequest): WriteResult {
        val body = request.body.orEmpty()
        val ref = bodies[body] ?: return WriteResult.Failed(KubeFailure.Unexpected("a body this server never prepared"))
        // The port records a send before it asks for the answer: a new entry in [FakeWritePort.sent] is the apply. The
        // apply sends the very request its dry run sent, so the request itself cannot tell them apart.
        val dryRun = writes.sent.size == answeredSends
        answeredSends = writes.sent.size
        if (!dryRun) beforeApply()
        val stored = objects[ref]
        val version = Regex("\"resourceVersion\":\"(\\d+)\"").find(body)?.groupValues?.get(1)?.toInt()
        if (version != null && version != stored?.version) return WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale))
        if (dryRun) dryRunFailure?.let { return WriteResult.Failed(it) } else applyResult?.let { return it }
        val owned = owners[ref].orEmpty()
        if (owned.isNotEmpty() && !request.force) return WriteResult.Failed(KubeFailure.Conflict(ConflictReason.FieldManagers(owned)))
        val content = defaulted(trees.getValue(body))
        val next = (stored?.version ?: 0) + if (dryRun) 0 else 1
        val managers = (stored?.managers.orEmpty() + "pock8s").distinct()
        val answer = WriteAnswer(
            withMetadata(content, ref.namespace, next.coerceAtLeast(1), uid = stored?.let { "u-${ref.name}" }),
            next.toString(),
            warnings,
            managers = managers.map { AnswerManager(it, "Apply") },
        )
        if (!dryRun) {
            objects[ref] = Stored(next, content, stored?.managers.orEmpty())
            if (request.force) owners.remove(ref)
        }
        return WriteResult.Accepted(answer = answer)
    }

    private fun defaulted(content: FieldNode.Fields): FieldNode.Fields {
        if (defaults.isEmpty()) return content
        val data =
            (content["data"] as? FieldNode.Fields)?.entries.orEmpty() + defaults.map { (key, value) -> Field(key, FieldNode.Text(value)) }
        val entries = content.entries.filter { it.name != "data" } + Field("data", FieldNode.Fields(data))
        return FieldNode.Fields(entries)
    }

    /** The tree each body was prepared from, so the answer is the object the body names. */
    private val trees = HashMap<String, FieldNode.Fields>()

    fun reading(text: String, namespace: String?): ManifestReading {
        if (textProblems.isNotEmpty()) return rig.authority.edits.manifestReading(text, namespace, emptyList(), textProblems)
        val parts = split(text)
        // The Namespace documents of the text, by name: a document in one of them points at it.
        val namespaces = parts.mapIndexedNotNull { index, (_, body) ->
            if (body.any { it == "kind: Namespace" }) {
                body.firstOrNull { it.startsWith("  name: ") }?.substringAfter(": ")?.let {
                    it to
                        index
                }
            } else {
                null
            }
        }.toMap()
        val documents = parts.mapIndexed { index, (lines, body) -> document(text, namespace, index, lines, body, namespaces) }
        return rig.authority.edits.manifestReading(text, namespace, documents)
    }

    /** The server's fields of [text] removed by the gateway: [removed] are the lines it took out. */
    fun removes(text: String, removed: List<IntRange>, unplaced: List<ManifestProblem> = emptyList()) {
        port.serverFieldsRemoved = { Outcome.Success(ServerFieldsRemoved(text, removed, unplaced)) }
    }

    private fun document(
        text: String,
        namespace: String?,
        index: Int,
        lines: IntRange,
        body: List<String>,
        namespaces: Map<String, Int>,
    ): ManifestDocument {
        fun field(key: String, indent: String = ""): String? =
            body.firstOrNull { it.startsWith("$indent$key: ") }?.substringAfter(": ")?.trim()
        val apiVersion = field("apiVersion")
        val kind = field("kind")
        val name = field("name", "  ")
        val own = field("namespace", "  ")
        val clusterScoped = kind in CLUSTER_SCOPED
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
            namespaceDocument = target?.namespace?.let(namespaces::get),
            sealed = port.readSeals.lastOrNull(),
            sealedValues = sealedEntries[index].orEmpty(),
        )
    }

    companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"
        private val CLUSTER_SCOPED = setOf("Namespace", "ClusterRole", "CustomResourceDefinition")

        /** [content] with its namespace (none for a cluster-wide kind), a version and a uid set in its metadata. */
        fun withMetadata(content: FieldNode.Fields, namespace: String?, version: Int?, uid: String? = null): FieldNode.Fields {
            val metadata = content["metadata"] as? FieldNode.Fields ?: FieldNode.Fields(emptyList())
            val kept = metadata.entries.filter { it.name !in setOf("namespace", "resourceVersion", "uid") }
            val name = kept.filter { it.name == "name" }
            val more = listOfNotNull(
                namespace?.let { Field("namespace", FieldNode.Text(it)) },
                version?.let { Field("resourceVersion", FieldNode.Text(it.toString())) },
                uid?.let { Field("uid", FieldNode.Text(it)) },
            )
            val entries = name + more + kept.filter { it.name != "name" }
            return FieldNode.Fields(content.entries.map { if (it.name == "metadata") Field("metadata", FieldNode.Fields(entries)) else it })
        }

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

/** The YAML of the fixtures, read into a tree: maps, lists of maps, scalars and `{}`. Enough for these texts, no more. */
internal object Yaml {
    fun parse(lines: List<String>): FieldNode.Fields = Reader(lines.filter { it.isNotBlank() && it.trim() != "---" }.toMutableList()).map(0)

    private class Reader(val lines: MutableList<String>) {
        var at = 0

        fun indent(line: String): Int = line.length - line.trimStart().length

        fun map(indent: Int): FieldNode.Fields {
            val fields = ArrayList<Field>()
            while (at < lines.size) {
                val line = lines[at]
                val text = line.trim()
                if (indent(line) < indent || text.startsWith("- ")) break
                val key = text.substringBefore(':')
                val rest = text.substringAfter(':').trim()
                at++
                fields += Field(key, if (rest.isEmpty()) child(indent(line)) else scalar(rest))
            }
            return FieldNode.Fields(fields)
        }

        fun child(parent: Int): FieldNode {
            val next = lines.getOrNull(at) ?: return FieldNode.Null
            return when {
                next.trim().startsWith("- ") && indent(next) >= parent -> list(indent(next))
                indent(next) > parent -> map(indent(next))
                else -> FieldNode.Null
            }
        }

        fun list(indent: Int): FieldNode.Items {
            val items = ArrayList<FieldNode>()
            while (at < lines.size && indent(lines[at]) == indent && lines[at].trim().startsWith("- ")) {
                lines[at] = " ".repeat(indent + 2) + lines[at].trim().removePrefix("- ")
                items += map(indent + 2)
            }
            return FieldNode.Items(items)
        }

        fun scalar(value: String): FieldNode = when {
            value == "{}" -> FieldNode.Fields(emptyList())
            value == "true" || value == "false" -> FieldNode.Bool(value == "true")
            value.toLongOrNull() != null -> FieldNode.Numeric(value)
            else -> FieldNode.Text(value.removeSurrounding("\""))
        }
    }
}

/** A tree as canonical JSON: keys in the tree's order, no spaces. */
internal object Json {
    fun of(node: FieldNode): String = when (node) {
        is FieldNode.Fields -> node.entries.joinToString(",", "{", "}") { "${text(it.name)}:${of(it.value)}" }
        is FieldNode.Items -> node.values.joinToString(",", "[", "]") { of(it) }
        is FieldNode.Text -> text(node.value)
        is FieldNode.Numeric -> node.literal
        is FieldNode.Bool -> node.value.toString()
        else -> "null"
    }

    private fun text(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
