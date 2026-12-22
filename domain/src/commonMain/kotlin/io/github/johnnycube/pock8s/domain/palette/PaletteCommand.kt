package io.github.johnnycube.pock8s.domain.palette

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.FilterLine
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LabelSelectorParse
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.SelectorWords

/** A context or namespace to switch to. */
sealed interface SwitchTarget {
    /** No argument: open the picker. */
    data object Pick : SwitchTarget

    /** `-`: go back to the previous value. */
    data object Previous : SwitchTarget

    data class Named(val name: String) : SwitchTarget
}

enum class Destination { HOME, ACTIVITY, PORT_FORWARDS, SETTINGS, ADD_CLUSTER, ACCESS, APPLY, HELM }

/**
 * A palette verb. [actionVerb] is what the guard classifies; null for verbs that only open a view.
 * Every verb with an [actionVerb] that is not a read goes through `ActionGuard` like a tap in the UI.
 */
enum class PaletteVerb(val words: Set<String>, val actionVerb: ActionVerb?, val takesArgument: Boolean = false) {
    LOGS(setOf("logs", "log"), ActionVerb.LOGS),
    SHELL(setOf("sh", "shell", "exec"), ActionVerb.EXEC),
    RESTART(setOf("restart"), ActionVerb.RESTART),
    SCALE(setOf("scale"), ActionVerb.SCALE, takesArgument = true),
    CORDON(setOf("cordon"), ActionVerb.CORDON),
    UNCORDON(setOf("uncordon"), ActionVerb.UNCORDON),
    RECONCILE(setOf("reconcile"), ActionVerb.RECONCILE),
    SUSPEND(setOf("suspend"), ActionVerb.SUSPEND),
    RESUME(setOf("resume"), ActionVerb.RESUME),
    YAML(setOf("yaml"), null),
    DESCRIBE(setOf("describe", "desc"), null),
    PORT_FORWARD(setOf("pf"), ActionVerb.PORT_FORWARD, takesArgument = true),
    DELETE(setOf("delete", "del"), ActionVerb.DELETE),
}

/** The argument of a verb, parsed and bounded. A raw string never reaches a use case. */
sealed interface VerbArgument {
    data class Replicas(val count: Int) : VerbArgument

    data class Ports(val local: Int, val remote: Int) : VerbArgument
}

/** What one line of palette input means. Parsing never performs anything. */
sealed interface PaletteCommand {
    data object Empty : PaletteCommand

    /**
     * `po`, `deploy kube-system`, `hr -A`, `ks @homelab`, `po /crash`, `po -l app=api`. [labels] becomes the list's
     * label filter, the same as a tapped label; [filter] is the text filter after `/`.
     */
    data class GoToKind(
        val kind: String,
        val namespace: NamespaceScope? = null,
        val context: String? = null,
        val filter: ListFilter.Text? = null,
        val labels: LabelSelector? = null,
    ) : PaletteCommand

    /** `/crash` or `/-l app=api` without a kind filters the list that is on screen. */
    data class FilterCurrent(val filter: ListFilter.Text? = null, val labels: LabelSelector? = null) : PaletteCommand

    data class SwitchContext(val target: SwitchTarget) : PaletteCommand

    /** `ns`, `ns payments`, `ns -`. `ns -A` selects all namespaces. */
    data class SwitchNamespace(val target: SwitchTarget?, val all: Boolean = false) : PaletteCommand

    data class Navigate(val destination: Destination) : PaletteCommand

    /** Acts on the current object or selection. Destructive verbs still pass the guard rails. */
    data class Verb(val verb: PaletteVerb, val argument: VerbArgument? = null) : PaletteCommand

    /** Plain text that is neither a kind nor a verb searches object names in the active scope. */
    data class Search(val text: String) : PaletteCommand

    /** A line that cannot run; [verb] when it starts with a verb's word and only its arguments are wrong or missing. */
    data class Invalid(val input: String, val reason: String, val verb: PaletteVerb? = null) : PaletteCommand

    /** A label selector the line cannot send, with the reason; nothing of the line runs. */
    data class InvalidSelector(val input: String, val problem: SelectorProblem) : PaletteCommand
}

/**
 * Parses palette input. The grammar is compatible with k9s command mode where k9s defines it:
 *
 *     <kind-or-alias> [namespace | -A] [@context] [-l selector] [/filter]
 *
 * The selector after `-l` takes the words of a complete selector ([SelectorWords]), so `-l env in (a, b) shop` names a
 * namespace too; the text after `/` takes the rest of the line and may hold a `-l` of its own, as the list's filter
 * field does ([FilterLine]). One selector per line. A selector is checked here, so an invalid one never runs.
 *
 * [isKind] answers whether a word names a resource kind in the active cluster. It is backed
 * by API discovery, descriptor aliases and user aliases, usually through a [KindIndex].
 *
 * Reserved words: the first word is checked against [RESERVED_WORDS] before any kind, so a CRD short name
 * or an alias can never turn `delete`, `logs` or `ctx` into something else. Kinds whose only names are
 * reserved stay reachable through their qualified name, for example `logs.example.com`.
 */
class PaletteParser(private val isKind: (String) -> Boolean) {
    constructor(kinds: KindIndex) : this(kinds::isKind)

    fun parse(input: String): PaletteCommand {
        val text = input.trim().removePrefix(":").trim()
        if (text.isEmpty()) return PaletteCommand.Empty
        if (text.startsWith("/")) {
            val line = FilterLine.parse(text.substring(1).trim())
            return when (val selector = line.selector) {
                is LabelSelectorParse.Invalid -> PaletteCommand.InvalidSelector(input.trim(), selector.problem)
                else -> {
                    val labels = (selector as? LabelSelectorParse.Valid)?.selector
                    val filter = textFilter(line.text)
                    if (filter == null && labels == null) PaletteCommand.Empty else PaletteCommand.FilterCurrent(filter, labels)
                }
            }
        }

        // A text filter may contain spaces, so it takes the rest of the line.
        val filterStart = Regex("\\s/").find(text)?.range?.first
        val head = if (filterStart == null) text else text.substring(0, filterStart)
        val trailingFilter = filterStart?.let { FilterLine.parse(text.substring(it).trim().substring(1).trim()) }
        val words = head.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val first = words.first().lowercase()
        val rest = words.drop(1)

        return when {
            first == "ctx" || first == "context" -> switchContext(rest, input)
            first == "ns" || first == "namespace" -> switchNamespace(rest, input)
            first == "home" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.HOME)
            first == "activity" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.ACTIVITY)
            first == "settings" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.SETTINGS)
            first == "import" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.ADD_CLUSTER)
            first == "access" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.ACCESS)
            first == "apply" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.APPLY)
            first == "helm" && rest.isEmpty() -> PaletteCommand.Navigate(Destination.HELM)
            first == "pf" && rest.isEmpty() && trailingFilter == null -> PaletteCommand.Navigate(Destination.PORT_FORWARDS)
            verbFor(first) != null && trailingFilter == null -> verb(verbFor(first)!!, rest, input)
            isKind(first) -> goToKind(first, rest, trailingFilter, input)
            else -> PaletteCommand.Search(text)
        }
    }

    private fun verbFor(word: String): PaletteVerb? = PaletteVerb.entries.firstOrNull { word in it.words }

    private fun verb(verb: PaletteVerb, rest: List<String>, input: String): PaletteCommand = when {
        verb.takesArgument && rest.size == 1 -> argument(verb, rest.single())
            ?.let { PaletteCommand.Verb(verb, it) }
            ?: PaletteCommand.Invalid(input, invalidArgument(verb), verb)
        verb.takesArgument -> PaletteCommand.Invalid(input, "${verb.words.first()} needs exactly one argument", verb)
        rest.isEmpty() -> PaletteCommand.Verb(verb)
        else -> PaletteCommand.Invalid(input, "${verb.words.first()} takes no argument", verb)
    }

    private fun argument(verb: PaletteVerb, word: String): VerbArgument? = when (verb) {
        PaletteVerb.SCALE -> word.takeIf { replicas.matches(it) }?.toInt()?.let { VerbArgument.Replicas(it) }
        PaletteVerb.PORT_FORWARD -> {
            val parts = word.split(':')
            val ports = parts.map { part -> part.takeIf { port.matches(it) }?.toInt()?.takeIf { it in PORT_RANGE } }
            when {
                ports.any { it == null } -> null
                ports.size == 1 -> VerbArgument.Ports(ports[0]!!, ports[0]!!)
                ports.size == 2 -> VerbArgument.Ports(ports[0]!!, ports[1]!!)
                else -> null
            }
        }
        else -> null
    }

    private fun invalidArgument(verb: PaletteVerb): String = when (verb) {
        PaletteVerb.SCALE -> "scale needs a replica count from 0 to $MAX_REPLICAS"
        PaletteVerb.PORT_FORWARD -> "pf needs a port or local:remote, each from 1 to 65535"
        else -> "${verb.words.first()} takes no argument"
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

    private fun goToKind(kind: String, rest: List<String>, trailingFilter: FilterLine?, input: String): PaletteCommand {
        (trailingFilter?.selector as? LabelSelectorParse.Invalid)?.let { return PaletteCommand.InvalidSelector(input.trim(), it.problem) }
        var namespace: NamespaceScope? = null
        var context: String? = null
        val filter = trailingFilter?.let { textFilter(it.text) }
        var labels: LabelSelector? = (trailingFilter?.selector as? LabelSelectorParse.Valid)?.selector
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
                    if (labels != null) return PaletteCommand.InvalidSelector(input.trim(), SelectorProblem.MoreThanOne)
                    val span = SelectorWords.span(rest, index + 1)
                    if (span == 0) return PaletteCommand.InvalidSelector(input.trim(), SelectorProblem.Empty)
                    when (val parsed = LabelSelector.parse(rest.subList(index + 1, index + 1 + span).joinToString(" "))) {
                        is LabelSelectorParse.Invalid -> return PaletteCommand.InvalidSelector(input.trim(), parsed.problem)
                        is LabelSelectorParse.Valid -> labels = parsed.selector
                    }
                    index += span
                }
                word.startsWith("-") || word == "@" -> return PaletteCommand.Invalid(input, "Unknown option $word")
                else -> {
                    if (namespace != null) return PaletteCommand.Invalid(input, "More than one namespace given")
                    namespace = NamespaceScope.Named(word)
                }
            }
            index++
        }
        return PaletteCommand.GoToKind(kind, namespace, context, filter, labels)
    }

    /** The text after the slash once a selector is taken out: `crash`, `!crash`. */
    private fun textFilter(body: String): ListFilter.Text? {
        val text = body.trim()
        return when {
            text.isEmpty() -> null
            text.startsWith("!") -> text.substring(1).trim().takeIf { it.isNotEmpty() }?.let { ListFilter.Text(it, inverse = true) }
            else -> ListFilter.Text(text)
        }
    }

    companion object {
        /**
         * The palette caps replicas at three digits. ASCII digits only, no sign, no leading zero, so `scale 03`,
         * `scale +3` or a digit from another script cannot sneak through `toInt`. Larger counts are rare enough
         * to go through the scale sheet.
         */
        const val MAX_REPLICAS: Int = 999

        private val replicas = Regex("^(0|[1-9][0-9]{0,2})$")
        private val port = Regex("^[1-9][0-9]{0,4}$")
        private val PORT_RANGE = 1..65535

        /**
         * Words the palette owns. They are never resolved as kinds or aliases. Documented in the spec, section
         * "Command palette", and kept in sync with the `when` in [parse].
         */
        val RESERVED_WORDS: Set<String> =
            setOf("ctx", "context", "ns", "namespace", "home", "activity", "settings", "import", "access", "apply", "helm", "pf") +
                PaletteVerb.entries.flatMap { it.words }
    }
}
