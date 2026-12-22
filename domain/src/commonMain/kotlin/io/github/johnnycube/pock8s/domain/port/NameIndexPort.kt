package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome

/**
 * The names of one cluster's objects, for the search across clusters (backlog M7-2). Names only: nothing else of an
 * object leaves the adapter, so a Secret's name can be found and none of its values or annotations can.
 */
interface NameIndexPort {
    /**
     * The objects of [kinds] that the lists this session watches right now hold, the list on screen first among them. No
     * request: a cluster the user works in answers before the server is asked.
     */
    fun cached(kinds: Set<GroupKind>): List<ObjectRef>

    /**
     * One page of the names of [kind], in [namespace] or cluster-wide when it is null, at most [limit] of them. One
     * request with the object's metadata only, never the continue token. Fails with `Forbidden` naming the list
     * permission, and with `UnknownKind` for a kind outside the search's fixed set or one the server does not serve.
     */
    suspend fun names(kind: GroupKind, namespace: String?, limit: Int): Outcome<NamePage>

    /** A session that cannot list names: nothing cached, every list unavailable. */
    object Unavailable : NameIndexPort {
        override fun cached(kinds: Set<GroupKind>): List<ObjectRef> = emptyList()

        override suspend fun names(kind: GroupKind, namespace: String?, limit: Int): Outcome<NamePage> =
            Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
    }
}
