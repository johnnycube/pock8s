package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * [IdentityConsentStore] on `identity_server_binding`: one binding per origin, keyed by scheme, host and port, so
 * [allow] replaces the CA of an existing origin instead of adding a second entry. The schema refuses `http` origins
 * because an identity sends tokens, and refuses bindings of an identity that does not exist.
 */
class SqlIdentityConsentStore(
    database: Pock8sDatabase,
    private val context: CoroutineContext,
) : IdentityConsentStore {
    private val queries = database.identityQueries

    override suspend fun allowed(identity: IdentityId): Set<ServerBinding> = withContext(context) {
        queries.selectBindings(identity.value).executeAsList().mapNotNullTo(linkedSetOf()) { row ->
            // A binding this version cannot read covers nothing; the user is asked again.
            val scheme = ServerScheme.entries.firstOrNull { it.name == row.scheme } ?: return@mapNotNullTo null
            val pin = row.ca_sha256?.let { CaFingerprint.parse(it) ?: return@mapNotNullTo null }
            ServerBinding(ServerOrigin(scheme, row.host, row.port.toInt()), pin)
        }
    }

    override suspend fun allow(identity: IdentityId, binding: ServerBinding): Unit = withContext(context) {
        val origin = binding.origin
        queries.upsertBinding(identity.value, origin.scheme.name, origin.host, origin.port.toLong(), binding.caFingerprint?.sha256Hex)
    }

    override suspend fun revoke(identity: IdentityId, origin: ServerOrigin): Unit = withContext(context) {
        queries.deleteBinding(identity.value, origin.scheme.name, origin.host, origin.port.toLong())
    }

    override suspend fun removeAll(identity: IdentityId): Unit = withContext(context) {
        queries.deleteBindings(identity.value)
    }
}
