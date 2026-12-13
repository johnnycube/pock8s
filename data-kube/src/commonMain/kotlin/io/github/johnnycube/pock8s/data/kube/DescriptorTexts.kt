package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.kubekmp.yaml.YamlDecodeException
import io.github.johnnycube.kubekmp.yaml.YamlLimits
import io.github.johnnycube.kubekmp.yaml.YamlPosition
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * Descriptor YAML into the domain's trees (0.5 design, section 2): kube-kmp's reader with [YamlLimits.Descriptor] (256 KiB,
 * depth 64, at most 10,000 values made by aliases, 100 documents), the position of every value, and nothing of the text in
 * a problem: the library's reasons are fixed words, and this adds only lines and counts. App-scoped and pure.
 *
 * The descriptor engine applies its own, smaller limits to each document (64 KiB of JSON once read, depth 16).
 */
class KubeDescriptorTexts : DescriptorTexts {
    override fun read(text: String): DescriptorTextReading {
        val body = ManifestTexts.withoutBom(text)
        if (body.length > LIMITS.maxInputChars || ManifestTexts.utf8Size(body, MAX_BYTES) > MAX_BYTES) {
            return refused(DescriptorProblem.Code.TEXT_TOO_LARGE, args = listOf("${MAX_BYTES / 1024}"))
        }
        loneSurrogateLine(body)?.let { return refused(DescriptorProblem.Code.TEXT_INVALID_CHARACTER, it) }
        val documents = try {
            KubeYaml.decodeAllWithPositions(body, LIMITS)
        } catch (error: YamlDecodeException) {
            return refused(code(error), error.line.takeIf { it > 0 })
        }
        val lines = body.lines()
        val trees = mutableListOf<DescriptorTree>()
        for (document in documents) {
            val element = document.element
            // An empty document, or one of comments only, holds nothing to load.
            if (element == JsonNull) continue
            val start = document.positions[""]?.line
            if (element !is JsonObject) return refused(DescriptorProblem.Code.DOCUMENT_NOT_MAPPING, start)
            trees += DescriptorTree(Objects.fields(element), entryLines(element, document.positions, lines))
        }
        return DescriptorTextReading.Read(trees)
    }

    private fun refused(code: DescriptorProblem.Code, line: Int? = null, args: List<String> = emptyList()) =
        DescriptorTextReading.Refused(DescriptorProblem(code, line = line, args = args))

    /** The library's kind of problem as a code; its reason is English prose and stays out (A1 review, M4). */
    private fun code(error: YamlDecodeException): DescriptorProblem.Code = when (error.kind) {
        YamlDecodeException.Kind.Syntax -> DescriptorProblem.Code.YAML_SYNTAX
        YamlDecodeException.Kind.Limit -> DescriptorProblem.Code.YAML_LIMIT
        YamlDecodeException.Kind.DuplicateKey -> DescriptorProblem.Code.YAML_DUPLICATE_KEY
        YamlDecodeException.Kind.Unsupported -> DescriptorProblem.Code.YAML_UNSUPPORTED
        YamlDecodeException.Kind.InvalidValue -> DescriptorProblem.Code.YAML_INVALID_VALUE
    }

    internal companion object {
        val LIMITS: YamlLimits = YamlLimits.Descriptor

        /** 256 KiB of UTF-8, the descriptor's limit in the spec; the library counts characters. */
        const val MAX_BYTES: Int = 256 * 1024

        /** How far above a block value its key may stand, past blank and comment lines. */
        private const val MAX_KEY_SEARCH = 64

        /**
         * The line of each value's entry by JSON pointer. The library gives where each value starts; for an entry of a
         * mapping whose value is a block mapping or list below its key, that is the line after the key, so the key's own
         * line is taken: the nearest line above that is not blank or a comment, when it holds the key followed by `:`.
         * A value that came from a merge key has no position, and no line.
         */
        fun entryLines(root: JsonObject, positions: Map<String, YamlPosition>, text: List<String>): Map<String, Int> {
            val lines = Lines(text)
            val result = HashMap<String, Int>(positions.size)
            positions.forEach { (pointer, position) -> result[pointer] = position.line }
            fun walk(element: JsonElement, pointer: String) {
                when (element) {
                    is JsonObject -> element.forEach { (key, value) ->
                        val child = "$pointer/${key.replace("~", "~0").replace("/", "~1")}"
                        val position = positions[child]
                        if (position != null && (value is JsonObject || value is JsonArray)) {
                            keyLine(lines, key, position)?.let { result[child] = it }
                        }
                        walk(value, child)
                    }
                    is JsonArray -> element.forEachIndexed { index, value -> walk(value, "$pointer/$index") }
                    else -> Unit
                }
            }
            walk(root, "")
            return result
        }

        /**
         * The line [key]'s entry starts on, for a value at [position]. Linear in what it reads: no line is copied, and a
         * column is turned into an index of the line once per line (the library counts code points, a String UTF-16
         * units), so a flow mapping of many entries on one line costs no more per entry than one on many lines.
         */
        private fun keyLine(lines: Lines, key: String, position: YamlPosition): Int? {
            val valueLine = lines.text(position.line) ?: return null
            // A flow value on its key's line: `match: { group: a }`.
            var end = lines.index(position.line, position.column)
            while (end > 0 && valueLine[end - 1].isWhitespace()) end--
            if (end > 0 && valueLine[end - 1] == ':') {
                end--
                while (end > 0 && valueLine[end - 1].isWhitespace()) end--
                if (spellings(key).any { endsWithAt(valueLine, end, it) }) return position.line
            }
            var line = position.line - 1
            while (line >= 1 && position.line - line <= MAX_KEY_SEARCH) {
                val text = lines.text(line).orEmpty()
                val first = text.indexOfFirst { !it.isWhitespace() }
                if (first >= 0 && text[first] != '#') return if (opensBlock(text, first, key)) line else null
                line--
            }
            return null
        }

        /** `key:`, `- key:` or a quoted key, then nothing, a comment, an anchor or a tag: the line a block value hangs from. */
        private fun opensBlock(text: String, from: Int, key: String): Boolean {
            var at = from
            while (at < text.length && text[at] == '-' && (at + 1 == text.length || text[at + 1].isWhitespace())) {
                at++
                while (at < text.length && text[at].isWhitespace()) at++
            }
            val spelling = spellings(key).firstOrNull { text.startsWith(it, at) } ?: return false
            at += spelling.length
            while (at < text.length && text[at].isWhitespace()) at++
            if (at == text.length || text[at] != ':') return false
            at++
            while (at < text.length && text[at].isWhitespace()) at++
            return at == text.length || text[at] == '#' || text[at] == '&' || text[at] == '!'
        }

        private fun spellings(key: String) = listOf(key, "\"$key\"", "'$key'")

        private fun endsWithAt(text: String, end: Int, suffix: String): Boolean =
            end >= suffix.length && text.regionMatches(end - suffix.length, suffix, 0, suffix.length)

        /**
         * The text's lines, and for each line that holds a character outside the basic plane the UTF-16 index of every
         * code point, built once when first asked.
         */
        private class Lines(private val lines: List<String>) {
            private val offsets = HashMap<Int, IntArray>()

            fun text(line: Int): String? = lines.getOrNull(line - 1)

            /** The UTF-16 index of 1-based code point [column] on [line], at most the line's length. */
            fun index(line: Int, column: Int): Int {
                val text = text(line) ?: return 0
                val wanted = (column - 1).coerceAtLeast(0)
                val table = offsets.getOrPut(line) { codePointStarts(text) }
                return if (table.isEmpty()) wanted.coerceAtMost(text.length) else table.getOrElse(wanted) { text.length }
            }

            /** Empty for a line of the basic plane only, where a code point is one UTF-16 unit. */
            private fun codePointStarts(text: String): IntArray {
                if (text.none { it.isSurrogate() }) return IntArray(0)
                val starts = ArrayList<Int>(text.length)
                var index = 0
                while (index < text.length) {
                    starts += index
                    index += if (text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
                }
                return starts.toIntArray()
            }
        }

        private fun loneSurrogateLine(text: String): Int? {
            var line = 1
            var index = 0
            while (index < text.length) {
                val char = text[index]
                when {
                    char.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate() -> index++
                    char.isSurrogate() -> return line
                    char == '\n' || (char == '\r' && text.getOrNull(index + 1) != '\n') -> line++
                }
                index++
            }
            return null
        }
    }
}
