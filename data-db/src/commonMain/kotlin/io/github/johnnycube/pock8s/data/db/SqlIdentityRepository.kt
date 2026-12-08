package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** [IdentityRepository] on the `identity` table. Removing an identity cascades into its server allow-list. */
class SqlIdentityRepository(
    database: Pock8sDatabase,
    private val context: CoroutineContext,
) : IdentityRepository {
    private val queries = database.identityQueries

    override fun observeAll(): Flow<List<OidcIdentity>> =
        queries.selectAll().asFlow().mapToList(context).map { rows -> rows.map(::identity) }

    override suspend fun find(id: IdentityId): OidcIdentity? = withContext(context) {
        queries.selectById(id.value).executeAsOneOrNull()?.let(::identity)
    }

    override suspend fun save(identity: OidcIdentity): Unit = withContext(context) {
        queries.upsert(
            id = identity.id.value,
            issuer = identity.issuer,
            client_id = identity.clientId,
            scopes = identity.scopes.joinToString(SCOPE_SEPARATOR),
            // The column is unused since the redirect became a cluster setting; its CHECK still wants a value.
            redirect = UNUSED_REDIRECT,
            origin = identity.origin.name,
            has_client_secret = Codecs.bool(identity.hasClientSecret),
        )
    }

    override suspend fun remove(id: IdentityId): Unit = withContext(context) {
        queries.deleteById(id.value)
    }

    private fun identity(row: Identity): OidcIdentity = OidcIdentity(
        id = IdentityId(row.id),
        issuer = row.issuer,
        clientId = row.client_id,
        scopes = row.scopes.split(SCOPE_SEPARATOR).filter { it.isNotEmpty() },
        // Unknown origin reads as imported tokens, the kind that is never shared with another server.
        origin = Codecs.enumOr(row.origin, IdentityOrigin.IMPORTED_TOKENS),
        hasClientSecret = Codecs.bool(row.has_client_secret),
    )

    private companion object {
        const val SCOPE_SEPARATOR = " "
        const val UNUSED_REDIRECT = "LOOPBACK"
    }
}
