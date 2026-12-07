package io.github.johnnycube.pock8s.domain.model

/** The operators of `kubectl -l`, spelled as the user typed them so the chip shows what was typed. */
enum class LabelOperator(val symbol: String) {
    EQUALS("="),
    DOUBLE_EQUALS("=="),
    NOT_EQUALS("!="),
    IN("in"),
    NOT_IN("notin"),
    EXISTS(""),
    DOES_NOT_EXIST("!"),
    GREATER_THAN(">"),
    LESS_THAN("<"),
}

/** One requirement of a selector: `app=web`, `env in (prod,staging)`, `!canary`. */
data class LabelRequirement(val key: String, val operator: LabelOperator, val values: List<String> = emptyList()) {
    /** As `kubectl` and the API server print it. */
    val text: String
        get() = when (operator) {
            LabelOperator.EXISTS -> key
            LabelOperator.DOES_NOT_EXIST -> "!$key"
            LabelOperator.IN, LabelOperator.NOT_IN -> "$key ${operator.symbol} (${values.joinToString(",")})"
            else -> "$key${operator.symbol}${values.single()}"
        }
}

/**
 * A label selector the user typed or tapped, checked against the grammar of `kubectl -l` (apimachinery `labels.Parse`)
 * and the label syntax, so a selector the server would refuse is refused here with the reason and never sent. The
 * server stays the authority: it gets [text] as `labelSelector` and decides what matches.
 *
 * Two selectors are equal when they print the same, so `app = web` and `app=web` are one filter on the back stack.
 * The requirements keep the order they were typed in.
 */
class LabelSelector private constructor(val requirements: List<LabelRequirement>) {
    /** The selector as the server gets it: requirements joined by commas. */
    val text: String = requirements.joinToString(",") { it.text }

    override fun equals(other: Any?): Boolean = other is LabelSelector && other.text == text

    override fun hashCode(): Int = text.hashCode()

    override fun toString(): String = text

    companion object {
        fun parse(input: String): LabelSelectorParse = try {
            LabelSelectorParse.Valid(LabelSelector(SelectorParser(input).parse()))
        } catch (refused: SelectorRefused) {
            LabelSelectorParse.Invalid(refused.problem)
        }

        /** For selectors known to be valid, such as constants and saved routes; anything else is a programming error. */
        fun of(text: String): LabelSelector = when (val parsed = parse(text)) {
            is LabelSelectorParse.Valid -> parsed.selector
            is LabelSelectorParse.Invalid -> throw IllegalArgumentException("Not a label selector: ${parsed.problem}")
        }

        /** `key=value` for a tapped label; null if the cluster sent a label the syntax does not allow. */
        fun equal(key: String, value: String): LabelSelector? {
            if (LabelSyntax.keyProblem(key) != null || LabelSyntax.valueProblem(value) != null) return null
            return LabelSelector(listOf(LabelRequirement(key, LabelOperator.EQUALS, listOf(value))))
        }
    }
}

sealed interface LabelSelectorParse {
    data class Valid(val selector: LabelSelector) : LabelSelectorParse

    data class Invalid(val problem: SelectorProblem) : LabelSelectorParse
}

/** What the parser expected where it found something else. */
enum class SelectorPart { KEY, OPERATOR, OPEN_PARENTHESIS, VALUE, VALUE_OR_CLOSE, COMMA }

enum class KeyProblem { NAME_EMPTY, NAME_TOO_LONG, NAME_CHARACTERS, PREFIX_EMPTY, PREFIX_TOO_LONG, PREFIX_CHARACTERS, SLASHES }

enum class ValueProblem { TOO_LONG, CHARACTERS }

/** Why a selector is refused. The texts are the UI's; the typed parts are passed along as typed, for `UntrustedText`. */
sealed interface SelectorProblem {
    /** `-l` without a selector. */
    data object Empty : SelectorProblem

    /** A second `-l` on one line: one selector per list, its requirements joined by commas. */
    data object MoreThanOne : SelectorProblem

    /** [found] is the token where [what] had to be; null at the end of the selector. */
    data class Expected(val what: SelectorPart, val found: String?) : SelectorProblem

    data class InvalidKey(val key: String, val reason: KeyProblem) : SelectorProblem

    data class InvalidValue(val value: String, val reason: ValueProblem) : SelectorProblem

    /** `>` and `<` compare integers. */
    data class NotAnInteger(val key: String, val value: String) : SelectorProblem
}

/** The label syntax of `IsQualifiedName` and `IsValidLabelValue` in apimachinery. */
internal object LabelSyntax {
    private const val MAX_NAME = 63
    private const val MAX_PREFIX = 253
    private val name = Regex("([A-Za-z0-9][-A-Za-z0-9_.]*)?[A-Za-z0-9]")
    private val subdomain = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?(\\.[a-z0-9]([-a-z0-9]*[a-z0-9])?)*")

    fun keyProblem(key: String): KeyProblem? {
        val parts = key.split('/')
        val local = when (parts.size) {
            1 -> parts[0]
            2 -> {
                val prefix = parts[0]
                when {
                    prefix.isEmpty() -> return KeyProblem.PREFIX_EMPTY
                    prefix.length > MAX_PREFIX -> return KeyProblem.PREFIX_TOO_LONG
                    !subdomain.matches(prefix) -> return KeyProblem.PREFIX_CHARACTERS
                }
                parts[1]
            }
            else -> return KeyProblem.SLASHES
        }
        return when {
            local.isEmpty() -> KeyProblem.NAME_EMPTY
            local.length > MAX_NAME -> KeyProblem.NAME_TOO_LONG
            !name.matches(local) -> KeyProblem.NAME_CHARACTERS
            else -> null
        }
    }

    fun valueProblem(value: String): ValueProblem? = when {
        value.length > MAX_NAME -> ValueProblem.TOO_LONG
        value.isNotEmpty() && !name.matches(value) -> ValueProblem.CHARACTERS
        else -> null
    }
}

private class SelectorRefused(val problem: SelectorProblem) : Exception()

/**
 * The lexer and parser of apimachinery's `labels.Parse`, rule for rule: identifiers are runs of anything but ASCII
 * whitespace and `=!(),<>`; `in` and `notin` are keywords where an operator may stand and plain words where a key
 * or a value stands; `==` and `!=` are one token each.
 */
private class SelectorParser(private val input: String) {
    private enum class Kind { IDENTIFIER, IN, NOT_IN, EQUALS, DOUBLE_EQUALS, NOT_EQUALS, BANG, OPEN, CLOSE, COMMA, GREATER, LESS, END }

    private data class Token(val kind: Kind, val text: String)

    private val tokens: List<Token> = lex()
    private var position = 0

    fun parse(): List<LabelRequirement> {
        if (tokens.first().kind == Kind.END) throw SelectorRefused(SelectorProblem.Empty)
        val requirements = mutableListOf<LabelRequirement>()
        while (true) {
            val next = peekValue()
            if (next.kind != Kind.IDENTIFIER && next.kind != Kind.BANG) refuse(SelectorPart.KEY, next)
            requirements += requirement()
            val after = take()
            when (after.kind) {
                Kind.END -> return requirements
                Kind.COMMA -> Unit
                else -> refuse(SelectorPart.COMMA, after)
            }
        }
    }

    private fun requirement(): LabelRequirement {
        val negated = peek().kind == Kind.BANG
        if (negated) take()
        val keyToken = takeValue()
        if (keyToken.kind != Kind.IDENTIFIER) refuse(SelectorPart.KEY, keyToken)
        val key = keyToken.text
        LabelSyntax.keyProblem(key)?.let { throw SelectorRefused(SelectorProblem.InvalidKey(key, it)) }
        val next = peek().kind
        if (next == Kind.END || next == Kind.COMMA) {
            return LabelRequirement(key, if (negated) LabelOperator.DOES_NOT_EXIST else LabelOperator.EXISTS)
        }
        // `!key=value` is not a requirement: the `!` belongs to existence only.
        if (negated) refuse(SelectorPart.COMMA, peek())
        val operatorToken = take()
        val operator = when (operatorToken.kind) {
            Kind.IN -> LabelOperator.IN
            Kind.NOT_IN -> LabelOperator.NOT_IN
            Kind.EQUALS -> LabelOperator.EQUALS
            Kind.DOUBLE_EQUALS -> LabelOperator.DOUBLE_EQUALS
            Kind.NOT_EQUALS -> LabelOperator.NOT_EQUALS
            Kind.GREATER -> LabelOperator.GREATER_THAN
            Kind.LESS -> LabelOperator.LESS_THAN
            else -> refuse(SelectorPart.OPERATOR, operatorToken)
        }
        val values = if (operator == LabelOperator.IN || operator == LabelOperator.NOT_IN) set() else listOf(exact())
        if (operator == LabelOperator.GREATER_THAN || operator == LabelOperator.LESS_THAN) {
            val value = values.single()
            if (value.toLongOrNull() == null) throw SelectorRefused(SelectorProblem.NotAnInteger(key, value))
        }
        values.forEach { value -> LabelSyntax.valueProblem(value)?.let { throw SelectorRefused(SelectorProblem.InvalidValue(value, it)) } }
        return LabelRequirement(key, operator, values)
    }

    private fun exact(): String {
        val next = peek()
        if (next.kind == Kind.END || next.kind == Kind.COMMA) return ""
        val token = takeValue()
        if (token.kind != Kind.IDENTIFIER) refuse(SelectorPart.VALUE, token)
        return token.text
    }

    /** `(a,b)`, as apimachinery reads it: an empty place between commas is the empty value, and `()` holds the empty value. */
    private fun set(): List<String> {
        val open = take()
        if (open.kind != Kind.OPEN) refuse(SelectorPart.OPEN_PARENTHESIS, open)
        val values = LinkedHashSet<String>()
        if (peekValue().kind == Kind.CLOSE) {
            take()
            return listOf("")
        }
        while (true) {
            val token = takeValue()
            when (token.kind) {
                Kind.IDENTIFIER -> {
                    values += token.text
                    when (peekValue().kind) {
                        Kind.COMMA -> Unit
                        Kind.CLOSE -> break
                        else -> refuse(SelectorPart.VALUE_OR_CLOSE, peekValue())
                    }
                }
                Kind.COMMA -> {
                    if (values.isEmpty()) values += ""
                    when (peekValue().kind) {
                        Kind.CLOSE -> {
                            values += ""
                            break
                        }
                        Kind.COMMA -> {
                            take()
                            values += ""
                        }
                        else -> Unit
                    }
                }
                else -> refuse(SelectorPart.VALUE_OR_CLOSE, token)
            }
        }
        take()
        return values.toList()
    }

    private fun refuse(part: SelectorPart, found: Token): Nothing =
        throw SelectorRefused(SelectorProblem.Expected(part, found.text.takeIf { found.kind != Kind.END }))

    private fun peek(): Token = tokens[position]

    private fun take(): Token = tokens[position].also { if (it.kind != Kind.END) position++ }

    /** Where a key or a value stands, `in` and `notin` are plain words. */
    private fun peekValue(): Token = asValue(peek())

    private fun takeValue(): Token = asValue(take())

    private fun asValue(token: Token): Token =
        if (token.kind == Kind.IN || token.kind == Kind.NOT_IN) token.copy(kind = Kind.IDENTIFIER) else token

    private fun lex(): List<Token> {
        val result = mutableListOf<Token>()
        var index = 0
        while (index < input.length) {
            val char = input[index]
            when {
                char in WHITESPACE -> index++
                char in SPECIAL -> {
                    val two = input.substring(index, minOf(index + 2, input.length))
                    val token = when (two) {
                        "==" -> Token(Kind.DOUBLE_EQUALS, two)
                        "!=" -> Token(Kind.NOT_EQUALS, two)
                        else -> Token(SINGLE.getValue(char), char.toString())
                    }
                    result += token
                    index += token.text.length
                }
                else -> {
                    val start = index
                    while (index < input.length && input[index] !in WHITESPACE && input[index] !in SPECIAL) index++
                    val word = input.substring(start, index)
                    result += when (word) {
                        "in" -> Token(Kind.IN, word)
                        "notin" -> Token(Kind.NOT_IN, word)
                        else -> Token(Kind.IDENTIFIER, word)
                    }
                }
            }
        }
        result += Token(Kind.END, "")
        return result
    }

    private companion object {
        /** apimachinery's whitespace: other spaces belong to a word, and the label syntax refuses them there. */
        const val WHITESPACE = " \t\r\n"
        const val SPECIAL = "=!(),<>"
        val SINGLE = mapOf(
            '=' to Kind.EQUALS,
            '!' to Kind.BANG,
            '(' to Kind.OPEN,
            ')' to Kind.CLOSE,
            ',' to Kind.COMMA,
            '>' to Kind.GREATER,
            '<' to Kind.LESS,
        )
    }
}
