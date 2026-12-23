package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ApiResourceInfo
import io.github.johnnycube.kubekmp.client.DefaultDiscoveryCache
import io.github.johnnycube.kubekmp.client.DiscoveryFetch
import io.github.johnnycube.kubekmp.client.DiscoveryFetcher
import io.github.johnnycube.kubekmp.client.DiscoveryIndex
import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * Discovery of one session over the library's [DefaultDiscoveryCache], fed by two fetchers: one that reads the
 * documents stored by an earlier session, one that asks the server and stores what it got. The stored catalog is
 * served first, so the kind picker opens at once, and the refreshed one replaces it.
 *
 * The server's documents are cached, not the catalog: the store accepts only discovery and OpenAPI paths, and parsing
 * stays the library's job either way.
 */
internal class KubeDiscoveryPort(
    private val holder: ClientHolder,
    private val cache: ApiDocumentCache,
    private val cluster: ClusterId,
    private val auth: AuthContext,
    scope: CoroutineScope,
) : DiscoveryPort {
    private val state = MutableStateFlow<DiscoveryState>(DiscoveryState.Loading)
    private val mutex = Mutex()
    private val network = DefaultDiscoveryCache(NetworkFetcher())
    private val firstLoad = scope.launch(start = CoroutineStart.LAZY) {
        stored()?.let { catalog -> if (state.value == DiscoveryState.Loading) state.value = DiscoveryState.Ready(catalog) }
        refresh()
    }

    override fun catalog(): Flow<DiscoveryState> = flow {
        firstLoad.start()
        emitAll(state)
    }

    override suspend fun refresh() {
        mutex.withLock {
            try {
                state.value = DiscoveryState.Ready(catalog(network.refresh()))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                // A stored or earlier catalog stays: a failed refresh on a train must not empty the kind picker.
                if (state.value !is DiscoveryState.Ready) state.value = DiscoveryState.Failed(KubeFailures.of(error, auth = auth))
            }
        }
    }

    private suspend fun stored(): KindCatalog? = try {
        catalog(DefaultDiscoveryCache(StoredFetcher()).index())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    private inner class NetworkFetcher : DiscoveryFetcher {
        override suspend fun fetch(path: String, accept: String, etag: String?): DiscoveryFetch {
            val response = holder.get().getRaw(RawGet.of(path.removePrefix("/").split('/'), accept = accept))
            val document = parse(response.body)
            cache.put(cluster, path, null, response.body)
            return DiscoveryFetch.Fetched(document, null)
        }
    }

    private inner class StoredFetcher : DiscoveryFetcher {
        override suspend fun fetch(path: String, accept: String, etag: String?): DiscoveryFetch {
            val stored = cache.get(cluster, path) ?: throw KubeException.Decode("not stored")
            return DiscoveryFetch.Fetched(parse(stored.body), null)
        }
    }

    companion object {
        fun parse(body: ByteArray): JsonObject = try {
            Json.parseToJsonElement(body.decodeToString()) as? JsonObject ?: throw KubeException.Decode("not a discovery document")
        } catch (_: SerializationException) {
            throw KubeException.Decode("not a discovery document")
        }

        fun catalog(index: DiscoveryIndex): KindCatalog = KindCatalog(
            types = index.resources.map(::type),
            failedGroups = index.failedGroupVersions.keys.map { it.group }.toSet(),
            staleGroupVersions = index.staleGroupVersions.map { "${it.group}/${it.version}" }.toSet(),
        )

        fun type(info: ApiResourceInfo): ResourceType = ResourceType(
            gvk = GroupVersionKind(GroupKind(info.resource.group, info.kind), info.resource.version),
            plural = info.resource.resource,
            namespaced = info.namespaced,
            verbs = info.verbs,
            singular = info.singularName,
            shortNames = info.shortNames,
            categories = info.categories,
            subresources = info.subresources.map { it.name }.toSet(),
            preferred = info.preferred,
        )
    }
}
