package io.github.johnnycube.pock8s.domain.status

/**
 * The six states of the status language. Lists, details, Home and descriptors all use
 * this one vocabulary. Each state has its own glyph shape, so it never depends on colour.
 */
enum class HealthState {
    HEALTHY,
    PROGRESSING,
    WARNING,
    FAILED,
    SUSPENDED,
    UNKNOWN,
    ;

    /** Higher values need attention first. Used to roll several states up into one. */
    val severity: Int
        get() = when (this) {
            FAILED -> 5
            WARNING -> 4
            PROGRESSING -> 3
            UNKNOWN -> 2
            SUSPENDED -> 1
            HEALTHY -> 0
        }

    companion object {
        /** The state to show for a group: the one that needs the most attention. */
        fun worstOf(states: Iterable<HealthState>): HealthState = states.maxByOrNull { it.severity } ?: UNKNOWN
    }
}

data class ConditionView(
    val type: String,
    val status: String,
    val reason: String? = null,
    val message: String? = null,
)

data class HealthVerdict(val state: HealthState, val reason: String? = null)

/**
 * Health of any object from the conventions most controllers follow. This is the generic
 * tier. It works on unknown CRDs, and a descriptor can override it per kind.
 */
object ConditionHealth {
    fun evaluate(
        conditions: List<ConditionView>,
        suspended: Boolean = false,
        generation: Long? = null,
        observedGeneration: Long? = null,
    ): HealthVerdict {
        if (suspended) return HealthVerdict(HealthState.SUSPENDED)

        fun find(type: String) = conditions.firstOrNull { it.type == type }

        val stalled = find("Stalled")
        if (stalled?.status == TRUE) return HealthVerdict(HealthState.FAILED, stalled.reason ?: "Stalled")

        val reconciling = find("Reconciling")?.status == TRUE
        val ready = find("Ready") ?: find("Available")
            ?: return if (reconciling) HealthVerdict(HealthState.PROGRESSING, "Reconciling") else HealthVerdict(HealthState.UNKNOWN)

        // The controller has not looked at the latest spec yet, so its conditions are stale.
        if (generation != null && observedGeneration != null && observedGeneration < generation) {
            return HealthVerdict(HealthState.PROGRESSING, "Waiting for the controller")
        }

        return when (ready.status) {
            TRUE -> HealthVerdict(HealthState.HEALTHY, ready.reason)
            FALSE -> if (reconciling) HealthVerdict(HealthState.PROGRESSING, ready.reason ?: "Reconciling")
            else HealthVerdict(HealthState.FAILED, ready.reason ?: "Not ${ready.type.lowercase()}")
            else -> HealthVerdict(HealthState.PROGRESSING, ready.reason)
        }
    }

    private const val TRUE = "True"
    private const val FALSE = "False"
}
