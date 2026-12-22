package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.IncludeObject
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.TableOptions
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.port.NameIndexPort
import kotlinx.serialization.json.JsonPrimitive

/**
 * The names of a session's objects for the search across clusters (backlog M7-2). One Table page per kind, never a
 * spec, a status or a value. Where the namespace of every row is known before the request (a cluster-scoped kind, or a
 * list in one namespace) the page carries no object at all (`includeObject=None`) and the name comes from the table's
 * name column. A list across all namespaces needs each row's namespace, which no server-side column holds (kubectl adds
 * its NAMESPACE column itself), so it asks for metadata (`includeObject=Metadata`), the way Secrets are listed
 * (decision 0001); that metadata includes `managedFields` and annotations, which no API option leaves out. Of each row
 * only the namespace and the name leave this class; the page is garbage when the call returns.
 * No discovery: the kinds are fixed stable parts of every Kubernetes API, so a search costs no request to find them.
 */
internal class KubeNameIndexPort(
    private val holder: ClientHolder,
    private val auth: AuthContext,
    /** The rows of the session's running lists, read without a request. */
    private val rows: () -> List<ResourceRow>,
) : NameIndexPort {
    override fun cached(
        kinds: Set<GroupKind>,
    ): List<ObjectRef> = rows().asSequence().map { it.ref }.filter { it.kind in kinds }.distinct().toList()

    override suspend fun names(kind: GroupKind, namespace: String?, limit: Int): Outcome<NamePage> {
        val resource = RESOURCES[kind] ?: return Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        val scope = namespace.takeIf { resource.namespaced }
        val subject = RequestSubject("list", resource.resource.group, resource.resource.resource, scope)
        val outcome = outcomeOf(subject, auth) {
            val target = when {
                !resource.namespaced -> resource.clusterWide()
                scope == null -> resource.allNamespaces()
                else -> resource.inNamespace(scope)
            }
            val across = resource.namespaced && scope == null
            val page = holder.get().listTable(target, ListOptions(limit = limit), if (across) METADATA else NO_OBJECT)
            NamePage(
                refs = refsOf(page, kind, namespace = if (resource.namespaced) scope else null, across = across),
                more = page.continueToken != null,
                remaining = page.remainingItemCount,
            )
        }
        // A server without the kind (an Ingress API turned off) answers 404 for the collection: nothing to find there.
        return if ((outcome as? Outcome.Failure)?.failure is KubeFailure.NotFound) {
            Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        } else {
            outcome
        }
    }

    /**
     * With metadata, each row's object names it. Without, the column of format `name` does, in the namespace asked
     * for; a server that answered a plain list sends the objects anyway, and they are used first.
     */
    private fun refsOf(page: KubeTable, kind: GroupKind, namespace: String?, across: Boolean): List<ObjectRef> {
        val column = page.columns.indexOfFirst { it.format == "name" }.takeIf { it >= 0 }
            ?: page.columns.indexOfFirst { it.name.equals("Name", ignoreCase = true) }
        return page.rows.mapNotNull { row ->
            val obj = row.obj
            val name = obj?.name ?: (row.cells.getOrNull(column) as? JsonPrimitive)?.takeIf { it.isString }?.content
            val where = if (obj != null) obj.namespace.takeIf { namespace != null || across } else namespace
            name?.takeIf { it.isNotEmpty() && (obj != null || !across) }?.let { ObjectRef(kind, where, it) }
        }
    }

    private companion object {
        val METADATA = TableOptions(IncludeObject.METADATA)
        val NO_OBJECT = TableOptions(IncludeObject.NONE)

        val RESOURCES: Map<GroupKind, ResourceRef> = SearchPolicy.PLURALS.mapValues { (kind, plural) ->
            ResourceRef(GroupVersionResource(kind.group, "v1", plural), namespaced = kind !in SearchPolicy.CLUSTER_SCOPED)
        }
    }
}
