package io.github.johnnycube.pock8s.domain.rbac

/**
 * Every `kubectl` command the app offers to copy is built here, under one rule: a command exists only when each word
 * that comes from the cluster is plain. Otherwise there is none, and the screen shows the permission without a copy
 * button.
 *
 * Why not quote instead: the command is pasted into a shell the app does not know, and the cluster's words are chosen
 * by whoever may create objects there (the API server accepts Role names such as `x;id`, `-rf`, `$(id)` or one with a
 * newline). Single quotes are POSIX only (fish and PowerShell break out of `'\''`), a quoted word that starts with `-`
 * is still read as an option, and a control character inside quotes still ends the line in a terminal without
 * bracketed paste. Refusing is the only answer that holds in every shell.
 *
 * A plain word ([isPlain]) starts with an ASCII letter or digit and goes on with letters, digits and `. _ - : @`, at
 * most 253 characters, the longest name Kubernetes allows:
 *
 * - letters, digits, `.`, `-`, `_`: what DNS names, resource names and label-like names consist of;
 * - `:` and `@` are in, because the subject is a word of the command too: `system:serviceaccount:shop:viewer`,
 *   `system:masters`, `oidc:ada@example.com`. Neither is special inside a word in sh, bash, zsh, fish, PowerShell or
 *   cmd, and neither starts a word here;
 * - no leading `-` (an option), `@` (PowerShell splatting), `.` or `:`;
 * - no `/`, `=` or `#`: the builders add `/` and `=` themselves (`resource/name`, `--as=name`), a name of the cluster
 *   never needs them. The price: a user the cluster knows as `https://issuer.example#sub` (the OIDC default without a
 *   username claim) gets no command;
 * - nothing outside ASCII: no look-alike letters, no bidirectional or invisible characters.
 *
 * Who a `can-i` command is for: the cluster admin. It carries the subject (`--as`, `--as-group`), so the admin can
 * paste it to see what the user is denied, grant the permission and paste it again. Running it needs the right to
 * impersonate, which most users do not have; what the user sends is the permission line next to it. Without a known
 * subject (the server did not say who the credential is) there is no command: a line without `--as` would answer for
 * whoever runs it, which is the wrong person.
 *
 * A command is at most [MAX_LENGTH] characters. The screens show a command whole, because what is pasted into a shell
 * must be readable first, and Copy copies exactly what is shown. A subject with dozens of groups makes a longer line;
 * it gets no command, like a subject with a word that is not plain.
 */
object KubectlCommand {
    /** The longest command there is, and the length the screens show without cutting: some 25 lines on a phone. */
    const val MAX_LENGTH: Int = 1024
    private const val MAX_WORD = 253
    private const val INNER = "._-:@"

    fun isPlain(word: String): Boolean =
        word.length in 1..MAX_WORD && word.first().isAsciiLetterOrDigit() && word.all { it.isAsciiLetterOrDigit() || it in INNER }

    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    /**
     * `kubectl auth can-i patch deployments.apps/api --subresource=scale -n shop --as=ada@example.com`: the check
     * behind a disabled action or a 403, asked for [subject].
     *
     * Without a [namespace] the question is about the whole cluster, and the command says so with `-A`. Left out,
     * kubectl would ask in the namespace of whoever pastes it (and warn for a cluster-scoped resource).
     */
    fun canI(query: AccessQuery, namespace: String?, subject: AccessSubject?): String? {
        val words = listOfNotNull(query.verb, query.resource, query.group.ifEmpty { null }, query.name, query.subresource, namespace)
        if (!words.all(::isPlain)) return null
        val impersonation = impersonate(subject) ?: return null
        return buildString {
            append("kubectl auth can-i ").append(query.verb).append(' ').append(query.resource)
            if (query.group.isNotEmpty()) append('.').append(query.group)
            if (query.name != null) append('/').append(query.name)
            if (query.subresource != null) append(" --subresource=").append(query.subresource)
            if (namespace != null) append(" -n ").append(namespace) else append(" -A")
            append(impersonation)
        }.shownWhole()
    }

    private fun String.shownWhole(): String? = takeIf { it.length <= MAX_LENGTH }

    /** `kubectl auth can-i --list -n shop --as=ada@example.com`: the command whose output My Access mirrors. */
    fun canIList(namespace: String, subject: AccessSubject?): String? {
        if (!isPlain(namespace)) return null
        return impersonate(subject)?.let { "kubectl auth can-i --list -n $namespace$it" }?.shownWhole()
    }

    /**
     * ` --as=<user>` and the fewest ` --as-group=<group>` that make the API server answer as it answers [subject]
     * itself. What the server does with an impersonation (seen on k3s v1.37 with `kubectl auth whoami --as`):
     *
     * - `system:authenticated` is always added, so it is never passed;
     * - with no group given, a service account gets its two groups (`system:serviceaccounts` and the one of its
     *   namespace); with any group given it gets only those given;
     * - any other user gets exactly the groups given, so each one is needed: a permission bound to a group is denied
     *   without it.
     *
     * Null when the subject is unknown or a word is not plain. Null too for a subject that is not in
     * `system:authenticated` and not marked unauthenticated: the server would add the group, and the answer could be a
     * yes the subject does not get.
     */
    private fun impersonate(subject: AccessSubject?): String? {
        if (subject == null || !isPlain(subject.username) || !subject.groups.all(::isPlain)) return null
        if (AUTHENTICATED !in subject.groups && UNAUTHENTICATED !in subject.groups) return null
        val groups = subject.groups.filter { it != AUTHENTICATED }.distinct()
        val implied = serviceAccountNamespace(subject.username)?.let { setOf(SERVICE_ACCOUNTS, "$SERVICE_ACCOUNTS:$it") }
        return buildString {
            append(" --as=").append(subject.username)
            if (groups.toSet() != implied) groups.forEach { append(" --as-group=").append(it) }
        }
    }

    /** `shop` of `system:serviceaccount:shop:viewer`; null for every other user. */
    private fun serviceAccountNamespace(username: String): String? {
        val parts = username.removePrefix(SERVICE_ACCOUNT_PREFIX).split(':')
        return parts.first().takeIf { username.startsWith(SERVICE_ACCOUNT_PREFIX) && parts.size == 2 && parts.all(String::isNotEmpty) }
    }

    private const val AUTHENTICATED = "system:authenticated"
    private const val UNAUTHENTICATED = "system:unauthenticated"
    private const val SERVICE_ACCOUNTS = "system:serviceaccounts"
    private const val SERVICE_ACCOUNT_PREFIX = "system:serviceaccount:"

    /**
     * `kubectl get deployment api -n shop`, for people who continue in a terminal. [kind] as discovery names it; it is
     * judged as it came and lowercased afterwards, because lowercasing folds letters outside ASCII into plain ones
     * (the Kelvin sign becomes `k`).
     */
    fun get(kind: String, name: String, namespace: String?): String? {
        if (!listOfNotNull(kind, name, namespace).all(::isPlain)) return null
        return ("kubectl get ${kind.lowercase()} $name" + (namespace?.let { " -n $it" } ?: "")).shownWhole()
    }
}
