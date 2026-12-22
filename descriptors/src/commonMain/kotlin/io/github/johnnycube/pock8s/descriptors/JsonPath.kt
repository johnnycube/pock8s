package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A path the subset does not take, as a problem code. It never repeats the path: the field and the line say where it is. */
class JsonPathException internal constructor(internal val why: Why) : IllegalArgumentException(why.toString()) {
    internal constructor(code: Code, vararg args: String) : this(Why(code, args.toList()))
}

/**
 * The node visits one row may cost a descriptor, all its paths together (0.5 design, section 3). A real pack visits under
 * 200; a path that needs more ([OverBudget]) leaves the row's values empty instead of taking the phone's time.
 */
internal class VisitBudget(private var left: Int = DescriptorLimits.MAX_VISITS_PER_ROW) {
    fun visit() {
        if (left == 0) throw OverBudget()
        left--
    }

    val used: Int get() = DescriptorLimits.MAX_VISITS_PER_ROW - left
}

internal class OverBudget : RuntimeException("over the visit budget")

/**
 * The subset of JSONPath that kubectl supports for `-o jsonpath` and printer columns:
 *
 *     .spec.replicas                               child fields
 *     .status.conditions[0]                        index, negative counts from the end
 *     .spec.containers[*].image                    wildcard
 *     .status.conditions[?(@.type=="Ready")].status   filter with == or !=, or a field that exists
 *     .metadata.annotations['a.b/c']               quoted key (kubectl's -o jsonpath reads it as empty)
 *     .metadata.annotations.a\.b/c                 escaped dot, which kubectl reads too: the packs use this form
 *
 * A leading `$` and surrounding braces are accepted. There is no recursive descent, no regex and no scripting:
 * descriptors are data, never code. A path holds at most [DescriptorLimits.MAX_WILDCARDS] wildcards and no filter inside a
 * filter, and every evaluation counts its node visits against a [VisitBudget]; [first] stops at the first value.
 */
class JsonPath private constructor(val expression: String, private val steps: List<Step>) {
    private sealed interface Step {
        data class Key(val name: String) : Step
        data class Index(val index: Int) : Step
        data object Wildcard : Step
        data class Filter(val path: JsonPath, val operator: String?, val value: String?) : Step
    }

    /** The keys the path starts with, before its first index, wildcard or filter: the subtree a list row must keep. */
    internal val leadingKeys: List<String> get() = steps.takeWhile { it is Step.Key }.map { (it as Step.Key).name }

    /** All values the path selects, in document order. Missing fields select nothing. */
    internal fun evaluate(root: JsonElement, budget: VisitBudget = VisitBudget()): List<JsonElement> {
        val found = mutableListOf<JsonElement>()
        walk(root, 0, budget) {
            found += it
            false
        }
        return found
    }

    /** The first value the path selects; the walk stops there. */
    internal fun first(root: JsonElement, budget: VisitBudget = VisitBudget()): JsonElement? {
        var found: JsonElement? = null
        walk(root, 0, budget) {
            found = it
            true
        }
        return found
    }

    /** The first selected value as text, or null when nothing or a non-primitive was selected. */
    internal fun firstText(root: JsonElement, budget: VisitBudget = VisitBudget()): String? {
        val value = first(root, budget)
        return if (value is JsonPrimitive && value !is JsonNull) value.content else null
    }

    /** Depth first, in document order. [sink] returns true to stop; so does this. Depth is bounded by the steps. */
    private fun walk(element: JsonElement, index: Int, budget: VisitBudget, sink: (JsonElement) -> Boolean): Boolean {
        budget.visit()
        if (index == steps.size) return sink(element)
        when (val step = steps[index]) {
            is Step.Key -> (element as? JsonObject)?.get(step.name)?.let { return walk(it, index + 1, budget, sink) }
            is Step.Index -> (element as? JsonArray)?.let { array ->
                val at = if (step.index < 0) array.size + step.index else step.index
                array.getOrNull(at)?.let { return walk(it, index + 1, budget, sink) }
            }
            Step.Wildcard -> {
                val children = when (element) {
                    is JsonArray -> element
                    is JsonObject -> element.values
                    else -> emptyList()
                }
                for (child in children) if (walk(child, index + 1, budget, sink)) return true
            }
            is Step.Filter -> (element as? JsonArray)?.forEach { item ->
                if (matches(step, item, budget) && walk(item, index + 1, budget, sink)) return true
            }
        }
        return false
    }

    private fun matches(filter: Step.Filter, element: JsonElement, budget: VisitBudget): Boolean {
        val found = filter.path.first(element, budget)
        val actual = if (found is JsonPrimitive && found !is JsonNull) found.content else null
        return when (filter.operator) {
            null -> found != null
            EQUALS -> actual == filter.value
            else -> actual != filter.value
        }
    }

    override fun equals(other: Any?): Boolean = other is JsonPath && other.expression == expression

    override fun hashCode(): Int = expression.hashCode()

    override fun toString(): String = expression

    companion object {
        private const val EQUALS = "=="

        fun parse(expression: String): JsonPath {
            var text = expression.trim()
            if (text.startsWith("{") && text.endsWith("}")) text = text.substring(1, text.length - 1).trim()
            if (text.startsWith("$")) text = text.substring(1)
            if (text.isEmpty()) throw JsonPathException(Code.PATH_EMPTY)
            val steps = parseSteps(text, inFilter = false)
            val wildcards = countWildcards(steps)
            if (wildcards > DescriptorLimits.MAX_WILDCARDS) {
                throw JsonPathException(Code.PATH_WILDCARDS, "$wildcards", "${DescriptorLimits.MAX_WILDCARDS}")
            }
            return JsonPath(expression.trim(), steps)
        }

        private fun countWildcards(steps: List<Step>): Int = steps.sumOf { step ->
            when (step) {
                Step.Wildcard -> 1
                is Step.Filter -> countWildcards(step.path.steps)
                else -> 0
            }
        }

        private fun parseSteps(text: String, inFilter: Boolean): List<Step> {
            val steps = mutableListOf<Step>()
            var position = 0
            // A path may start with a bare key, as in `metadata.name`.
            if (text[0] != '.' && text[0] != '[') position = readKey(text, 0, steps)
            while (position < text.length) {
                position = when (text[position]) {
                    '.' -> {
                        if (position + 1 >= text.length || text[position + 1] == '.') {
                            throw JsonPathException(Code.PATH_DESCENT)
                        }
                        if (text[position + 1] == '[') position + 1 else readKey(text, position + 1, steps)
                    }
                    '[' -> readBracket(text, position, steps, inFilter)
                    else -> throw JsonPathException(Code.PATH_UNEXPECTED, shown(text[position]), "${position + 1}")
                }
            }
            return steps
        }

        private fun shown(char: Char): String = if (char.code in
            0x21..0x7E
        ) {
            "'$char'"
        } else {
            "U+" + char.code.toString(16).uppercase().padStart(4, '0')
        }

        private fun readKey(text: String, start: Int, steps: MutableList<Step>): Int {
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
            if (key.isEmpty()) throw JsonPathException(Code.PATH_EMPTY_KEY)
            steps += if (key.toString() == "*") Step.Wildcard else Step.Key(key.toString())
            return position
        }

        private fun readBracket(text: String, start: Int, steps: MutableList<Step>, inFilter: Boolean): Int {
            val end = closingBracket(text, start) ?: throw JsonPathException(Code.PATH_MISSING_BRACKET)
            val body = text.substring(start + 1, end).trim()
            steps += when {
                body == "*" -> Step.Wildcard
                body.startsWith("?(") && body.endsWith(")") -> {
                    if (inFilter) throw JsonPathException(Code.PATH_NESTED_FILTER)
                    parseFilter(body.substring(2, body.length - 1))
                }
                body.startsWith("?") -> throw JsonPathException(Code.PATH_FILTER_FORM)
                body.length >= 2 && (body[0] == '\'' || body[0] == '"') && body.last() == body[0] &&
                    body.indexOf(body[0], 1) == body.length - 1 ->
                    Step.Key(body.substring(1, body.length - 1))
                isInteger(body) -> Step.Index(body.toInt())
                else -> throw JsonPathException(Code.PATH_SELECTOR)
            }
            return end + 1
        }

        /** An optional minus and at most nine digits, so the index fits an Int. */
        private fun isInteger(text: String): Boolean {
            val digits = text.removePrefix("-")
            return digits.isNotEmpty() && digits.length <= 9 && digits.all { it in '0'..'9' }
        }

        /** The `]` that closes the `[` at [start], skipping quoted text and nested brackets. */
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

        /**
         * `@.field`, `@.field==value` or `@.field!=value`. The operator is the first `==` or `!=` outside quotes and
         * brackets, so a quoted value that holds one is read whole; the value is one quoted text or one bare word (a
         * number, `true`), and anything after it is refused.
         */
        private fun parseFilter(body: String): Step.Filter {
            val operatorAt = operatorIndex(body)
            val left = (if (operatorAt < 0) body else body.substring(0, operatorAt)).trim()
            if (!left.startsWith("@")) throw JsonPathException(Code.PATH_FILTER_AT)
            val relative = left.substring(1)
            if (relative.isEmpty()) throw JsonPathException(Code.PATH_FILTER_FIELD)
            val path = JsonPath(left, parseSteps(relative, inFilter = true))
            if (operatorAt < 0) return Step.Filter(path, null, null)
            val operator = body.substring(operatorAt, operatorAt + 2)
            val right = body.substring(operatorAt + 2).trim()
            return Step.Filter(path, operator, filterValue(right))
        }

        private fun operatorIndex(body: String): Int {
            var quote: Char? = null
            var depth = 0
            var position = 0
            while (position < body.length - 1) {
                val char = body[position]
                when {
                    quote != null -> if (char == quote) quote = null
                    char == '\'' || char == '"' -> quote = char
                    char == '[' -> depth++
                    char == ']' -> depth--
                    depth == 0 && (char == '=' || char == '!') && body[position + 1] == '=' -> return position
                }
                position++
            }
            return -1
        }

        private fun filterValue(text: String): String {
            if (text.isEmpty()) throw JsonPathException(Code.PATH_FILTER_NO_VALUE)
            val first = text[0]
            if (first == '"' || first == '\'') {
                val close = text.indexOf(first, 1)
                if (close != text.length - 1) throw JsonPathException(Code.PATH_FILTER_VALUE)
                return text.substring(1, close)
            }
            val bare = text.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' || it == '+' }
            if (!bare) throw JsonPathException(Code.PATH_FILTER_VALUE)
            return text
        }
    }
}
