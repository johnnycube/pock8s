package io.github.johnnycube.pock8s.descriptors

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException

/** Why a descriptor did not load. [line] is set where the source text tells, [field] where the tree does. */
data class DescriptorProblem(val reason: String, val field: String? = null, val line: Int? = null) {
    override fun toString(): String = listOfNotNull(line?.let { "line $it" }, field, reason).joinToString(": ")
}

sealed interface DescriptorLoadResult {
    data class Loaded(val descriptor: ResourceDescriptor) : DescriptorLoadResult

    /** The kind falls back to the generic view, and the problem is shown to the user. */
    data class Failed(val problem: DescriptorProblem) : DescriptorLoadResult
}

/**
 * Loads descriptors from JSON text. YAML packs are converted to JSON by the data layer first, one document
 * per call.
 *
 * Nothing a descriptor contains can crash the app: limits are checked before parsing, and anything thrown
 * while loading, a `StackOverflowError` included, becomes a [DescriptorLoadResult.Failed]. Only cancellation
 * passes through.
 */
object DescriptorLoader {
    private val json = Json { isLenient = false }
    private val offset = Regex("at offset (\\d+)")

    fun load(text: String, origin: DescriptorOrigin): DescriptorLoadResult = load(text, origin, ::parse)

    /** [parse] is replaceable so tests can prove that anything it throws is contained. */
    internal fun load(
        text: String,
        origin: DescriptorOrigin,
        parse: (String, DescriptorOrigin) -> ResourceDescriptor,
    ): DescriptorLoadResult = try {
        DescriptorLoadResult.Loaded(parse(text, origin))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (problem: DescriptorException) {
        DescriptorLoadResult.Failed(DescriptorProblem(problem.reason, problem.field, problem.line))
    } catch (problem: Throwable) {
        DescriptorLoadResult.Failed(DescriptorProblem("could not be read (${problem::class.simpleName})"))
    }

    private fun parse(text: String, origin: DescriptorOrigin): ResourceDescriptor {
        if (text.encodeToByteArray().size > DescriptorLimits.MAX_BYTES) {
            throw DescriptorException(null, "is larger than ${DescriptorLimits.MAX_BYTES / 1024} KiB")
        }
        checkNesting(text)
        val root = try {
            json.parseToJsonElement(text)
        } catch (problem: SerializationException) {
            val message = problem.message.orEmpty()
            val line = offset.find(message)?.groupValues?.get(1)?.toIntOrNull()?.let { lineAt(text, it) }
            throw DescriptorException(null, message.lineSequence().first().ifEmpty { "is not valid JSON" }, line)
        }
        return DescriptorParser.parse(root as? JsonObject ?: throw DescriptorException(null, "must be a mapping"), origin)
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
                    throw DescriptorException(null, "is nested deeper than ${DescriptorLimits.MAX_DEPTH} levels", line)
                }
                char == '}' || char == ']' -> depth--
            }
        }
    }

    private fun lineAt(text: String, offset: Int): Int = text.take(offset.coerceIn(0, text.length)).count { it == '\n' } + 1
}
