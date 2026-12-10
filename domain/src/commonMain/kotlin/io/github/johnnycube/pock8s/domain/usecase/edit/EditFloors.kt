package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The floors of the app's edits by object and version (M4-1 review L1): once the user kept their own value over a
 * concurrent change, every edit of that object at that version is T3, whichever base it starts
 * from. Opening the object again at the same version gives a new base without the floor; [PreviewEdit] still asks here.
 *
 * In memory only, one per app (its graph builds it; the constructor is private), and bounded: a version that changed
 * since is no conflict to overwrite any more, so dropping the oldest floor drops nothing that still counts.
 */
@SingleIn(AppScope::class)
@Inject
class EditFloors private constructor() {
    private data class Key(val cluster: ClusterId, val uid: String, val resourceVersion: String)

    private val floors = MutableStateFlow<Map<Key, RiskTier>>(emptyMap())

    /** The floor of an edit of [base]'s object at its version on [cluster]: at least the base's own. */
    internal fun of(cluster: ClusterId, base: EditBase): RiskTier =
        maxOf(base.minimumTier, floors.value[Key(cluster, base.uid, base.resourceVersion)] ?: RiskTier.T0_READ)

    /** Raises the floor of [base]'s object at its version on [cluster] to at least [tier]. */
    internal fun raise(cluster: ClusterId, base: EditBase, tier: RiskTier) {
        val key = Key(cluster, base.uid, base.resourceVersion)
        floors.update { now ->
            val raised = now - key + (key to maxOf(tier, now[key] ?: RiskTier.T0_READ))
            if (raised.size > CAPACITY) raised - raised.keys.first() else raised
        }
    }

    override fun toString(): String = "EditFloors(${floors.value.size})"

    companion object {
        private const val CAPACITY = 64

        /** The floors of a test's own use cases. */
        @SecondWriteAuthority
        fun forTests(): EditFloors = EditFloors()
    }
}
