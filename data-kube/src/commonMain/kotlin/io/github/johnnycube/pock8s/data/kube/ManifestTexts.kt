package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.kubekmp.yaml.YamlDecodeException
import io.github.johnnycube.kubekmp.yaml.YamlDocument
import io.github.johnnycube.kubekmp.yaml.YamlLimits
import io.github.johnnycube.kubekmp.yaml.YamlPosition
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The text of a manifest as the YAML reader sees it (M4-8 design 3.1, 3.2): the bounds, the stream of documents with the
 * position of every value in the whole text, and the objects in it, a `v1` `List` opened into its items. Pure: no client,
 * no discovery. Nothing here quotes the text: a problem is a kind, a line, a column and the path of a field.
 */
internal object ManifestTexts {
    /** The largest text a manifest may be, in UTF-8 bytes: the kubeconfig's cap (design 3.1). */
    const val MAX_TEXT_BYTES: Int = 512 * 1024

    /** The most objects a manifest may hold, the items of a `kind: List` one each. */
    const val MAX_OBJECTS: Int = 100

    /** The largest body an apply sends: the API server stores about 1.5 MiB per object. */
    const val MAX_BODY_BYTES: Int = 1024 * 1024

    /**
     * The library's limits for manifests with the app's own size and document count. The library counts documents as
     * they start, empty ones too, so a stream of more than [MAX_OBJECTS] documents stops the reader early. Alias expansion
     * stays bounded by the library (100,000 values), depth by the JSON reader's 256.
     */
    val LIMITS: YamlLimits = YamlLimits.Manifests.let { library ->
        YamlLimits(
            maxInputChars = MAX_TEXT_BYTES,
            maxDepth = library.maxDepth,
            maxNodes = library.maxNodes,
            maxAliasExpandedNodes = library.maxAliasExpandedNodes,
            maxDocuments = MAX_OBJECTS,
            maxKeyChars = library.maxKeyChars,
        )
    }

    /**
     * The most JSON all objects of a text may come to once their aliases are expanded. A text without aliases comes to
     * about its own size; past this, aliases make it larger than any manifest needs, and each check that walks the objects
     * would walk it all (design 3.1).
     */
    const val MAX_EXPANDED_BYTES: Int = 4 * 1024 * 1024

    /** The longest key a problem's path names whole; a longer one is cut and ends in `…`. */
    private const val MAX_KEY_SHOWN = 128

    private const val BOM = '\uFEFF'

    /** The library's words for its document limit: the only limit with its own problem. Pinned by the tests. */
    private val DOCUMENT_LIMIT = Regex("^more than [0-9]+ documents$")

    sealed interface Decoded {
        class Stream(val documents: List<YamlDocument>, val lines: TextLines) : Decoded {
            override fun toString(): String = "Stream(${documents.size} documents)"
        }

        class Refused(val problem: ManifestProblem) : Decoded {
            override fun toString(): String = "Refused(${problem.kind})"
        }
    }

    /**
     * [text] read as one stream, or the one problem of the whole text that leaves nothing to read. One byte order mark
     * at the start, which an editor on another system may write and kubectl skips, is no part of the text: the stream's
     * [Decoded.Stream.lines] are the text without it, and so is every text a cut of it gives.
     */
    fun decode(raw: String): Decoded {
        val text = withoutBom(raw)
        // Bounded before the reader sees a character: first by length, which is never more than the bytes, then by bytes.
        if (text.length > MAX_TEXT_BYTES || utf8Size(text, MAX_TEXT_BYTES) > MAX_TEXT_BYTES) {
            return Decoded.Refused(ManifestProblem(ManifestProblem.Kind.TOO_LARGE))
        }
        // The reader would read a lone surrogate as U+FFFD: the body would differ from the text the user sees.
        loneSurrogate(text)?.let { (line, column) -> return Decoded.Refused(ManifestProblem(ManifestProblem.Kind.SYNTAX, line, column)) }
        val documents = try {
            KubeYaml.decodeAllWithPositions(text, LIMITS)
        } catch (error: YamlDecodeException) {
            val kind = when (error.kind) {
                YamlDecodeException.Kind.DUPLICATE_KEY -> ManifestProblem.Kind.DUPLICATE_KEY
                YamlDecodeException.Kind.LIMIT ->
                    if (DOCUMENT_LIMIT.matches(error.reason)) ManifestProblem.Kind.TOO_MANY_DOCUMENTS else ManifestProblem.Kind.TOO_COMPLEX
                else -> ManifestProblem.Kind.SYNTAX
            }
            return Decoded.Refused(ManifestProblem(kind, error.line.takeIf { it > 0 }, error.column.takeIf { it > 0 }))
        }
        // Counted with an early stop, so a few bytes of aliases cost no more than the bound to find out.
        var expanded = 0
        for (document in documents) {
            expanded += ManifestChecks.bodySize(document.element, limit = MAX_EXPANDED_BYTES - expanded)
            if (expanded > MAX_EXPANDED_BYTES) return Decoded.Refused(ManifestProblem(ManifestProblem.Kind.TOO_COMPLEX))
        }
        return Decoded.Stream(documents, TextLines(text))
    }

    /** [text] without one byte order mark at its start. */
    fun withoutBom(text: String): String = if (text.startsWith(BOM)) text.substring(1) else text

    /**
     * The objects of [stream] in the order of the text: every document that holds anything, and each item of a `v1`
     * `List` in its place (design 3.2). Empty documents and documents of comments only are dropped without a notice.
     */
    fun objects(stream: Decoded.Stream): List<ManifestObject> {
        val lines = stream.lines
        val separators = lines.separators()
        val result = mutableListOf<ManifestObject>()
        stream.documents.forEachIndexed { index, document ->
            val element = document.element
            if (element == JsonNull) return@forEachIndexed
            val start = document.positions[""]?.line ?: 1
            val end = lines.trimmedEnd(start, (separators.firstOrNull { it > start }?.minus(1)) ?: lines.count)
            val list = (element as? JsonObject)?.takeIf { isList(it) }
            val items = list?.get("items") as? JsonArray
            if (list == null || items == null) {
                result += ManifestObject(index, "", element, document.positions, start..end)
                return@forEachIndexed
            }
            // kubectl writes `kind: List` and `metadata` after the items: the last item ends before the List's next key.
            val keys = list.keys.toList()
            val itemsEnd = if (keys.indexOf("items") == keys.lastIndex) {
                end
            } else {
                val column = document.positions[""]?.column ?: 1
                val last = document.positions["/items/${items.lastIndex}"]?.line ?: start
                ((last + 1)..end).firstOrNull { lines.isKeyAt(it, column) }?.minus(1) ?: end
            }
            items.forEachIndexed { at, item ->
                val from = document.positions["/items/$at"]?.line ?: start
                val next = if (at + 1 < items.size) document.positions["/items/${at + 1}"]?.line?.minus(1) else null
                val to = lines.trimmedEnd(from, maxOf(from, next ?: itemsEnd))
                result += ManifestObject(index, "/items/$at", item, document.positions, from..to, inList = true)
            }
        }
        return result
    }

    /** A `kind: List` of `apiVersion: v1`, which kubectl opens into its items; a list in it is refused (design 3.2). */
    fun isList(obj: JsonObject): Boolean = text(obj["apiVersion"]) == "v1" && text(obj["kind"]) == "List"

    fun text(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The line and column (in characters, a pair of surrogates one) of the first lone surrogate of [text], or null. */
    private fun loneSurrogate(text: String): Pair<Int, Int>? {
        var line = 1
        var column = 1
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> i++
                c.isSurrogate() -> return line to column
                c == '\n' || (c == '\r' && text.getOrNull(i + 1) != '\n') -> {
                    line++
                    column = 0
                }
            }
            column++
            i++
        }
        return null
    }

    /** The UTF-8 size of [text], counted until it passes [stop]. A lone surrogate counts as the three bytes of U+FFFD. */
    fun utf8Size(text: String, stop: Int = Int.MAX_VALUE): Int {
        var size = 0
        var i = 0
        while (i < text.length && size <= stop) {
            val c = text[i]
            size += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                    i++
                    4
                }
                else -> 3
            }
            i++
        }
        return size
    }

    /** RFC 6901 pointer of [path] below [prefix], the key of `YamlDocument.positions`. */
    fun pointer(prefix: String, path: ObjectPath): String = prefix + EditTexts.pointer(path)

    /** The position of the value at [path] of [obj], or of the nearest value that is there (a name that is missing). */
    fun position(obj: ManifestObject, path: ObjectPath): YamlPosition? =
        generateSequence(path) { it.parent }.firstNotNullOfOrNull { obj.positions[pointer(obj.prefix, it)] }

    fun problem(kind: ManifestProblem.Kind, obj: ManifestObject, path: ObjectPath? = null, document: Int? = null): ManifestProblem {
        // A key that holds a masked value's marker is named by the mapping it stands in: the marker is never repeated.
        val shown = path?.let { full ->
            val marked = full.steps.indexOfFirst { it is ObjectPath.Step.Key && EditTexts.MARKER in it.name }
            if (marked < 0) full else ObjectPath(full.steps.subList(0, marked))
        }
        val at = position(obj, shown ?: ObjectPath.ROOT)
        return ManifestProblem(kind, at?.line, at?.column, shown?.takeUnless { it.isRoot }?.let(::pathText), document)
    }

    /**
     * [path] as a problem names it: the keys of the text, with every code point a screen could misread ([misread]) written
     * as `\uXXXX`, both halves of one outside the basic plane, and a key longer than [MAX_KEY_SHOWN] code points cut.
     * Still text of the manifest: a screen shows it as untrusted text.
     */
    fun pathText(path: ObjectPath): String = ObjectPath(
        path.steps.map { step -> if (step is ObjectPath.Step.Key) ObjectPath.Step.Key(shownKey(step.name)) else step },
    ).text

    private fun shownKey(name: String): String = buildString {
        var i = 0
        var shown = 0
        while (i < name.length && shown < MAX_KEY_SHOWN) {
            val c = name[i]
            val pair = c.isHighSurrogate() && i + 1 < name.length && name[i + 1].isLowSurrogate()
            val units = if (pair) name.substring(i, i + 2) else c.toString()
            val codePoint = if (pair) 0x10000 + ((c.code - 0xD800) shl 10) + (name[i + 1].code - 0xDC00) else c.code
            if (misread(codePoint)) {
                units.forEach { unit -> append("\\u").append(unit.code.toString(16).uppercase().padStart(4, '0')) }
            } else {
                append(units)
            }
            shown++
            i += units.length
        }
        if (i < name.length) append('…')
    }

    /**
     * Whether a screen could misread [codePoint] in a key (review L1, A2 re-review): in the basic plane by its category,
     * controls, a lone surrogate, format characters (bidi and zero-width marks), line and paragraph separators, combining
     * and enclosing marks (which draw over their neighbours; the variation selectors are among them), spaces other than
     * the ASCII one, private use and unassigned code points, and the [BLANKS], which draw nothing whatever their category.
     * Outside it the standard library knows no categories, so only the ranges of the emoji and the CJK ideographs stay, and
     * every other code point is escaped whatever its category: the tag characters U+E0001 to U+E007F, the supplementary
     * variation selectors, format characters and combining marks among them. Escaping more than needed hides nothing a
     * person needs. The kept ranges are whole blocks, so a code point in one that is not assigned yet stays too (a screen
     * draws a box for it), and so do the regional indicators, of which two draw one flag.
     */
    private fun misread(codePoint: Int): Boolean {
        if (codePoint > Char.MAX_VALUE.code) return SHOWN_OUTSIDE_THE_BASIC_PLANE.none { codePoint in it }
        val c = codePoint.toChar()
        return c.category in MISREAD_CATEGORIES || (c.category == CharCategory.SPACE_SEPARATOR && c != ' ') || codePoint in BLANKS
    }

    private val MISREAD_CATEGORIES = setOf(
        CharCategory.CONTROL,
        CharCategory.SURROGATE,
        CharCategory.FORMAT,
        CharCategory.LINE_SEPARATOR,
        CharCategory.PARAGRAPH_SEPARATOR,
        CharCategory.NON_SPACING_MARK,
        CharCategory.ENCLOSING_MARK,
        CharCategory.PRIVATE_USE,
        CharCategory.UNASSIGNED,
    )

    /**
     * Letters and a symbol that draw nothing: the Hangul choseong and jungseong fillers, the Hangul filler and its halfwidth
     * form, and the Braille pattern without a dot.
     */
    private val BLANKS = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)

    /**
     * The blocks of emoji and pictographs (regional indicators included), and the CJK ideographs of planes 2 and 3
     * (extensions B to H, compatibility), each with its gaps.
     */
    private val SHOWN_OUTSIDE_THE_BASIC_PLANE = listOf(0x1F000..0x1FAFF, 0x20000..0x323AF)

    /** The value at [path] of [root] (keys and positions only), or null. */
    fun at(root: JsonElement, path: ObjectPath): JsonElement? = EditTexts.at(root, path)
}

/**
 * One object of a manifest: [element] is the document [stream] of the text, or the item at [prefix] (`/items/3`) of a
 * `kind: List` in it. [positions] are the whole document's, so a value's pointer is [prefix] and its own path.
 */
internal class ManifestObject(
    val stream: Int,
    val prefix: String,
    val element: JsonElement,
    val positions: Map<String, YamlPosition>,
    val lines: IntRange,
    val inList: Boolean = false,
) {
    override fun toString(): String = "ManifestObject(#$stream$prefix, lines $lines)"
}

/**
 * The lines of a text, from 1, as the YAML reader counts them: a line ends at `\n`, `\r\n` or a lone `\r`. Each keeps
 * its end of line, so lines can be taken out of the text and the rest stays as the user wrote it.
 */
internal class TextLines(val text: String) {
    private val starts: IntArray
    private val ends: IntArray

    init {
        val s = ArrayList<Int>()
        val e = ArrayList<Int>()
        var start = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') {
                s += start
                e += i
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                start = i + 1
            }
            i++
        }
        if (start < text.length || s.isEmpty()) {
            s += start
            e += text.length
        }
        starts = s.toIntArray()
        ends = e.toIntArray()
    }

    val count: Int get() = starts.size

    /** Where line [line] starts in [text]. */
    fun start(line: Int): Int = starts[line - 1]

    /** Where line [line] ends in [text], before its end of line. */
    fun end(line: Int): Int = ends[line - 1]

    /**
     * Where [column] of [line] stands in [text], the column counted in code points as the YAML reader counts it (a pair of
     * surrogates one), or null when the line is shorter.
     */
    fun offset(line: Int, column: Int): Int? {
        if (line < 1 || line > count || column < 1) return null
        var i = starts[line - 1]
        var left = column - 1
        while (left > 0) {
            if (i >= ends[line - 1]) return null
            i += if (text[i].isHighSurrogate() && i + 1 < ends[line - 1] && text[i + 1].isLowSurrogate()) 2 else 1
            left--
        }
        return i.takeIf { it <= ends[line - 1] }
    }

    /** The line [offset] of [text] stands on, from 1: the last line that starts at or before it. */
    fun lineOf(offset: Int): Int {
        var low = 0
        var high = starts.size - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (starts[mid] <= offset) low = mid else high = mid - 1
        }
        return low + 1
    }

    /** The column of [offset] on its line, from 1, counted in code points as [offset] (the reverse) counts it. */
    fun columnOf(offset: Int): Int {
        var i = starts[lineOf(offset) - 1]
        var column = 1
        while (i < offset) {
            i += if (text[i].isHighSurrogate() && i + 1 < offset && text[i + 1].isLowSurrogate()) 2 else 1
            column++
        }
        return column
    }

    /** Line [line] without its end of line. */
    fun content(line: Int): String = text.substring(starts[line - 1], ends[line - 1])

    /** Line [line] with its end of line. */
    fun whole(line: Int): String = text.substring(starts[line - 1], if (line < count) starts[line] else text.length)

    fun isBlank(line: Int): Boolean = content(line).isBlank()

    /** A line of a comment only, whose `#` stands at or left of [column] (from 1). */
    fun isCommentAt(line: Int, column: Int): Boolean {
        val content = content(line)
        val first = content.indexOfFirst { it != ' ' && it != '\t' }
        return first >= 0 && content[first] == '#' && first + 1 <= column
    }

    /**
     * Whether line [line] starts a key of the mapping at [column]: spaces before it, and there neither a `-` of a list
     * nor a comment. A cut that takes such a line by mistake is caught when the text is read again.
     */
    fun isKeyAt(line: Int, column: Int): Boolean {
        val content = content(line)
        if (content.length < column || content.substring(0, column - 1).any { it != ' ' }) return false
        val c = content[column - 1]
        return c != ' ' && c != '\t' && c != '-' && c != '#'
    }

    /** The lines that start or end a document: `---` or `...` at the start of the line. */
    fun separators(): List<Int> = (1..count).filter { line ->
        val content = content(line)
        (content.startsWith("---") || content.startsWith("...")) && (content.length == 3 || content[3] == ' ' || content[3] == '\t')
    }

    /** [end], moved back over blank lines and comments at the start of the line, never before [start]. */
    fun trimmedEnd(start: Int, end: Int): Int {
        var last = minOf(end, count)
        while (last > start && (isBlank(last) || isCommentAt(last, 1))) last--
        return maxOf(start, last)
    }

    /** The text without the lines in [lines]. */
    fun without(lines: Set<Int>): String = buildString(text.length) {
        for (line in 1..count) if (line !in lines) append(whole(line))
    }

    override fun toString(): String = "TextLines($count lines)"
}
