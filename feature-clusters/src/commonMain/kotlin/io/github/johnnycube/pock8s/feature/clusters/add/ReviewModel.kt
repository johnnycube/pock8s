package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityReuse
import io.github.johnnycube.pock8s.domain.model.ImportCandidate
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.IssueSeverity
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode

/** What the user chose for one context. Plain values only, so it can live in the saved state. */
@Immutable
data class ContextChoice(
    val selected: Boolean,
    val name: String,
    val code: String,
    val environment: Environment,
    val optIns: Set<InsecureOptIn> = emptySet(),
    /** Consent to share an existing login with this server. Off unless the user turns it on. */
    val share: Boolean = false,
) {
    fun toSaved(): ArrayList<String> = arrayListOf(
        if (selected) "1" else "0",
        name,
        code,
        environment.name,
        optIns.joinToString(",") { it.name },
        if (share) "1" else "0",
    )

    companion object {
        /** Opt-in contexts start deselected: the user turns them on together with the opt-in. */
        fun default(candidate: ImportCandidate): ContextChoice = ContextChoice(
            selected = candidate.importable && candidate.requiredOptIns.isEmpty(),
            name = candidate.suggestedName,
            code = candidate.suggestedCode,
            environment = candidate.suggestedEnvironment,
        )

        fun fromSaved(saved: List<String>?): ContextChoice? {
            if (saved == null || saved.size != SAVED_FIELDS) return null
            val environment = Environment.entries.firstOrNull { it.name == saved[3] } ?: return null
            val optIns = saved[4].split(',').mapNotNull { name -> InsecureOptIn.entries.firstOrNull { it.name == name } }.toSet()
            return ContextChoice(saved[0] == "1", saved[1], saved[2], environment, optIns, saved[5] == "1")
        }

        private const val SAVED_FIELDS = 6
    }
}

/** A problem with what the user typed or chose for a context. Shown next to the field; the import waits for it. */
enum class ChoiceError { BLANK_NAME, DUPLICATE_NAME, DEMO_NAME, INVALID_CODE, DEMO_CODE, OPT_IN_MISSING }

/**
 * One context of the review, without any secret: the credential stays in the domain's review, the row only says what kind
 * of credential it is.
 */
@Immutable
data class ReviewRow(
    val contextName: String,
    val server: String,
    val namespace: String?,
    val tls: TlsPreviewMode,
    /** `tls-server-name`: the name the certificate is checked for in place of the server's host. Null when TLS is not verified. */
    val serverName: String?,
    val auth: AuthPreview,
    val blockers: List<ImportIssue>,
    /** Findings that do not block: notes and the opt-ins the context needs. */
    val notes: List<ImportIssue>,
    val requiredOptIns: Set<InsecureOptIn>,
    val identityReuse: IdentityReuse?,
    val choice: ContextChoice,
    val errors: Set<ChoiceError>,
) {
    val importable: Boolean get() = blockers.isEmpty()
    val willImport: Boolean get() = importable && choice.selected
    val sendsCredentials: Boolean
        get() = auth == AuthPreview.Token || auth == AuthPreview.ClientCertificate || auth is AuthPreview.Oidc

    val login: Boolean get() = auth is AuthPreview.Oidc

    fun optInBlock(optIn: InsecureOptIn): OptInBlock? = HomelabRules.block(optIn, choice.environment, sendsCredentials, login)
}

@Immutable
data class ReviewState(
    val rows: List<ReviewRow>,
    val fileNotes: List<ImportIssue>,
) {
    val importCount: Int get() = rows.count { it.willImport }
    val droppedCount: Int get() = rows.size - importCount
    val canImport: Boolean get() = importCount > 0 && rows.filter { it.willImport }.all { it.errors.isEmpty() } && fileBlocked.isEmpty()
    val fileBlocked: List<ImportIssue> get() = fileNotes.filter { it.severity == IssueSeverity.BLOCKING }
}

/** Builds the rows of the review and the decisions for the import from the same choices, so they never disagree. */
object ReviewRows {
    fun build(review: ImportReview, choices: Map<String, ContextChoice>, existingNames: Set<String>): ReviewState {
        val chosen = review.candidates.map { it to (choices[it.context.contextName] ?: ContextChoice.default(it)) }
        val names = chosen.filter { (candidate, choice) -> candidate.importable && choice.selected }
            .groupingBy { (_, choice) -> choice.name.trim().lowercase() }
            .eachCount()
        val added = chosen.filter { (candidate, choice) -> candidate.importable && choice.selected }
            .map { (candidate, _) -> candidate.context.contextName }.toSet()
        val rows = chosen.map { (candidate, choice) ->
            val context = candidate.context
            val name = choice.name.trim()
            val errors = buildSet {
                if (name.isEmpty()) add(ChoiceError.BLANK_NAME)
                val duplicate = name.lowercase() in existingNames || (names[name.lowercase()] ?: 0) > 1
                if (name.isNotEmpty() && duplicate) add(ChoiceError.DUPLICATE_NAME)
                if (ClusterRules.isDemoName(name)) add(ChoiceError.DEMO_NAME)
                if (!ClusterProfile.isValidCode(choice.code.trim())) add(ChoiceError.INVALID_CODE)
                if (ClusterRules.isDemoCode(choice.code)) add(ChoiceError.DEMO_CODE)
                if (!choice.optIns.containsAll(candidate.requiredOptIns)) add(ChoiceError.OPT_IN_MISSING)
            }
            ReviewRow(
                contextName = context.contextName,
                server = context.server,
                namespace = context.namespace,
                tls = context.tls.mode,
                serverName = context.tls.serverName.takeIf {
                    context.tls.mode == TlsPreviewMode.SYSTEM_ROOTS || context.tls.mode == TlsPreviewMode.CUSTOM_CA
                },
                auth = context.auth,
                blockers = candidate.blockers,
                notes = context.issues.filter { it.severity != IssueSeverity.BLOCKING },
                requiredOptIns = candidate.requiredOptIns,
                identityReuse = candidate.identityReuse?.among(added),
                choice = choice,
                errors = errors,
            )
        }
        return ReviewState(rows, review.fileIssues)
    }

    /** Only contexts that are added share a login: with none of them and no stored login, this context's is its own. */
    private fun IdentityReuse.among(added: Set<String>): IdentityReuse? =
        copy(sharedWithContexts = sharedWithContexts.filter { it in added }).takeIf {
            it.identity != null ||
                it.sharedWithContexts.isNotEmpty()
        }

    fun decisions(state: ReviewState): List<ImportDecision> = state.rows.filter { it.willImport }.map { row ->
        val choice = row.choice
        ImportDecision(
            contextName = row.contextName,
            name = choice.name.trim(),
            code = choice.code.trim(),
            environment = choice.environment,
            optIns = choice.optIns,
            shareIdentity = choice.share && row.identityReuse != null,
        )
    }
}
