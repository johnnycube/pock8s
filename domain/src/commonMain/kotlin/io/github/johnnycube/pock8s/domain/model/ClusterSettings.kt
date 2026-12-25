package io.github.johnnycube.pock8s.domain.model

/**
 * What the user set for one cluster beyond its connection, one property per feature. It is stored as one document per
 * cluster (`docs/spec.md`, "Cluster settings document"), so a new setting is a property with a default here and no change of
 * the database.
 *
 * Only settings that may change without re-authentication belong here, and nothing secret: a setting that needs a proof
 * stays a column of the cluster behind its own use case.
 */
data class ClusterSettings(
    val prometheus: PrometheusSetting = PrometheusSetting(),
    val confirmation: ConfirmationSetting = ConfirmationSetting(),
)

/** How the user answers a write of this cluster that asks for a hold. The guard takes both answers and never reads this. */
data class ConfirmationSetting(val hold: HoldAnswer = HoldAnswer.HOLD)

enum class HoldAnswer {
    /** The button is held for a second. */
    HOLD,

    /** The object's name is typed, or the number of objects. */
    TYPE,

    /** The document says something this version does not know. It asks for the text, the slower of the two. */
    UNREADABLE,
    ;

    val types: Boolean get() = this != HOLD
}

/**
 * What the store read. [damaged] is a document that is none: [settings] then sends nothing for any feature, as the document
 * may have said so, asks for the typed text in place of a hold, and no change is stored.
 */
data class ClusterSettingsRead(val settings: ClusterSettings = ClusterSettings(), val damaged: Boolean = false) {
    companion object {
        val Damaged: ClusterSettingsRead =
            ClusterSettingsRead(
                ClusterSettings(PrometheusSetting(PrometheusMode.UNREADABLE), ConfirmationSetting(HoldAnswer.UNREADABLE)),
                damaged = true,
            )
    }
}

enum class SettingsWrite {
    SAVED,

    /** The stored document cannot be read, so nothing was written over it. */
    DAMAGED,

    /** The document would be larger than the app reads, so nothing was written. */
    TOO_LARGE,

    /** The cluster was removed meanwhile; settings never outlive it. */
    CLUSTER_GONE,
}
