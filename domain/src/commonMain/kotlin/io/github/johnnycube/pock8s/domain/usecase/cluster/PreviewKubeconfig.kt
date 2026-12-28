package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.IdentityReuse
import io.github.johnnycube.pock8s.domain.model.ImportCandidate
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import kotlinx.coroutines.flow.first

/**
 * Reads a kubeconfig and prepares the import review screen. Nothing is saved and no network call is made: the review
 * comes first (decision 0001). The domain classifies every finding, so the rules do not depend on the reader adapter.
 */
@Inject
class PreviewKubeconfig(
    private val reader: KubeconfigReader,
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
) {
    suspend operator fun invoke(source: KubeconfigSource): Outcome<ImportReview> = caught(saving = false) {
        val preview = when (val read = reader.read(source)) {
            is Outcome.Failure -> return read
            is Outcome.Success -> read.value
        }
        val existing = clusters.observeAll().first()
        val taken = existing.map { it.name.lowercase() }.toMutableSet().also { it += ClusterRules.DEMO_NAME }
        // The dock and the rail tell clusters apart by their code, so suggestions never repeat one.
        val takenCodes = existing.map { it.profile.code }.toMutableSet()
        val knownIdentities = identities.observeAll().first().filter { it.origin == IdentityOrigin.LOGIN }
        val candidates = preview.contexts.mapIndexed { index, context ->
            val stored = storedLogin(context, knownIdentities)
            val name = uniqueName(context.contextName, taken).also { taken += it.lowercase() }
            ImportCandidate(
                context = context,
                suggestedName = name,
                suggestedCode = uniqueCode(ClusterProfile.defaultCode(name), takenCodes).also { takenCodes += it },
                suggestedEnvironment = Environment.suggestFor(context.contextName),
                blockers = blockersOf(context) + listOfNotNull(issuerDiffers(context, stored)),
                requiredOptIns = optInsFor(context),
                identityReuse = identityReuse(context, preview.contexts.take(index), stored, existing),
            )
        }
        return Outcome.Success(ImportReview(candidates, preview.fileIssues))
    }

    /** The login the import would use, as `ImportKubeconfig` picks it: one with the issuer written the same way first. */
    private fun storedLogin(context: ContextPreview, known: List<OidcIdentity>): OidcIdentity? {
        val auth = context.auth as? AuthPreview.Oidc ?: return null
        if (auth.hasEmbeddedTokens) return null
        val same = known.filter { it.settings == auth.settings }
        return same.firstOrNull { it.issuer == auth.issuer } ?: same.firstOrNull()
    }

    private fun issuerDiffers(context: ContextPreview, stored: OidcIdentity?): ImportIssue? =
        stored?.issuer?.takeIf { it != (context.auth as? AuthPreview.Oidc)?.issuer }?.let { ImportIssue.LoginIssuerDiffers(it) }

    private fun identityReuse(
        context: ContextPreview,
        earlier: List<ContextPreview>,
        existing: OidcIdentity?,
        clusters: List<ClusterConfig>,
    ): IdentityReuse? {
        val auth = context.auth as? AuthPreview.Oidc ?: return null
        if (auth.hasEmbeddedTokens) return null
        val mates = earlier.filter { other ->
            val otherAuth = other.auth as? AuthPreview.Oidc ?: return@filter false
            // One with the issuer written another way is refused by the import, so it shares nothing.
            !otherAuth.hasEmbeddedTokens && otherAuth.settings == auth.settings && otherAuth.issuer == auth.issuer
        }.map { it.contextName }
        if (existing == null && mates.isEmpty()) return null
        val using = existing?.let { identity -> clusters.filter { it.auth == AuthRef.Oidc(identity.id) }.map { it.name } }.orEmpty()
        return IdentityReuse(existing?.id, mates, using)
    }

    /** `CTX`, then `CTX2` to `CTX9`; codes have at most four characters, so a longer stem gives up its last one. */
    private fun uniqueCode(base: String, taken: Set<String>): String {
        if (base !in taken) return base
        val stem = base.take(MAX_CODE_LENGTH - 1)
        return (2..9).map { "$stem$it" }.firstOrNull { it !in taken } ?: base
    }

    private fun uniqueName(base: String, taken: Set<String>): String {
        val name = base.trim().ifEmpty { "cluster" }
        if (name.lowercase() !in taken) return name
        var suffix = 2
        while ("$name-$suffix".lowercase() in taken) suffix++
        return "$name-$suffix"
    }

    private companion object {
        const val MAX_CODE_LENGTH = 4
    }
}
