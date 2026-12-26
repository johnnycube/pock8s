package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * YAML text for the viewer. The domain decides what is masked and hands the policy to the adapter, which produces the
 * text: Secret `data`, `stringData` and annotations, the last-applied annotation on every kind, no `managedFields`.
 */
@Inject
class GetObjectYaml(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef): Outcome<String> = when (val opened = sessions.open(cluster)) {
        is Outcome.Failure -> opened
        is Outcome.Success -> opened.value.resources.yaml(ref, SecretMasking.policyFor(ref.kind)).also { result ->
            // A 403 at runtime: the cached permissions were wrong, so the next check asks the server again.
            (result.failureOrNull() as? KubeFailure.Forbidden)?.let { opened.value.accessCache.invalidate(it.namespace) }
        }
    }
}
