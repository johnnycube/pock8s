package io.github.johnnycube.pock8s.domain.rbac


/**
 * One line of `kubectl auth can-i --list`: a resource with the verbs allowed on it, or a non-resource URL.
 *
 * Every text is the server's, so screens draw it as untrusted.
 */
data class AccessRow(
    /** `deployments.apps/scale`, `pods`, `*.*`; empty for a non-resource row. */
    val resource: String,
    val verbs: List<String>,
    /** Set when the rule is limited to one object name. */
    val resourceName: String? = null,
    val nonResourceUrl: String? = null,
) {
    val isNonResource: Boolean get() = nonResourceUrl != null
}

/**
 * The rules of one namespace as `kubectl auth can-i --list` prints them, so My Access and a terminal next to it show
 * the same lines in the same order.
 *
 * kubectl breaks every rule down to one group, one resource and one name, merges the verbs of equal targets in the
 * order the server sent them, and sorts by verbs, then group, resource, name and URL. Non-resource URLs get one line
 * per verb. The one difference: kubectl repeats a non-resource line that two roles grant, here it shows once.
 */
object AccessListing {
    private data class Target(val group: String, val resource: String, val name: String?)

    /** The command whose output [of] mirrors, to copy next to the list, or null; see [KubectlCommand]. */
    fun kubectl(namespace: String, subject: AccessSubject?): String? = KubectlCommand.canIList(namespace, subject)

    fun of(rules: AccessRules): List<AccessRow> {
        val verbsByTarget = LinkedHashMap<Target, LinkedHashSet<String>>()
        for (rule in rules.rules) {
            if (rule.verbs.isEmpty()) continue
            for (group in rule.apiGroups) {
                for (resource in rule.resources) {
                    val names: List<String?> = if (rule.resourceNames.isEmpty()) listOf(null) else rule.resourceNames.toList()
                    for (name in names) verbsByTarget.getOrPut(Target(group, resource, name)) { LinkedHashSet() }.addAll(rule.verbs)
                }
            }
        }
        val resources = verbsByTarget.map { (target, verbs) ->
            val row = AccessRow(combine(target.resource, target.group), verbs.toList(), resourceName = target.name)
            sortKey(verbs.toList(), target.group, target.resource, target.name, url = null) to row
        }
        val urls = rules.nonResourceRules.flatMap { rule ->
            rule.urls.flatMap { url ->
                rule.verbs.map { verb -> sortKey(listOf(verb), "", "", null, url) to AccessRow("", listOf(verb), nonResourceUrl = url) }
            }
        }.distinct()
        return (resources + urls).sortedBy { it.first }.map { it.second }
    }

    /** `deployments` and `apps` become `deployments.apps`; a subresource stays last: `deployments.apps/scale`. */
    private fun combine(resource: String, group: String): String {
        val slash = resource.indexOf('/')
        val name = if (slash < 0) resource else resource.substring(0, slash)
        val subresource = if (slash < 0) "" else resource.substring(slash)
        return name + (if (group.isEmpty()) "" else ".$group") + subresource
    }

    /** The text kubectl sorts by: the rule as Go prints it, verbs first. Empty lists print as `[]`. */
    private fun sortKey(verbs: List<String>, group: String, resource: String, name: String?, url: String?): String =
        "Verbs:[${verbs.joinToString(" ")}],APIGroups:[$group],Resources:[$resource],ResourceNames:[${name.orEmpty()}]," +
            "NonResourceURLs:[${url.orEmpty()}],"
}
