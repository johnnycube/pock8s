package io.github.johnnycube.pock8s.ui.metrics

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import kotlinx.coroutines.flow.Flow

/**
 * Where a screen gets usage from (M7-3): `ObserveUsage` in the app, a scripted flow in tests. The screen collects it only
 * while it is on display, which is all that keeps metrics-server from being read in the background.
 */
fun interface UsageFeed {
    operator fun invoke(cluster: ClusterId, target: UsageTarget): Flow<UsageState>
}
