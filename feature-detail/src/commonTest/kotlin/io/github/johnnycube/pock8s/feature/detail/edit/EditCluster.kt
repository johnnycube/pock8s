package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.yaml.InsertionGuard
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlMatch

/**
 * The Deployment `shop/web` on the clusters of an [EditRig], as the read gateway opens, checks and renders it and the
 * write channel answers its dry runs and saves: a small server in memory. [change] is someone else's edit between open
 * and save; a body whose `resourceVersion` is not the object's is a stale 409, as the API server answers.
 *
 * [namespace] is the reference's only: the texts keep theirs, so it is for what a screen shows around them.
 */
class EditCluster(val rig: EditRig = EditRig(), val cluster: ClusterId = rig.lab.profile.id, namespace: String = "shop") {
    data class Server(val version: Int, val replicas: Int, val image: String)

    val ref: ObjectRef = ObjectRef(GroupKind.DEPLOYMENT, namespace, "web")
    var server: Server = Server(7, 2, "nginx:1.25")
        private set

    /** What the dry run answers besides the object, and a failure it answers instead. */
    var warnings: List<String> = emptyList()
    var dryRunFailure: KubeFailure? = null

    /** What the real save answers instead of storing the object; null stores it. */
    var saveResult: WriteResult? = null

    /** The server's defaulting: what it adds to every object it stores. */
    var defaulted: Boolean = true

    /** The object's labels; set before the edit opens, for its notices. */
    var labels: Map<String, String> = emptyMap()
        set(value) {
            field = value
            publish()
        }

    val edits get() = rig.edits(cluster)
    val writes get() = rig.writes(cluster)

    init {
        publish()
        edits.prepared = ::prepare
        edits.rendered = { base, content -> Outcome.Success(text(base.resourceVersion.toInt(), replicasOf(content), imageOf(content))) }
        writes.result = ::answer
    }

    /** Someone else changes the object on the cluster. */
    fun change(replicas: Int = server.replicas, image: String = server.image) {
        server = Server(server.version + 1, replicas, image)
        publish()
    }

    val base: EditBase get() = edits.objects.getValue(ref)

    private fun publish() {
        edits.objects[ref] = rig.authority.edits.base(
            ref,
            "apps/v1",
            UID,
            server.version.toString(),
            text(server.version, server.replicas, server.image),
            content(server.version, server.replicas, server.image, labels = labels),
            listKeys = KEYS,
        )
    }

    private fun prepare(base: EditBase, text: String): EditPreparation {
        if (text == base.text) return EditPreparation.Unchanged
        val lines = text.lines()
        val replicasLine = lines.indexOfFirst { it.trimStart().startsWith("replicas:") }
        val replicas = lines.getOrNull(replicasLine)?.substringAfter(':')?.trim()?.toIntOrNull()
            ?: return EditPreparation.Invalid(listOf(EditProblem(EditProblem.Kind.SYNTAX, replicasLine + 1, 13)))
        val image = lines.firstOrNull { it.trimStart().startsWith("image:") }?.substringAfter(':')?.trim()
            ?: return EditPreparation.Invalid(listOf(EditProblem(EditProblem.Kind.SYNTAX)))
        val version = base.resourceVersion.toInt()
        val colour = lines.any { it.trimStart().startsWith("colour:") }
        val hints = if (colour) listOf(EditProblem(EditProblem.Kind.UNKNOWN_FIELD, 9, 3)) else emptyList()
        val prepared = rig.authority.edits.prepared(
            base,
            body(version, replicas, image),
            content(version, replicas, image, labels = labels),
            hints,
        )
        return EditPreparation.Ready(prepared)
    }

    private fun answer(request: ActionRequest): WriteResult {
        val body = request.body.orEmpty()
        val version = Regex("\"resourceVersion\":\"(\\d+)\"").find(body)!!.groupValues[1].toInt()
        if (version != server.version) return WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale))
        val replicas = Regex("\"replicas\":(-?\\d+)").find(body)!!.groupValues[1].toInt()
        val image = Regex("\"image\":\"([^\"]*)\"").find(body)!!.groupValues[1]
        val saving = writes.sent.lastOrNull() === request
        if (!saving) {
            dryRunFailure?.let { return WriteResult.Failed(it) }
            val answer = WriteAnswer(content(version, replicas, image, defaulted, labels), version.toString(), warnings)
            return WriteResult.Accepted(answer = answer)
        }
        saveResult?.let { return it }
        server = Server(server.version + 1, replicas, image)
        publish()
        val answer = WriteAnswer(content(server.version, replicas, image, defaulted, labels), server.version.toString())
        return WriteResult.Accepted(answer = answer)
    }

    companion object {
        /** The containers are keyed by name, as the server's `managedFields` say: the diff names `containers[web]`. */
        private val KEYS = ListKeys(
            mapOf(FieldPath(listOf("spec", "template", "spec", "containers").map(FieldStep::Key)) to listOf("name")),
        )

        const val UID = "u-1"

        fun text(version: Int, replicas: Int, image: String): String =
            """
            |apiVersion: apps/v1
            |kind: Deployment
            |metadata:
            |  name: web
            |  namespace: shop
            |  resourceVersion: "$version"
            |  uid: $UID
            |spec:
            |  replicas: $replicas
            |  template:
            |    spec:
            |      containers:
            |      - name: web
            |        image: $image
            |
            """.trimMargin()

        fun body(version: Int, replicas: Int, image: String): String =
            """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","resourceVersion":"$version",""" +
                """"uid":"$UID"},"spec":{"replicas":$replicas,"template":{"spec":{"containers":[{"name":"web","image":"$image"}]}}}}"""

        fun content(
            version: Int,
            replicas: Int,
            image: String,
            defaulted: Boolean = false,
            labels: Map<String, String> = emptyMap(),
        ): FieldNode.Fields {
            val container = buildList {
                add(Field("name", FieldNode.Text("web")))
                add(Field("image", FieldNode.Text(image)))
                if (defaulted) add(Field("imagePullPolicy", FieldNode.Text("IfNotPresent")))
            }
            return FieldNode.Fields(
                listOf(
                    Field("apiVersion", FieldNode.Text("apps/v1")),
                    Field("kind", FieldNode.Text("Deployment")),
                    Field(
                        "metadata",
                        FieldNode.Fields(
                            listOf(
                                Field("name", FieldNode.Text("web")),
                                Field("namespace", FieldNode.Text("shop")),
                                Field("resourceVersion", FieldNode.Text(version.toString())),
                                Field("uid", FieldNode.Text(UID)),
                            ) + listOfNotNull(
                                labels.takeIf { it.isNotEmpty() }?.let { map ->
                                    Field("labels", FieldNode.Fields(map.map { (key, value) -> Field(key, FieldNode.Text(value)) }))
                                },
                            ),
                        ),
                    ),
                    Field(
                        "spec",
                        FieldNode.Fields(
                            listOf(
                                Field("replicas", FieldNode.Numeric(replicas.toString())),
                                Field(
                                    "template",
                                    FieldNode.Fields(
                                        listOf(
                                            Field(
                                                "spec",
                                                FieldNode.Fields(
                                                    listOf(Field("containers", FieldNode.Items(listOf(FieldNode.Fields(container))))),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            )
        }

        fun replicasOf(content: FieldNode.Fields): Int =
            (content.at("spec", "replicas") as FieldNode.Numeric).literal.toInt()

        fun imageOf(content: FieldNode.Fields): String {
            val containers = content.at("spec", "template", "spec", "containers") as FieldNode.Items
            val web = containers.values.first() as FieldNode.Fields
            return (web.entries.first { it.name == "image" }.value as FieldNode.Text).value
        }
    }
}

/**
 * A [YamlEditor] for ViewModel tests: the whole text in one string. [type] is the user's edit and runs the change
 * callback, as the real editor does.
 */
class TextEditor(initial: String, private val onChange: () -> Unit) : YamlEditor {
    override var text: String by mutableStateOf(initial)
        private set

    override var diagnostics: List<YamlDiagnostic> by mutableStateOf(emptyList())

    private val history = ArrayList<String>()

    fun type(new: String) {
        history += text
        text = new
        onChange()
    }

    override var insertions: InsertionGuard? = null

    /**
     * A paste into the field, as the section editor takes it: [new] is the whole text with the paste in. When the
     * screen's guard holds it, the text stays as it was and the screen gets it after the edit; else it is typed.
     */
    fun paste(new: String) {
        val guard = insertions
        if (guard != null && guard.holds(new)) guard.take(text, new) else type(new)
    }

    /** The user's edit of one line: [old] replaced by [new]. */
    fun replace(old: String, new: String) {
        check(old in text) { "$old is not in the draft" }
        type(text.replace(old, new))
    }

    override fun replaceText(text: String) {
        history.clear()
        this.text = text
        diagnostics = emptyList()
    }

    /** What the last [removeLines] took out, for the test to compare with the gateway's answer. */
    var removed: List<IntRange> = emptyList()
        private set

    override fun removeLines(text: String, removed: List<IntRange>) {
        this.removed = removed
        diagnostics = emptyList()
        type(text)
    }

    /** The lines [reveal] was asked to bring into view (0-based), in order. */
    val revealed = ArrayList<Int>()

    override val canUndo: Boolean get() = history.isNotEmpty()
    override val canRedo: Boolean get() = false

    override fun undo() {
        text = history.removeLastOrNull() ?: return
        onChange()
    }

    override fun redo() = Unit

    override fun search(query: String): List<YamlMatch> = emptyList()

    override fun reveal(match: YamlMatch) {
        revealed += match.line
    }

    override val wholeEditable: Boolean get() = true

    override val editing: Boolean get() = false

    /** The lines [edit] was asked to open, in order. */
    val edited = ArrayList<Int>()

    override fun edit(line: Int) {
        edited += line
    }

    @Composable
    override fun Content(modifier: Modifier, end: Dp) = Unit

    companion object {
        /** Makes [TextEditor]s and keeps the last one. */
        class Factory : YamlEditorFactory {
            var last: TextEditor? = null
                private set

            override fun create(text: String, onChange: () -> Unit): YamlEditor = TextEditor(text, onChange).also { last = it }
        }
    }
}
