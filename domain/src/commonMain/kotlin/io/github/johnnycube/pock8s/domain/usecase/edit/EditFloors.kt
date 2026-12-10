package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.EditBase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The floors of the app's edits by object and version (M4-1 review L1): once the user kept their own value over a
 * concurrent change, every edit of that object at that version is T3, whichever base it starts
 * from. Opening the object again at the same version gives a new base without the floor; [PreviewEdit] still asks here.
 *
 * Keyed by the object's uid and `resourceVersion`, not by the registration: a uid names one object on one server, so a
 * second registration of the same server finds the floor too, and another server's objects never share it.
 *
 * In memory only, one per app (its graph builds it; the constructor is private), and bounded. Only a floor above T0 is
 * kept, so a rebase that kept their values takes no room (re-review N2): only [CAPACITY] overwrites after it evict a
 * floor, and a version that changed since is no conflict to overwrite any more.
 */
@SingleIn(AppScope::class)
@Inject
class EditFloors private constructor() {
    private data class Key(val uid: String, val resourceVersion: String)

    private val floors = MutableStateFlow<Map<Key, RiskTier>>(emptyMap())

    /** The floor of an edit of [base]'s object at its version: at least the base's own. */
    internal fun of(base: EditBase): RiskTier =
        maxOf(base.minimumTier, floors.value[Key(base.uid, base.resourceVersion)] ?: RiskTier.T0_READ)

    /** Raises the floor of [base]'s object at its version to at least [tier]; a floor of T0 is no floor and is not kept. */
    internal fun raise(base: EditBase, tier: RiskTier) {
        if (tier <= RiskTier.T0_READ) return
        val key = Key(base.uid, base.resourceVersion)
        floors.update { now ->
            val raised = now - key + (key to maxOf(tier, now[key] ?: RiskTier.T0_READ))
            if (raised.size > CAPACITY) raised - raised.keys.first() else raised
        }
    }

    override fun toString(): String = "EditFloors(${floors.value.size})"

    companion object {
        internal const val CAPACITY = 64

        /** The floors of a test's own use cases. */
        @SecondWriteAuthority
        fun forTests(): EditFloors = EditFloors()
    }
}
