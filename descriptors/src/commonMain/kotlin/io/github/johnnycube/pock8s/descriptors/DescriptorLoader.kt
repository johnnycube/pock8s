package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException

sealed interface DescriptorLoadResult {
    data class Loaded(val descriptor: ResourceDescriptor) : DescriptorLoadResult

    /**
     * The kind falls back to the generic view, and the problem is shown to the user. [name] and [match] are set when the
     * document got that far, so the problem can be shown on its kind.
     */
    data class Failed(val problem: DescriptorProblem, val name: String? = null, val match: GroupKind? = null) : DescriptorLoadResult
}

/**
 * Loads descriptors: from a [DescriptorTree] the gateway read from YAML, with the line of every value, or from JSON
 * text (tests, and the check of the regexes on a device).
 *
 * Nothing a descriptor contains can crash the app: limits are checked before parsing, and anything thrown while
 * loading, a `StackOverflowError` included, becomes a [DescriptorLoadResult.Failed]. Only cancellation passes through.
 * A problem never repeats more than 40 characters of the descriptor ([Texts.quote]).
 */
object DescriptorLoader {
    private val json = Json { isLenient = false }
    private val offset = Regex("at offset (\\d+)")

    /**
     * A document as the gateway read it. Its JSON may be at most [DescriptorLimits.MAX_BYTES] and
     * [DescriptorLimits.MAX_DEPTH] deep once read, aliases expanded, so a YAML anchor bomb is refused before any copy.
     */
    fun load(tree: DescriptorTree, origin: DescriptorOrigin): DescriptorLoadResult {
        val parser = DescriptorParser(tree.lines)
        return contain(parser) {
            FieldNodes.exceeds(tree.content, DescriptorLimits.MAX_BYTES, DescriptorLimits.MAX_DEPTH)?.let { (why, pointer) ->
                throw DescriptorException(null, why, lineAt(tree.lines, pointer))
            }
            parser.read(FieldNodes.toJson(tree.content, DescriptorLimits.MAX_DEPTH), origin)
        }
    }

    fun load(text: String, origin: DescriptorOrigin): DescriptorLoadResult = load(text, origin, ::parse)

    /** [parse] is replaceable so tests can prove that anything it throws is contained. */
    internal fun load(
        text: String,
        origin: DescriptorOrigin,
        parse: (String, DescriptorOrigin) -> ResourceDescriptor,
    ): DescriptorLoadResult = contain(null) { parse(text, origin) }

    private inline fun contain(parser: DescriptorParser?, read: () -> ResourceDescriptor): DescriptorLoadResult = try {
        DescriptorLoadResult.Loaded(read())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (problem: DescriptorException) {
        DescriptorLoadResult.Failed(problem.problem(), parser?.name, parser?.match)
    } catch (problem: Throwable) {
        DescriptorLoadResult.Failed(DescriptorProblem(Code.COULD_NOT_READ), parser?.name, parser?.match)
    }

    private fun parse(text: String, origin: DescriptorOrigin): ResourceDescriptor {
        if (text.encodeToByteArray().size > DescriptorLimits.MAX_BYTES) {
            throw DescriptorException(null, Why(Code.TEXT_TOO_LARGE, "${DescriptorLimits.MAX_BYTES / 1024}"))
        }
        checkNesting(text)
        val root = try {
            json.parseToJsonElement(text)
        } catch (problem: SerializationException) {
            // The library's message quotes the input; only the offset is kept.
            val line = offset.find(problem.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.let { lineAtOffset(text, it) }
            throw DescriptorException(null, Why(Code.JSON_SYNTAX), line)
        }
        return DescriptorParser().read(root as? JsonObject ?: throw DescriptorException(null, Why(Code.DOCUMENT_NOT_MAPPING)), origin)
    }

    /** Scans brackets outside strings, so a hostile nesting depth is refused with its line before any parser recurses. */
    private fun checkNesting(text: String) {
        var depth = 0
        var line = 1
        var inString = false
        var escaped = false
        for (char in text) {
            if (char == '\n') line++
            when {
                escaped -> escaped = false
                inString && char == '\\' -> escaped = true
                char == '"' -> inString = !inString
                inString -> Unit
                char == '{' || char == '[' -> if (++depth > DescriptorLimits.MAX_DEPTH) {
                    throw DescriptorException(null, Why(Code.TOO_DEEP, "${DescriptorLimits.MAX_DEPTH}"), line)
                }
                char == '}' || char == ']' -> depth--
            }
        }
    }

    private fun lineAtOffset(text: String, offset: Int): Int = text.take(offset.coerceIn(0, text.length)).count { it == '\n' } + 1

    /** The line of [pointer], or of the nearest value above it that has one. */
    internal fun lineAt(lines: Map<String, Int>, pointer: String): Int? {
        var at = pointer
        while (true) {
            lines[at]?.let { return it }
            if (at.isEmpty()) return null
            at = at.substring(0, at.lastIndexOf('/'))
        }
    }
}
