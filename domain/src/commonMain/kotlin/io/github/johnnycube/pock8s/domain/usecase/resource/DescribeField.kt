package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * What the cluster's own schema says about one field of a kind, for the description a user asks for in the detail.
 *
 * Asked per field and only when asked: opening a detail reads no schema. The answer covers the cases a screen has to
 * word differently (described, not in the schema, no schema to read); a failure is a request that did not get
 * through, and a retry may help.
 */
@Inject
class DescribeField(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, kind: GroupKind, path: FieldPath): Outcome<FieldLookup> =
        when (val opened = sessions.open(cluster)) {
            is Outcome.Failure -> opened
            is Outcome.Success -> opened.value.schema.field(kind, path)
        }
}
