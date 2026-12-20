package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The server's notation of a field (a field-manager conflict's `.spec.template.spec.containers[name="web"].image`, M4-8
 * design 5.4) mapped to one value of a manifest's decoded object, guided by the object itself: a field name may hold dots
 * (`.metadata.labels.app.kubernetes.io/name`), so the path is read only along keys that are there. A path that names no
 * value, or more than one, maps to none: it is listed for the user, never guessed (S31).
 */
internal object ManifestFieldPaths {
    /** Longer than any path the server writes for an object the API server stores; longer text is not read. */
    private const val MAX_PATH_CHARS = 16 * 1024

    fun resolve(field: String, root: JsonObject): ObjectPath? {
        if (field.length > MAX_PATH_CHARS || field.isEmpty()) return null
        val found = mutableListOf<ObjectPath>()
        walk(field, 0, root, ObjectPath.ROOT, found)
        return found.singleOrNull()
    }

    private fun walk(field: String, at: Int, node: JsonElement, path: ObjectPath, found: MutableList<ObjectPath>) {
        if (found.size > 1) return
        if (at == field.length) {
            if (!path.isRoot) found += path
            return
        }
        when (node) {
            is JsonObject -> {
                if (field[at] != '.') return
                for ((name, value) in node) {
                    val end = at + 1 + name.length
                    if (!field.startsWith(name, at + 1)) continue
                    if (end < field.length && field[end] != '.' && field[end] != '[') continue
                    walk(field, end, value, path + Step.Key(name), found)
                }
            }
            is JsonArray -> {
                if (field[at] != '[') return
                val close = closing(field, at + 1) ?: return
                val inside = field.substring(at + 1, close)
                for (index in matches(inside, node)) walk(field, close + 1, node[index], path + Step.Index(index), found)
            }
            else -> Unit
        }
    }

    /** The items of [list] that `[`[inside]`]` names: `[3]` by position, `[="v"]` by value, `[name="web"]` by keys. */
    private fun matches(inside: String, list: JsonArray): List<Int> {
        if (inside.isNotEmpty() && inside.all { it in '0'..'9' }) {
            return listOfNotNull(inside.toIntOrNull()?.takeIf { it < list.size })
        }
        if (inside.startsWith("=")) {
            val value = json(inside.substring(1)) ?: return emptyList()
            return list.indices.filter { list[it] == value }
        }
        val keys = pairs(inside) ?: return emptyList()
        return list.indices.filter { index ->
            val item = list[index] as? JsonObject
            item != null && keys.all { (name, value) -> item[name] == value }
        }
    }

    /** `name=value,name=value` with JSON values, or null when it does not read so. */
    private fun pairs(inside: String): List<Pair<String, JsonElement>>? {
        val result = mutableListOf<Pair<String, JsonElement>>()
        var at = 0
        while (at < inside.length) {
            val equals = inside.indexOf('=', at)
            if (equals <= at) return null
            val name = inside.substring(at, equals)
            val end = valueEnd(inside, equals + 1) ?: return null
            result += name to (json(inside.substring(equals + 1, end)) ?: return null)
            at = if (end < inside.length && inside[end] == ',') end + 1 else end
        }
        return result.takeIf { it.isNotEmpty() }
    }

    /** Where the JSON value starting at [from] ends: after its closing quote, or at the next `,`. */
    private fun valueEnd(text: String, from: Int): Int? {
        if (from >= text.length) return null
        if (text[from] != '"') return text.indexOf(',', from).takeIf { it >= 0 } ?: text.length
        var i = from + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
                else -> i++
            }
        }
        return null
    }

    /** The `]` that closes a bracket opened before [from], stepping over quoted text. */
    private fun closing(text: String, from: Int): Int? {
        var i = from
        var quoted = false
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '\\' -> i++
                c == '"' -> quoted = !quoted
                !quoted && c == ']' -> return i
            }
            i++
        }
        return null
    }

    private fun json(text: String): JsonElement? = try {
        Json.parseToJsonElement(text).takeIf { it is JsonPrimitive }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * Takes values out of a manifest's text as whole lines (M4-8 design 3.6 and 5.4), keeping every other line as the user
 * wrote it. Each cut is checked before it is kept: the text without those lines must read back as exactly the old
 * documents without that value. A value the cut cannot take out so (a field in a `{ }` flow mapping, the first field of
 * a list item on the line of its `-`, a value that came from an alias) is refused, and the text stays as it was.
 *
 * Positions come from the reader, which names the start of each value only. A key of a block mapping starts at the
 * mapping's column; an item of a block list at the column of its `-`. A value's lines run to the line before the next
 * key or item of the same mapping or list, or to the end of what holds it.
 */
internal class ManifestCutter(text: String) {
    var text: String = ManifestTexts.withoutBom(text)
        private set

    private var stream: ManifestTexts.Decoded.Stream = when (val decoded = ManifestTexts.decode(text)) {
        is ManifestTexts.Decoded.Stream -> decoded
        is ManifestTexts.Decoded.Refused -> throw IllegalArgumentException("the text is not a manifest")
    }

    /** The objects of the text as it stands now. */
    var objects: List<ManifestObject> = ManifestTexts.objects(stream)
        private set

    /** The original line of each line of the text as it stands now. */
    private val origin = MutableList(stream.lines.count) { it + 1 }

    private val gone = sortedSetOf<Int>()

    /** The lines of the original text that went, as ranges. */
    val removed: List<IntRange>
        get() = buildList {
            var start = -1
            var last = -1
            for (line in gone) {
                if (line != last + 1) {
                    if (start >= 0) add(start..last)
                    start = line
                }
                last = line
            }
            if (start >= 0) add(start..last)
        }

    /** How many times the cutter read the text again; past [MAX_READS] it cuts nothing more (the cost of hostile text). */
    var reads: Int = 0
        private set

    /**
     * Takes the value at each of [targets] (an object's index and a path in it) out of the text, all at once, or none of
     * them. A mapping or list that would be left empty goes with them, so the text never sets a field to null by accident
     * (`labels:` with nothing under it). The identity of an object never goes. True when the text changed.
     */
    fun cut(targets: List<Pair<Int, ObjectPath>>): Boolean = plan(targets)?.let(::apply) ?: false

    /**
     * Whether the value at [path] of object [index] can go as lines of the text as it stands: no read of the text, so a
     * caller cuts only what can go and lists the rest without paying a read for each.
     */
    fun cuttable(index: Int, path: ObjectPath): Boolean = plan(listOf(index to path)) != null

    private class Plan(val lost: Set<Int>, val expected: List<JsonElement>)

    private fun plan(targets: List<Pair<Int, ObjectPath>>): Plan? {
        if (targets.isEmpty()) return null
        val lost = sortedSetOf<Int>()
        val expected = stream.documents.map { it.element }.toMutableList()
        for ((index, paths) in targets.groupBy({ it.first }, { it.second })) {
            val obj = objects.getOrNull(index) ?: return null
            val root = obj.element as? JsonObject ?: return null
            if (paths.any { it.isRoot || it.steps.any { step -> step is Step.Item } || ManifestTexts.at(root, it) == null }) return null
            val cuts = widened(root, paths.toSet()) ?: return null
            for (target in cuts) {
                val range = range(obj, target) ?: return null
                lost += range
            }
            val item = without(root, cuts)
            expected[obj.stream] = replace(expected[obj.stream], obj.prefix, item)
        }
        return Plan(lost, expected)
    }

    private fun apply(plan: Plan): Boolean {
        if (reads >= MAX_READS) return false
        val shorter = stream.lines.without(plan.lost)
        reads++
        val decoded = ManifestTexts.decode(shorter) as? ManifestTexts.Decoded.Stream ?: return false
        if (decoded.documents.map { it.element } != plan.expected) return false
        plan.lost.sortedDescending().forEach { line -> gone += origin.removeAt(line - 1) }
        text = shorter
        stream = decoded
        objects = ManifestTexts.objects(decoded)
        return true
    }

    /**
     * [paths] with every mapping or list whose values would all go put in their place, inner paths dropped; null when a
     * path is part of the object's identity.
     */
    private fun widened(root: JsonObject, paths: Set<ObjectPath>): Set<ObjectPath>? {
        var cuts = paths.filter { path -> paths.none { it != path && it.contains(path) } }.toSet()
        while (true) {
            val parent = cuts.mapNotNull { it.parent }.firstOrNull { parent ->
                if (parent.isRoot || parent in KEPT) return@firstOrNull false
                val children = when (val container = ManifestTexts.at(root, parent)) {
                    is JsonObject -> container.keys.map { parent + Step.Key(it) }
                    is JsonArray -> container.indices.map { parent + Step.Index(it) }
                    else -> return@firstOrNull false
                }
                children.all { it in cuts }
            } ?: break
            cuts = cuts.filterNot { parent.contains(it) }.toSet() + parent
        }
        return cuts.takeIf { it.none { cut -> cut in KEPT } }
    }

    /** [node] without the values at [cuts], all positions taken before any goes. */
    private fun without(node: JsonElement, cuts: Set<ObjectPath>, path: ObjectPath = ObjectPath.ROOT): JsonElement = when (node) {
        is JsonObject -> JsonObject(
            node.entries.filter { path + Step.Key(it.key) !in cuts }
                .associate { (name, value) -> name to without(value, cuts, path + Step.Key(name)) },
        )
        is JsonArray -> JsonArray(
            node.withIndex().filter { path + Step.Index(it.index) !in cuts }.map { (index, value) ->
                without(
                    value,
                    cuts,
                    path + Step.Index(index),
                )
            },
        )
        else -> node
    }

    /** The lines of the value at [path] of [obj], key or `-` included, or null when they cannot be told. */
    private fun range(obj: ManifestObject, path: ObjectPath): IntRange? {
        val lines = stream.lines
        val start = startLine(obj, path) ?: return null
        val end = endLine(obj, path) ?: return null
        if (end < start) return null
        val column = obj.positions[ManifestTexts.pointer(obj.prefix, path.parent ?: return null)]?.column ?: return null
        var last = end
        // A comment or blank line before the next key belongs to it, not to the value that goes.
        while (last > start && (lines.isBlank(last) || lines.isCommentAt(last, column))) last--
        return start..last
    }

    /** The line of [path]'s key, or of its item's `-`; null when something else stands before it on that line. */
    private fun startLine(obj: ManifestObject, path: ObjectPath): Int? {
        val lines = stream.lines
        val parent = path.parent ?: return null
        if (!block(obj, parent)) return null
        val holder = obj.positions[ManifestTexts.pointer(obj.prefix, parent)] ?: return null
        val value = obj.positions[ManifestTexts.pointer(obj.prefix, path)] ?: return null
        val column = holder.column
        for (line in value.line downTo holder.line) {
            val content = lines.content(line)
            if (content.length < column || content.substring(0, column - 1).any { it != ' ' }) continue
            val rest = content.substring(column - 1)
            val found = when (val step = path.steps.last()) {
                is Step.Key -> (rest.startsWith(step.name) && rest.substring(step.name.length).trimStart(' ').startsWith(":")) ||
                    rest.startsWith("\"") || rest.startsWith("'")
                is Step.Index -> rest.startsWith("- ") || rest == "-"
                is Step.Item -> false
            }
            if (found) return line
        }
        return null
    }

    /** The last line of [path]'s value: the line before the next key or item of the same holder, or the holder's end. */
    private fun endLine(obj: ManifestObject, path: ObjectPath): Int? {
        val parent = path.parent ?: return obj.lines.last
        val holder = ManifestTexts.at(obj.element, parent)
        val next: ObjectPath? = when (val step = path.steps.last()) {
            is Step.Key -> (holder as? JsonObject)?.keys?.toList()?.let { keys ->
                keys.getOrNull(keys.indexOf(step.name) + 1)?.let { parent + Step.Key(it) }
            }
            is Step.Index -> (holder as? JsonArray)?.takeIf { step.index + 1 < it.size }?.let { parent + Step.Index(step.index + 1) }
            is Step.Item -> return null
        }
        if (next != null) return startLine(obj, next)?.minus(1)
        return if (parent.isRoot) obj.lines.last else endLine(obj, parent)
    }

    /** Whether the value at [path] and everything that holds it are block mappings and lists, not `{ }` or `[ ]`. */
    private fun block(obj: ManifestObject, path: ObjectPath): Boolean {
        val pointers = buildList {
            if (obj.inList) {
                add("")
                add("/items")
            }
            generateSequence(path) { it.parent }.forEach { add(ManifestTexts.pointer(obj.prefix, it)) }
        }
        val lines = stream.lines
        return pointers.all { pointer ->
            val at = obj.positions[pointer] ?: return@all false
            val content = lines.content(at.line)
            val c = content.getOrNull(at.column - 1) ?: return@all false
            c != '{' && c != '[' && c != '&' && c != '!' && c != '*'
        }
    }

    private fun replace(document: JsonElement, prefix: String, item: JsonElement): JsonElement {
        if (prefix.isEmpty()) return item
        val index = prefix.substringAfterLast('/').toInt()
        val list = document as JsonObject
        val items = list.getValue("items") as JsonArray
        return JsonObject(list + ("items" to JsonArray(items.mapIndexed { at, old -> if (at == index) item else old })))
    }

    override fun toString(): String = "ManifestCutter(${objects.size} objects, ${gone.size} lines removed)"

    companion object {
        /** A cut reads the whole text again to check it; a text that refuses cut after cut gets no more than these. */
        const val MAX_READS: Int = 24

        /**
         * What makes the object the one it is: never cut. Without its namespace a namespaced object would move to the
         * default namespace, a different object.
         */
        private val KEPT = setOf(
            ObjectPath.of("apiVersion"),
            ObjectPath.of("kind"),
            ObjectPath.of("metadata"),
            ObjectPath.of("metadata", "name"),
            ObjectPath.of("metadata", "namespace"),
        )
    }
}
