package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.SealedOwner
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.SecretTexts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64

/**
 * A manifest's Secret values sealed at entry (M4-8 design 6.1, step A6): the gateway takes every value of a Secret's
 * `data` and `stringData`, and its `last-applied-configuration` annotation, out of the text before the editor shows it and
 * writes a token in its place, `⟪masked:<nonce>:<n>⟫`, in the value's own quoting (a block or plain scalar becomes a plain
 * token). Every object whose `kind` is `Secret` in any case and with space around it counts, whatever its `apiVersion`:
 * each document, and each item of an `items` list of any object, at any depth (a `v1` `List`, a `SecretList`, a `kind:
 * list`, a List in a List), which covers every object the read finds and more: sealing one too many is safe, one too few
 * is not. A Secret inside another object's fields (a template's list of objects, a custom resource) is no Secret here:
 * such kinds carry secrets by convention, and the app does not widen sealing to them silently.
 *
 * Nothing is guessed. The text is read again after the tokens are in: its objects must be the same, with a token exactly
 * where each value stood. Otherwise the whole text is refused, each cause with its own kind and line: a value behind an
 * anchor, an alias, a tag or a merge key ([Kind.SECRET_VALUE_REFERENCED]), a `data` or `stringData` that is no mapping and
 * a value that is no scalar ([Kind.SECRET_VALUE_NOT_PLAIN]), a value holding a token's marker
 * ([Kind.SECRET_VALUE_HOLDS_MARKER]), a sealed text over 512 KiB ([Kind.SEALED_TEXT_TOO_LARGE]) and anything else
 * ([Kind.SECRET_NOT_SEALABLE]). A text that cannot be read at all is refused with the reader's own problem when it may hold
 * a Secret ([mayHold]), and taken as it is otherwise. Null and empty values hold nothing and stay.
 *
 * A value that also stands elsewhere in the text (a comment, an image name, another object) no longer refuses it (A6
 * review, item 3): the app cannot hide what the user wrote outside the Secret, and says so where it stands ([repeats]).
 *
 * In the editor ([seal] with `inEditor`, A6 review item 5) a value that already holds a marker is a token of the screen's
 * seal, or one the read refuses: it stays as it is, and only the values in clear are sealed, numbered from `firstNumber`.
 */
internal object SecretSealing {
    /** What sealing a text gave. */
    sealed interface Result {
        /** The text holds no Secret value: it goes to the editor as it came. */
        data object Unchanged : Result

        /** [text] with a token for each of [values], the n-th of them token `firstNumber + n`. Never in [toString]. */
        class Sealed(val text: String, val values: List<SealFactory.Value>) : Result {
            override fun toString(): String = "Sealed(${values.size} values)"
        }

        class Refused(val problem: ManifestProblem) : Result {
            override fun toString(): String = "Refused(${problem.kind})"
        }
    }

    /** The shortest value whose repeats outside its Secret are pointed out: shorter ones are words of YAML. */
    const val REPEAT_MIN = 8

    private const val SECRET = "secret"
    private const val ITEMS = "items"
    private val FIELDS = listOf("data", "stringData")
    private val LAST_APPLIED_PATH = ObjectPath.of("metadata", "annotations", SecretMasking.LAST_APPLIED)

    /** Whether a text that cannot be read may hold a Secret: the domain's one rule, which the editor uses too. */
    fun mayHold(raw: String): Boolean = SecretTexts.mayHold(raw)

    /** [text] with every character as [isSecret] compares it: upper-cased, then lower-cased (`ſ` is `s`, `K` is `k`). */
    fun fold(text: String): String = buildString(text.length) { for (c in text) append(SecretTexts.fold(c)) }

    /** One Secret of the text: the object, where it stands below its document's object, and which of the same it is. */
    private class Candidate(val obj: ManifestObject, val top: Int, val steps: List<Any>, val owner: SealedOwner)

    fun seal(raw: String, nonce: String, firstNumber: Int = 0, inEditor: Boolean = false): Result {
        val stream = when (val decoded = ManifestTexts.decode(raw)) {
            is ManifestTexts.Decoded.Refused -> return unreadable(raw, decoded.problem)
            is ManifestTexts.Decoded.Stream -> decoded
        }
        val objects = ManifestTexts.objects(stream)
        if (objects.size > ManifestTexts.MAX_OBJECTS) return unreadable(raw, ManifestProblem(Kind.TOO_MANY_DOCUMENTS))
        val lines = stream.lines
        val text = lines.text
        val candidates = candidates(objects)
        val values = mutableListOf<SealFactory.Value>()
        val spans = mutableListOf<Span>()
        val placed = mutableListOf<Pair<Candidate, ObjectPath>>()
        for (candidate in candidates) {
            val root = candidate.obj.element as JsonObject
            val found = when (val listed = sealable(root, inEditor)) {
                is Sealable.Values -> listed.values
                is Sealable.Not -> return refused(listed.kind, candidate.obj, listed.path)
            }
            for ((path, value) in found) {
                val span = when (val at = span(lines, candidate.obj, path)) {
                    is Spanned.Found -> at
                    is Spanned.Not -> return refused(at.kind, candidate.obj, path)
                }
                val number = firstNumber + values.size
                spans += Span(span.first, span.last, span.style, EditTexts.token(nonce, number))
                values += SealFactory.Value(path, value.content, quoted = value.isString, owner = candidate.owner)
                placed += candidate to path
            }
        }
        if (values.isEmpty()) return Result.Unchanged
        val sorted = spans.sortedBy { it.start }
        if (sorted.zipWithNext().any { (a, b) -> a.end > b.start }) return Result.Refused(ManifestProblem(Kind.SECRET_NOT_SEALABLE))
        val sealed = buildString(text.length + spans.size * TOKEN_ROOM) {
            var at = 0
            for (span in sorted) {
                append(text, at, span.start)
                append(span.style.quote).append(span.token).append(span.style.quote)
                at = span.end
            }
            append(text, at, text.length)
        }
        // What the editor holds is what the next read bounds: a text that grew past it with its tokens is not taken.
        if (ManifestTexts.utf8Size(sealed, ManifestTexts.MAX_TEXT_BYTES) > ManifestTexts.MAX_TEXT_BYTES) {
            return Result.Refused(ManifestProblem(Kind.SEALED_TEXT_TOO_LARGE))
        }
        val differs = differing(objects, sealed, nonce, firstNumber, placed) ?: return Result.Sealed(sealed, values)
        // Said at the first value of the object that read back otherwise, or at the text when the objects did not match.
        val at = placed.firstOrNull { it.first.top == differs }
        return if (at ==
            null
        ) {
            Result.Refused(ManifestProblem(Kind.SECRET_NOT_SEALABLE))
        } else {
            refused(Kind.SECRET_NOT_SEALABLE, at.first.obj, at.second)
        }
    }

    /**
     * The Secrets of [objects] in the order of the text: each object whose kind [isSecret], and in every other object each
     * item of its `items` list, at any depth. Each with its [SealedOwner], counted among the Secrets before it.
     */
    private fun candidates(objects: List<ManifestObject>): List<Candidate> {
        val result = mutableListOf<Candidate>()
        val seen = HashMap<Triple<String, String?, String?>, Int>()
        fun visit(obj: ManifestObject, top: Int, steps: List<Any>) {
            val root = obj.element as? JsonObject ?: return
            if (isSecret(root)) {
                val metadata = root["metadata"] as? JsonObject
                val key = Triple(SECRET, ManifestTexts.text(metadata?.get("namespace")), ManifestTexts.text(metadata?.get("name")))
                val occurrence = seen[key] ?: 0
                seen[key] = occurrence + 1
                result += Candidate(obj, top, steps, SealedOwner(key.first, key.second, key.third, occurrence))
                return
            }
            val items = root[ITEMS] as? JsonArray ?: return
            items.forEachIndexed { at, item ->
                val prefix = "${obj.prefix}/$ITEMS/$at"
                visit(ManifestObject(obj.stream, prefix, item, obj.positions, obj.lines, inList = true), top, steps + ITEMS + at)
            }
        }
        objects.forEachIndexed { index, obj -> visit(obj, index, emptyList()) }
        return result
    }

    /** Whether [root] is a Secret: its `kind` is the text `Secret`, in any case and with space around it. */
    fun isSecret(root: JsonObject): Boolean = ManifestTexts.text(root["kind"])?.let { fold(it.trim()) } == SECRET

    /** The owner key of [root] as the read sees it: the same three as a [Candidate]'s, for [ManifestChecks]. */
    fun ownerKey(root: JsonObject): Triple<String, String?, String?> {
        val metadata = root["metadata"] as? JsonObject
        return Triple(SECRET, ManifestTexts.text(metadata?.get("namespace")), ManifestTexts.text(metadata?.get("name")))
    }

    private sealed interface Sealable {
        class Values(val values: List<Pair<ObjectPath, JsonPrimitive>>) : Sealable

        /** The value at [path] cannot be sealed, for the reason [kind]. */
        class Not(val path: ObjectPath, val kind: Kind) : Sealable
    }

    /**
     * The values of [root] to seal, by path: each value of `data` and `stringData` that is a scalar other than null and the
     * empty text, and the `last-applied-configuration` annotation; or a value the app cannot seal. A value holding a token's
     * marker is refused at entry; in the editor it stays for the read to judge.
     */
    private fun sealable(root: JsonObject, inEditor: Boolean): Sealable {
        val found = mutableListOf<Pair<ObjectPath, JsonPrimitive>>()
        fun take(path: ObjectPath, value: JsonElement?): Sealable.Not? {
            when {
                value == null || value is JsonNull -> Unit
                value !is JsonPrimitive -> return Sealable.Not(path, Kind.SECRET_VALUE_NOT_PLAIN)
                value.isString && value.content.isEmpty() -> Unit
                EditTexts.MARKER in value.content -> if (!inEditor) return Sealable.Not(path, Kind.SECRET_VALUE_HOLDS_MARKER)
                else -> found += path to value
            }
            return null
        }
        for (field in FIELDS) {
            when (val values = root[field]) {
                null, JsonNull -> Unit
                is JsonObject -> for ((key, value) in values) take(ObjectPath.of(field, key), value)?.let { return it }
                else -> return Sealable.Not(ObjectPath.of(field), Kind.SECRET_VALUE_NOT_PLAIN)
            }
        }
        val annotations = (root["metadata"] as? JsonObject)?.get("annotations") as? JsonObject
        take(LAST_APPLIED_PATH, annotations?.get(SecretMasking.LAST_APPLIED))?.let { return it }
        return Sealable.Values(found)
    }

    /** How a value was written, and so how its token is: in the same quotes, or plain. */
    private enum class Style(val quote: String) { DOUBLE("\""), SINGLE("'"), PLAIN("") }

    private class Span(val start: Int, val end: Int, val style: Style, val token: String)

    private sealed interface Spanned {
        class Found(val first: Int, val last: Int, val style: Style) : Spanned

        class Not(val kind: Kind) : Spanned
    }

    /** About how much longer a token is than a short value: room for the sealed text, so it is built once. */
    private const val TOKEN_ROOM = 48

    /**
     * Where the value at [path] of [obj] stands in the text, from its first character to after its last; or why that
     * cannot be told: no position (a merge key's), an anchor, an alias or a tag ([Kind.SECRET_VALUE_REFERENCED]), a block
     * scalar in a flow mapping or a quote that does not close ([Kind.SECRET_NOT_SEALABLE]).
     */
    private fun span(lines: TextLines, obj: ManifestObject, path: ObjectPath): Spanned {
        val text = lines.text
        val referenced = Spanned.Not(Kind.SECRET_VALUE_REFERENCED)
        val unsure = Spanned.Not(Kind.SECRET_NOT_SEALABLE)
        val at = obj.positions[ManifestTexts.pointer(obj.prefix, path)] ?: return referenced
        val parent = path.parent?.let { obj.positions[ManifestTexts.pointer(obj.prefix, it)] } ?: return referenced
        val start = lines.offset(at.line, at.column) ?: return unsure
        val mapping = lines.offset(parent.line, parent.column) ?: return unsure
        // A tag or an anchor on the mapping itself: where its values stand is the reader's to know, not the text's.
        if (text.getOrNull(mapping) == '!' || text.getOrNull(mapping) == '&') return referenced
        val flow = text.getOrNull(mapping) == '{'
        // The key's column: a block mapping starts at its first key; values of it are indented more.
        val keyColumn = parent.column
        return when (text.getOrNull(start)) {
            null -> unsure
            '&', '*', '!' -> referenced
            '"' -> quoted(text, start, '"')?.let { Spanned.Found(start, it, Style.DOUBLE) } ?: unsure
            '\'' -> quoted(text, start, '\'')?.let { Spanned.Found(start, it, Style.SINGLE) } ?: unsure
            '|', '>' -> if (flow) unsure else Spanned.Found(start, block(lines, at.line, keyColumn), Style.PLAIN)
            else -> Spanned.Found(start, plain(lines, at.line, start, keyColumn, flow), Style.PLAIN)
        }
    }

    /** After the closing quote of the scalar quoted with [quote] at [start], or null when it does not close. */
    private fun quoted(text: String, start: Int, quote: Char): Int? {
        var i = start + 1
        while (i < text.length) {
            val c = text[i]
            when {
                quote == '"' && c == '\\' -> i += 2
                c == quote && quote == '\'' && text.getOrNull(i + 1) == '\'' -> i += 2
                c == quote -> return i + 1
                else -> i++
            }
        }
        return null
    }

    /** After the last character of the block scalar whose header is on [line]: the last line indented past the key. */
    private fun block(lines: TextLines, line: Int, keyColumn: Int): Int {
        var last = line
        var next = line + 1
        while (next <= lines.count && (lines.isBlank(next) || indent(lines.content(next)) > keyColumn)) {
            if (!lines.isBlank(next)) last = next
            next++
        }
        return lines.end(last)
    }

    /**
     * After the last character of the plain scalar at [start] on [line]: up to a comment or the end of the line (in a flow
     * mapping also a `,`, `}` or `]`), and in a block mapping over every following line indented past the key that is no
     * comment. White space at its end is no part of it.
     */
    private fun plain(lines: TextLines, line: Int, start: Int, keyColumn: Int, flow: Boolean): Int {
        val text = lines.text
        fun endOn(from: Int, lineEnd: Int): Int {
            var i = from
            while (i < lineEnd) {
                val c = text[i]
                if (c == '#' && i > from && text[i - 1].isWhitespace()) break
                if (flow && (c == ',' || c == '}' || c == ']')) break
                i++
            }
            while (i > from && text[i - 1].isWhitespace()) i--
            return i
        }
        var end = endOn(start, lines.end(line))
        if (flow) return flowEnd(lines, line, end)
        var next = line + 1
        while (next <= lines.count) {
            val content = lines.content(next)
            if (content.isBlank()) {
                next++
                continue
            }
            if (indent(content) <= keyColumn || content.trimStart().startsWith("#")) break
            val from = lines.start(next) + indent(content)
            end = endOn(from, lines.end(next))
            next++
        }
        return end
    }

    /**
     * After the last character of a plain scalar of a flow mapping that ends at [end] on [line]: when the line ended it
     * and no `,`, `}` or `]` did, the scalar goes on over the next lines that are no comment, to the character that does.
     */
    private fun flowEnd(lines: TextLines, line: Int, end: Int): Int {
        val text = lines.text
        var i = end
        while (i < lines.end(line) && text[i].isWhitespace()) i++
        if (i < lines.end(line)) return end
        var last = end
        var next = line + 1
        while (next <= lines.count) {
            val content = lines.content(next)
            val trimmed = content.trimStart()
            if (trimmed.isEmpty()) {
                next++
                continue
            }
            if (trimmed.startsWith("#")) return last
            var at = lines.start(next) + (content.length - trimmed.length)
            val lineEnd = lines.end(next)
            while (at < lineEnd) {
                val c = text[at]
                if (c == ',' || c == '}' || c == ']' || (c == '#' && text[at - 1].isWhitespace())) break
                at++
            }
            var stop = at
            while (stop > lines.start(next) && text[stop - 1].isWhitespace()) stop--
            if (stop > lines.start(next) + (content.length - trimmed.length)) last = stop
            if (at < lineEnd) return last
            next++
        }
        return last
    }

    /** The column of the first character of [content] that is no space, from 1. */
    private fun indent(content: String): Int = content.indexOfFirst { it != ' ' }.let { if (it < 0) content.length else it } + 1

    /**
     * Null when [sealed] reads as [objects] with the token of each value [placed] names where it stood, token
     * `firstNumber + n` for the n-th; else the index of the first object that reads otherwise, or -1 when the objects do
     * not match at all. One rebuild of each object, so the check grows with the text, not with its square.
     */
    private fun differing(
        objects: List<ManifestObject>,
        sealed: String,
        nonce: String,
        firstNumber: Int,
        placed: List<Pair<Candidate, ObjectPath>>,
    ): Int? {
        val again = (ManifestTexts.decode(sealed) as? ManifestTexts.Decoded.Stream)?.let(ManifestTexts::objects) ?: return -1
        if (again.size != objects.size) return -1
        val byTop = HashMap<Int, MutableList<Pair<List<Any>, JsonElement>>>()
        placed.forEachIndexed { n, (candidate, path) ->
            byTop.getOrPut(candidate.top) { mutableListOf() } +=
                (candidate.steps + keys(path)) to JsonPrimitive(EditTexts.token(nonce, firstNumber + n))
        }
        return objects.indices.firstOrNull { index ->
            val before = objects[index]
            val after = again[index]
            val expected = byTop[index]?.let { replacedAll(before.element, it) } ?: before.element
            before.prefix != after.prefix || expected != after.element
        }
    }

    private fun keys(path: ObjectPath): List<Any> = path.steps.map { step ->
        when (step) {
            is Step.Key -> step.name
            is Step.Index -> step.index
            else -> error("no such step in a sealed path")
        }
    }

    /** A tree of the places to replace, by key (a [String]) or index (an [Int]). */
    private class Places {
        val children = HashMap<Any, Places>()
        var value: JsonElement? = null
    }

    /** [node] with each value of [replacements] at its place, rebuilding only the nodes on the way to one, once. */
    private fun replacedAll(node: JsonElement, replacements: List<Pair<List<Any>, JsonElement>>): JsonElement {
        val root = Places()
        for ((steps, value) in replacements) {
            var at = root
            for (step in steps) at = at.children.getOrPut(step) { Places() }
            at.value = value
        }
        return rebuilt(node, root)
    }

    private fun rebuilt(node: JsonElement, places: Places): JsonElement {
        places.value?.let { return it }
        if (places.children.isEmpty()) return node
        return when (node) {
            is JsonObject -> JsonObject(node.mapValues { (name, child) -> places.children[name]?.let { rebuilt(child, it) } ?: child })
            is JsonArray -> JsonArray(node.mapIndexed { index, child -> places.children[index]?.let { rebuilt(child, it) } ?: child })
            else -> node
        }
    }

    /**
     * [root] with each value [entries] name put back from [sealed], for the body of the dry run and the apply, or null once
     * a value is gone (the lock dropped them). A text value goes back as text, exactly as it was decoded; a number or a
     * boolean as the literal it was. One rebuild, however many values.
     */
    fun restored(root: JsonObject, entries: List<SealedEntry>, sealed: SealedValues?, factory: EditFactory): JsonObject? {
        if (entries.isEmpty()) return root
        if (sealed == null) return null
        val replacements = ArrayList<Pair<List<Any>, JsonElement>>(entries.size)
        for (entry in entries) {
            val value = factory.unseal(sealed, entry.number) ?: return null
            val element = if (value.quoted) {
                JsonPrimitive(value.text)
            } else {
                runCatching {
                    Json.parseToJsonElement(value.text)
                }.getOrNull() as? JsonPrimitive
            }
            replacements += keys(entry.path) to (element ?: return null)
        }
        return replacedAll(root, replacements) as JsonObject
    }

    /** One place outside its Secret where a sealed value stands in clear: [line] and [column] from 1, [number] its token. */
    class Repeat(val offset: Int, val line: Int, val column: Int, val number: Int) {
        override fun toString(): String = "Repeat(line $line, token $number)"
    }

    /**
     * Every place in [text] (without a byte order mark) outside the tokens of [sealed] where one of its values of
     * [REPEAT_MIN] characters or more stands in clear (A6 review, items 2 and 3): as written, and in its other encoding, a
     * `data` value decoded from base64 (when that is UTF-8) and a `stringData` value as base64, as the channel's scrub
     * looks for both. The `last-applied-configuration` copy is no value of its own here. One per line and value, in the
     * order of the text. The Secret's own lines count too: a value that equals its key or the Secret's name stands in
     * clear there, and the hint says so (A6 third review: kept, as the screen shows that text and the server stores it).
     * Each position of the text is looked at once, against the values that start the same way, so a text of many values
     * costs about what one does.
     */
    fun repeats(text: String, sealed: SealedValues, factory: EditFactory): List<Repeat> {
        val needles = HashMap<String, MutableList<Pair<String, Int>>>()
        for (number in 0 until sealed.size) {
            val path = sealed.pathOf(number) ?: continue
            val field = (path.steps.firstOrNull() as? Step.Key)?.name
            if (field !in FIELDS) continue
            val value = factory.unseal(sealed, number) ?: return emptyList()
            val forms = buildList {
                add(value.text)
                if (field == "data") {
                    runCatching { Base64.Default.decode(value.text).decodeToString(throwOnInvalidSequence = true) }.getOrNull()?.let(::add)
                } else {
                    add(Base64.Default.encode(value.text.encodeToByteArray()))
                }
            }
            for (form in forms.distinct()) {
                if (form.length >= REPEAT_MIN) needles.getOrPut(form.substring(0, REPEAT_MIN)) { mutableListOf() } += form to number
            }
        }
        if (needles.isEmpty()) return emptyList()
        // The tokens of this seal are blanked: a nonce's hex digits are no value.
        val blanked = StringBuilder(text)
        Regex(Regex.escape(EditTexts.MARKER + sealed.nonce) + ":[0-9]+⟫").findAll(text).forEach { token ->
            for (i in token.range) blanked.setCharAt(i, '\u0000')
        }
        val searched = blanked.toString()
        val lines = TextLines(text)
        val found = mutableListOf<Repeat>()
        val seen = HashSet<Pair<Int, Int>>()
        for (i in 0..searched.length - REPEAT_MIN) {
            val starting = needles[searched.substring(i, i + REPEAT_MIN)] ?: continue
            for ((form, number) in starting) {
                if (!searched.regionMatches(i, form, 0, form.length)) continue
                val line = lines.lineOf(i)
                if (!seen.add(line to number)) continue
                found += Repeat(i, line, lines.columnOf(i), number)
            }
        }
        return found
    }

    /** The problems of the sealed value of token [number] at [path]: gone, no base64 under `data`, or a placeholder. */
    fun valueProblems(path: ObjectPath, number: Int, sealed: SealedValues, factory: EditFactory): List<Kind> {
        val value = factory.unseal(sealed, number) ?: return listOf(Kind.SEALED_VALUES_DROPPED)
        val field = (path.steps.firstOrNull() as? Step.Key)?.name
        val decoded = if (field == "data") {
            val bytes = if (value.quoted) runCatching { Base64.Default.decode(value.text) }.getOrNull() else null
            bytes ?: return listOf(Kind.SEALED_VALUE_NOT_BASE64)
            runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        } else {
            null
        }
        val placeholder =
            field != "metadata" && (PLACEHOLDER.containsMatchIn(value.text) || decoded?.let(PLACEHOLDER::containsMatchIn) == true)
        return if (placeholder) listOf(Kind.SEALED_VALUE_PLACEHOLDER) else emptyList()
    }

    /**
     * A value that looks like a template's placeholder, whole: `${…}`, `$(…)`, `{{…}}`, `<…>`, `%{…}`, `__…__`. Every brace
     * is escaped: Android's regex engine (ICU) refuses a bare `}` that the JDK's takes as a literal, and this object would
     * fail to load on a device (`AndroidRegexArchitectureTest`).
     */
    private val PLACEHOLDER =
        Regex("""^\s*(\$\{[^\}]*\}|\$\([^)]*\)|\{\{.*\}\}|<[^<>]+>|%\{[^\}]*\}|__[A-Za-z0-9_.-]+__)\s*$""", RegexOption.DOT_MATCHES_ALL)

    /** A text that cannot be read: refused with the reader's own problem, at its line, when it may hold a Secret. */
    private fun unreadable(raw: String, problem: ManifestProblem): Result = if (mayHold(raw)) Result.Refused(problem) else Result.Unchanged

    private fun refused(kind: Kind, obj: ManifestObject, path: ObjectPath): Result = Result.Refused(ManifestTexts.problem(kind, obj, path))
}
