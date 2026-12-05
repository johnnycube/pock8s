package io.github.johnnycube.pock8s.descriptors

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class JsonPathException(message: String) : IllegalArgumentException(message)

/**
 * The subset of JSONPath that kubectl supports for `-o jsonpath` and printer columns:
 *
 *     .spec.replicas                               child fields
 *     .status.conditions[0]                        index, negative counts from the end
 *     .spec.containers[*].image                    wildcard
 *     .status.conditions[?(@.type=="Ready")].status   filter with == or !=
 *     .metadata.annotations['a.b/c']               quoted key
 *     .metadata.annotations.a\.b/c                 escaped dot
 *
 * A leading `$` and surrounding braces are accepted. There is no recursive descent and no
 * scripting. Descriptors are data, never code.
 */
class JsonPath private constructor(val expression: String, private val steps: List<Step>) {
    private sealed interface Step {
        data class Key(val name: String) : Step
        data class Index(val index: Int) : Step
        data object Wildcard : Step
        data class Filter(val path: JsonPath, val operator: String?, val value: String?) : Step
    }

    /** All values the path selects, in document order. Missing fields select nothing. */
    internal fun evaluate(root: JsonElement): List<JsonElement> {
        var current = listOf(root)
        for (step in steps) {
            if (current.isEmpty()) return current
            current = current.flatMap { apply(step, it) }
        }
        return current
    }

    internal fun first(root: JsonElement): JsonElement? = evaluate(root).firstOrNull()

    /** The first selected value as text, or null when nothing or a non-primitive was selected. */
    internal fun firstText(root: JsonElement): String? {
        val value = first(root)
        return if (value is JsonPrimitive && value !is JsonNull) value.content else null
    }

    private fun apply(step: Step, element: JsonElement): List<JsonElement> = when (step) {
        is Step.Key -> (element as? JsonObject)?.get(step.name)?.let { listOf(it) } ?: emptyList()
        is Step.Index -> (element as? JsonArray)?.let { array ->
            val index = if (step.index < 0) array.size + step.index else step.index
            array.getOrNull(index)?.let { listOf(it) }
        } ?: emptyList()
        Step.Wildcard -> when (element) {
            is JsonArray -> element.toList()
            is JsonObject -> element.values.toList()
            else -> emptyList()
        }
        is Step.Filter -> (element as? JsonArray)?.filter { matches(step, it) } ?: emptyList()
    }

    private fun matches(filter: Step.Filter, element: JsonElement): Boolean {
        val actual = filter.path.firstText(element)
        return when (filter.operator) {
            null -> filter.path.first(element) != null
            "==" -> actual == filter.value
            else -> actual != filter.value
        }
    }

    override fun equals(other: Any?): Boolean = other is JsonPath && other.expression == expression

    override fun hashCode(): Int = expression.hashCode()

    override fun toString(): String = expression

    companion object {
        fun parse(expression: String): JsonPath {
            var text = expression.trim()
            if (text.startsWith("{") && text.endsWith("}")) text = text.substring(1, text.length - 1).trim()
            if (text.startsWith("$")) text = text.substring(1)
            if (text.isEmpty()) throw JsonPathException("Empty path")
            return JsonPath(expression.trim(), parseSteps(text, expression))
        }

        private fun parseSteps(text: String, original: String): List<Step> {
            val steps = mutableListOf<Step>()
            var position = 0
            // A path may start with a bare key, as in `metadata.name`.
            if (text[0] != '.' && text[0] != '[') position = readKey(text, 0, steps, original)
            while (position < text.length) {
                position = when (text[position]) {
                    '.' -> {
                        if (position + 1 >= text.length || text[position + 1] == '.') {
                            throw JsonPathException("Recursive descent and empty keys are not supported: $original")
                        }
                        if (text[position + 1] == '[') position + 1 else readKey(text, position + 1, steps, original)
                    }
                    '[' -> readBracket(text, position, steps, original)
                    else -> throw JsonPathException("Unexpected '${text[position]}' at $position in $original")
                }
            }
            return steps
        }

        private fun readKey(text: String, start: Int, steps: MutableList<Step>, original: String): Int {
            val key = StringBuilder()
            var position = start
            while (position < text.length) {
                val char = text[position]
                if (char == '\\' && position + 1 < text.length) {
                    key.append(text[position + 1])
                    position += 2
                    continue
                }
                if (char == '.' || char == '[') break
                key.append(char)
                position++
            }
            if (key.isEmpty()) throw JsonPathException("Empty key in $original")
            steps += if (key.toString() == "*") Step.Wildcard else Step.Key(key.toString())
            return position
        }

        private fun readBracket(text: String, start: Int, steps: MutableList<Step>, original: String): Int {
            val end = closingBracket(text, start) ?: throw JsonPathException("Missing ] in $original")
            val body = text.substring(start + 1, end).trim()
            steps += when {
                body == "*" -> Step.Wildcard
                body.startsWith("?(") && body.endsWith(")") -> parseFilter(body.substring(2, body.length - 1), original)
                body.length >= 2 && (body[0] == '\'' || body[0] == '"') && body.last() == body[0] ->
                    Step.Key(body.substring(1, body.length - 1))
                body.toIntOrNull() != null -> Step.Index(body.toInt())
                else -> throw JsonPathException("Unsupported selector [$body] in $original")
            }
            return end + 1
        }

        private fun closingBracket(text: String, start: Int): Int? {
            var quote: Char? = null
            var depth = 0
            for (position in start until text.length) {
                val char = text[position]
                when {
                    quote != null -> if (char == quote) quote = null
                    char == '\'' || char == '"' -> quote = char
                    char == '[' -> depth++
                    char == ']' -> {
                        depth--
                        if (depth == 0) return position
                    }
                }
            }
            return null
        }

        private fun parseFilter(body: String, original: String): Step.Filter {
            val operatorIndex = Regex("==|!=").find(body)
            val left = (if (operatorIndex == null) body else body.substring(0, operatorIndex.range.first)).trim()
            if (!left.startsWith("@")) throw JsonPathException("A filter must start with @ in $original")
            val relative = left.substring(1)
            if (relative.isEmpty()) throw JsonPathException("A filter needs a field after @ in $original")
            val path = JsonPath(left, parseSteps(relative, original))
            if (operatorIndex == null) return Step.Filter(path, null, null)
            var value = body.substring(operatorIndex.range.last + 1).trim()
            if (value.length >= 2 && (value[0] == '"' || value[0] == '\'') && value.last() == value[0]) {
                value = value.substring(1, value.length - 1)
            }
            return Step.Filter(path, operatorIndex.value, value)
        }
    }
}
