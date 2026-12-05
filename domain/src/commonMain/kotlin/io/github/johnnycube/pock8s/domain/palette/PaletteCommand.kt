package io.github.johnnycube.pock8s.domain.palette

sealed interface NamespaceScope {
    data object All : NamespaceScope
    data class Named(val name: String) : NamespaceScope
}

sealed interface ListFilter {
    /** `/text` filters by regex. `/!text` inverts the match. */
    data class Text(val pattern: String, val inverse: Boolean = false) : ListFilter

    /** `-l app=api` or `/-l app=api` filters by label selector. */
    data class Label(val selector: String) : ListFilter
}

/** A context or namespace to switch to. */
sealed interface SwitchTarget {
    /** No argument: open the picker. */
    data object Pick : SwitchTarget

    /** `-`: go back to the previous value. */
    data object Previous : SwitchTarget

    data class Named(val name: String) : SwitchTarget
}

enum class Destination { HOME, ACTIVITY, PORT_FORWARDS, SETTINGS }

enum class PaletteVerb(val words: Set<String>, val takesArgument: Boolean = false) {
    LOGS(setOf("logs", "log")),
    SHELL(setOf("sh", "shell", "exec")),
    RESTART(setOf("restart")),
    SCALE(setOf("scale"), takesArgument = true),
    CORDON(setOf("cordon")),
    UNCORDON(setOf("uncordon")),
    RECONCILE(setOf("reconcile")),
    SUSPEND(setOf("suspend")),
    RESUME(setOf("resume")),
    YAML(setOf("yaml")),
    DESCRIBE(setOf("describe", "desc")),
    PORT_FORWARD(setOf("pf"), takesArgument = true),
    DELETE(setOf("delete", "del")),
}

/** What one line of palette input means. Parsing never performs anything. */
sealed interface PaletteCommand {
    data object Empty : PaletteCommand

    /** `po`, `deploy kube-system`, `hr -A`, `ks @homelab`, `po /crash`, `po -l app=api`. */
    data class GoToKind(
        val kind: String,
        val namespace: NamespaceScope? = null,
        val context: String? = null,
        val filter: ListFilter? = null,
    ) : PaletteCommand

    /** `/crash` without a kind filters the list that is on screen. */
    data class FilterCurrent(val filter: ListFilter) : PaletteCommand

    data class SwitchContext(val target: SwitchTarget) : PaletteCommand

    /** `ns`, `ns payments`, `ns -`. `ns -A` selects all namespaces. */
    data class SwitchNamespace(val target: SwitchTarget?, val all: Boolean = false) : PaletteCommand

    data class Navigate(val destination: Destination) : PaletteCommand

    /** Acts on the current object or selection. Destructive verbs still pass the guard rails. */
    data class Verb(val verb: PaletteVerb, val argument: String? = null) : PaletteCommand

    /** Plain text that is neither a kind nor a verb searches object names in the active scope. */
    data class Search(val text: String) : PaletteCommand

    data class Invalid(val input: String, val reason: String) : PaletteCommand
}

/**
 * Parses palette input. The grammar is compatible with k9s command mode where k9s defines it:
 *
 *     <kind-or-alias> [namespace | -A] [@context] [/filter | -l selector]
 *
 * [isKind] answers whether a word names a resource kind in the active cluster. It is backed
 * by API discovery, descriptor aliases and user aliases, so the parser needs no kind list.
 */
class PaletteParser(private val isKind: (String) -> Boolean) {
    fun parse(input: String): PaletteCommand {
        val text = input.trim().removePrefix(":").trim()
        if (text.isEmpty()) return PaletteCommand.Empty
        if (text.startsWith("/")) {
            return parseFilter(text.substring(1))?.let { PaletteCommand.FilterCurrent(it) } ?: PaletteCommand.Empty
        }

        // A text filter may contain spaces, so it takes the rest of the line.
        val filterStart = Regex("\\s/").find(text)?.range?.first
        val head = if (filterStart == null) text else text.substring(0, filterStart)
        val trailingFilter = filterStart?.let { parseFilter(text.substring(it).trim().substring(1)) }
        val words = head.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val first = words.first().lowercase()
        val rest = words.drop(1)

        return when {
            first == "ctx" || first == "context" -> switchContext(rest, input)
            first == "ns" || first == "namespace" -> switchNamespace(rest, input)
            first == "home" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.HOME)
            first == "activity" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.ACTIVITY)
            first == "settings" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.SETTINGS)
            first == "pf" && rest.isEmpty() && trailingFilter == null -> PaletteCommand.Navigate(Destination.PORT_FORWARDS)
            verbFor(first) != null && trailingFilter == null -> verb(verbFor(first)!!, rest, input)
            isKind(first) -> goToKind(first, rest, trailingFilter, input)
            else -> PaletteCommand.Search(text)
        }
    }

    private fun verbFor(word: String): PaletteVerb? = PaletteVerb.entries.firstOrNull { word in it.words }

    private fun verb(verb: PaletteVerb, rest: List<String>, input: String): PaletteCommand = when {
        verb.takesArgument && rest.size == 1 -> PaletteCommand.Verb(verb, rest.single())
        verb.takesArgument -> PaletteCommand.Invalid(input, "${verb.words.first()} needs exactly one argument")
        rest.isEmpty() -> PaletteCommand.Verb(verb)
        else -> PaletteCommand.Invalid(input, "${verb.words.first()} takes no argument")
    }

    private fun switchContext(rest: List<String>, input: String): PaletteCommand = when {
        rest.isEmpty() -> PaletteCommand.SwitchContext(SwitchTarget.Pick)
        rest.size > 1 -> PaletteCommand.Invalid(input, "ctx takes one context name")
        rest.single() == "-" -> PaletteCommand.SwitchContext(SwitchTarget.Previous)
        else -> PaletteCommand.SwitchContext(SwitchTarget.Named(rest.single().removePrefix("@")))
    }

    private fun switchNamespace(rest: List<String>, input: String): PaletteCommand = when {
        rest.isEmpty() -> PaletteCommand.SwitchNamespace(SwitchTarget.Pick)
        rest.size > 1 -> PaletteCommand.Invalid(input, "ns takes one namespace name")
        rest.single() == "-" -> PaletteCommand.SwitchNamespace(SwitchTarget.Previous)
        rest.single() == "-A" -> PaletteCommand.SwitchNamespace(target = null, all = true)
        else -> PaletteCommand.SwitchNamespace(SwitchTarget.Named(rest.single()))
    }

    private fun goToKind(kind: String, rest: List<String>, trailingFilter: ListFilter?, input: String): PaletteCommand {
        var namespace: NamespaceScope? = null
        var context: String? = null
        var filter: ListFilter? = trailingFilter
        var index = 0
        while (index < rest.size) {
            val word = rest[index]
            when {
                word == "-A" || word == "--all-namespaces" -> {
                    if (namespace != null) return PaletteCommand.Invalid(input, "More than one namespace given")
                    namespace = NamespaceScope.All
                }
                word.startsWith("@") && word.length > 1 -> {
                    if (context != null) return PaletteCommand.Invalid(input, "More than one context given")
                    context = word.substring(1)
                }
                word == "-l" -> {
                    val selector = rest.getOrNull(index + 1)
                        ?: return PaletteCommand.Invalid(input, "-l needs a label selector")
                    if (filter != null) return PaletteCommand.Invalid(input, "More than one filter given")
                    filter = ListFilter.Label(selector)
                    index++
                }
                word.startsWith("-") || word == "@" -> return PaletteCommand.Invalid(input, "Unknown option $word")
                else -> {
                    if (namespace != null) return PaletteCommand.Invalid(input, "More than one namespace given")
                    namespace = NamespaceScope.Named(word)
                }
            }
            index++
        }
        return PaletteCommand.GoToKind(kind, namespace, context, filter)
    }

    /** Parses the text after the slash: `crash`, `!crash`, `-l app=api`. */
    private fun parseFilter(body: String): ListFilter? {
        val text = body.trim()
        return when {
            text.isEmpty() -> null
            text.startsWith("-l ") -> text.substring(3).trim().takeIf { it.isNotEmpty() }?.let { ListFilter.Label(it) }
            text.startsWith("!") -> text.substring(1).trim().takeIf { it.isNotEmpty() }?.let { ListFilter.Text(it, inverse = true) }
            else -> ListFilter.Text(text)
        }
    }
}
