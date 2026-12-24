package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.kubekmp.yaml.YamlDecodeException
import io.github.johnnycube.kubekmp.yaml.YamlDocument
import io.github.johnnycube.kubekmp.yaml.YamlPosition
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What checking an edited text against its base gave, before anything is read from the cluster. */
internal sealed interface EditCheck {
    /**
     * The text is one object that may be saved as an edit of the base: [document] as decoded, with [positions] for its
     * values, and [kept], the path of each token left in place with its number. The tokens are still in [document].
     */
    class Passed(val document: JsonObject, val positions: Map<String, YamlPosition>, val kept: Map<ObjectPath, Int>) : EditCheck {
        fun problem(kind: EditProblem.Kind, path: ObjectPath): EditProblem = EditChecks.problem(kind, path, positions)

        override fun toString(): String = "Passed(${kept.size} tokens kept)"
    }

    /** The text cannot be saved as it stands. */
    class Refused(val problems: List<EditProblem>) : EditCheck {
        override fun toString(): String = "Refused($problems)"
    }

    /** The base's own text does not hold its tokens: it was not opened by this gateway, or it was changed. */
    data object NotAnOpening : EditCheck
}

/**
 * The local checks of an edited text (M4-1 design 3.5), in the order a person fixes them: syntax first, then what makes
 * the text another object, then the masked values. Every problem names a line and a column where the text has one and
 * never quotes the text, which may hold what the user typed into a Secret.
 */
internal object EditChecks {
    fun check(base: EditBase, text: String): EditCheck {
        val opening = EditTexts.opening(base) ?: return EditCheck.NotAnOpening
        val document = when (val parsed = parse(text)) {
            is Parsed.Document -> parsed.document
            is Parsed.Problem -> return EditCheck.Refused(listOf(parsed.problem))
        }
        val root = document.element as JsonObject
        val positions = document.positions
        val problems = mutableListOf<EditProblem>()
        identity(base, root).forEach { (kind, path) -> problems += problem(kind, path, positions) }
        val kept = LinkedHashMap<ObjectPath, Int>()
        val misplaced = mutableListOf<ObjectPath>()
        tokens(root, ObjectPath.ROOT, opening, kept, misplaced)
        misplaced.forEach { problems += problem(EditProblem.Kind.TOKEN_MISPLACED, it, positions) }
        // Where the edited object's policy masks a value, only a token of that very value may stand.
        val masked = EditTexts.maskedValues(SecretMasking.mask(Objects.fields(root), SecretMasking.policyFor(base.ref.kind)))
        for ((path, _) in masked) {
            if (path in kept || path in misplaced) continue
            val value = EditTexts.at(root, path)
            // `data: null` holds no value: every value is removed, which an edit may do.
            if (value == JsonNull && path.steps.size == 1) continue
            problems += problem(EditProblem.Kind.MASKED_VALUE_SET, path, positions)
        }
        return if (problems.isEmpty()) EditCheck.Passed(root, positions, kept) else EditCheck.Refused(problems)
    }

    private sealed interface Parsed {
        class Document(val document: YamlDocument) : Parsed

        class Problem(val problem: EditProblem) : Parsed
    }

    /** Exactly one document holding one object; the library's errors carry a position and never the input. */
    private fun parse(text: String): Parsed {
        val documents = try {
            KubeYaml.decodeAllWithPositions(text, EditTexts.LIMITS)
        } catch (error: YamlDecodeException) {
            val kind = if (error.kind == YamlDecodeException.Kind.DUPLICATE_KEY) EditProblem.Kind.DUPLICATE_KEY else EditProblem.Kind.SYNTAX
            return Parsed.Problem(EditProblem(kind, error.line.takeIf { it > 0 }, error.column.takeIf { it > 0 }))
        }
        val first = documents.firstOrNull()
        return when {
            first == null -> Parsed.Problem(EditProblem(EditProblem.Kind.SYNTAX))
            documents.size > 1 -> {
                val second = documents[1].positions[""]
                Parsed.Problem(EditProblem(EditProblem.Kind.SYNTAX, second?.line, second?.column))
            }
            first.element !is JsonObject -> {
                val at = first.positions[""]
                Parsed.Problem(EditProblem(EditProblem.Kind.SYNTAX, at?.line, at?.column))
            }
            else -> Parsed.Document(first)
        }
    }

    /**
     * What would make the text another object, or the save blind to a concurrent change: `apiVersion`, `kind`, the name
     * and the namespace must be the base's (an edit neither creates nor renames), and so must the uid and the
     * `resourceVersion`, which the update carries as its precondition (S10). `managedFields` is the server's.
     */
    private fun identity(base: EditBase, root: JsonObject): List<Pair<EditProblem.Kind, ObjectPath>> = buildList {
        fun expect(path: ObjectPath, value: String?) {
            val found = EditTexts.at(root, path)
            val same = if (value == null) found == null else found is JsonPrimitive && found.isString && found.content == value
            if (!same) add(EditProblem.Kind.IDENTITY_CHANGED to path)
        }
        expect(ObjectPath.of("apiVersion"), base.apiVersion)
        expect(ObjectPath.of("kind"), base.ref.kind.kind)
        expect(ObjectPath.of("metadata", "name"), base.ref.name)
        expect(ObjectPath.of("metadata", "namespace"), base.ref.namespace)
        expect(ObjectPath.of("metadata", "uid"), base.uid)
        expect(ObjectPath.of("metadata", "resourceVersion"), base.resourceVersion)
        if (EditTexts.at(root, MANAGED_FIELDS) != null) add(EditProblem.Kind.MANAGED_FIELDS to MANAGED_FIELDS)
    }

    /**
     * Sorts every text that holds the token marker: a token of this opening, once, at the path it was given for, is
     * kept; anything else is misplaced: a token moved, copied, renumbered or of another opening, a token inside a longer
     * text or in a key, and text that only looks like one.
     */
    private fun tokens(
        node: JsonElement,
        path: ObjectPath,
        opening: Opening,
        kept: MutableMap<ObjectPath, Int>,
        misplaced: MutableList<ObjectPath>,
    ) {
        when (node) {
            is JsonObject -> node.forEach { (name, value) ->
                val at = path + Step.Key(name)
                if (EditTexts.MARKER in name) misplaced += at else tokens(value, at, opening, kept, misplaced)
            }
            is JsonArray -> node.forEachIndexed { index, value -> tokens(value, path + Step.Index(index), opening, kept, misplaced) }
            is JsonPrimitive -> {
                if (!node.isString || EditTexts.MARKER !in node.content) return
                // A path holds one value, so a token can be kept once: a copy stands elsewhere and is misplaced.
                val number = EditTexts.parseToken(node.content)
                    ?.takeIf { (nonce, number) -> nonce == opening.nonce && opening.numberAt(path) == number }?.second
                if (number != null) kept[path] = number else misplaced += path
            }
        }
    }

    fun problem(kind: EditProblem.Kind, path: ObjectPath, positions: Map<String, YamlPosition>): EditProblem {
        // A value that is not there (a removed name) is placed at the nearest value that is.
        val position = generateSequence(path) { it.parent }.firstNotNullOfOrNull { positions[EditTexts.pointer(it)] }
        return EditProblem(kind, position?.line, position?.column, path.text)
    }

    private val MANAGED_FIELDS = ObjectPath.of("metadata", "managedFields")
}
