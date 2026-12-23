package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.first

/**
 * Name and dock code of a cluster. Neither touches trust or guard rails, so no re-authentication: the environment, which
 * does, changes through [ChangeClusterSafety]. Names stay unique, ignoring case, as on import.
 */
@Inject
class RenameCluster(private val clusters: ClusterRepository) {
    suspend operator fun invoke(id: ClusterId, name: String, code: String): Outcome<Unit> = caught("Saving the name") {
        val config = clusters.find(id) ?: return Outcome.Failure(KubeFailure.UnknownCluster(id))
        val newName = name.trim()
        val newCode = code.trim()
        val violations = buildList {
            if (newName.isEmpty()) add(ClusterViolation.BLANK_NAME)
            val taken = clusters.observeAll().first().any { it.id != id && it.name.equals(newName, ignoreCase = true) }
            if (newName.isNotEmpty() && taken) add(ClusterViolation.DUPLICATE_NAME)
            if (!ClusterProfile.isValidCode(newCode)) add(ClusterViolation.INVALID_CODE)
        }
        if (violations.isNotEmpty()) return Outcome.Failure(KubeFailure.PolicyViolation(violations))
        clusters.save(config.copy(profile = config.profile.copy(name = newName, code = newCode)))
        return Outcome.Success(Unit)
    }
}
