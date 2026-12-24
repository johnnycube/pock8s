package io.github.johnnycube.pock8s.data.db

/**
 * Measures a JSON text before it is parsed, as data-helm and data-observability do: how deep its objects and arrays nest
 * and how many values it holds. One pass over the characters with a counter, no tree and no recursion, so a text built to
 * exhaust the parser's stack or memory is refused before the parser sees it. It does not check the syntax; the parser does.
 */
internal object JsonShape {
    /** Whether [text] nests at most [maxDepth] deep and holds at most [maxElements] values. */
    fun within(text: String, maxDepth: Int, maxElements: Int): Boolean {
        var depth = 0
        var elements = 0
        var inString = false
        var escaped = false
        var inLiteral = false
        for (char in text) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            val literal = char.isLetterOrDigit() || char == '-' || char == '+' || char == '.'
            if (literal && !inLiteral) elements++
            inLiteral = literal
            when (char) {
                '"' -> {
                    inString = true
                    elements++
                }
                '{', '[' -> {
                    elements++
                    if (++depth > maxDepth) return false
                }
                '}', ']' -> depth--
            }
            if (elements > maxElements) return false
        }
        return true
    }
}
