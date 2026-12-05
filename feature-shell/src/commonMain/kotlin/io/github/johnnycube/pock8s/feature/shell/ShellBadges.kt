package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.KindBadge

/** Maps domain values to what the chrome shows. Pure, so the mapping is tested without a screen. */
internal object ShellBadges {
    /**
     * Read-only follows the write policy: a cluster behind a write window shows the lock until one is open. Write
     * windows arrive with M4, so in v0.1 every `WRITE_WINDOW` cluster is read-only.
     */
    fun cluster(config: ClusterConfig): ClusterBadge = ClusterBadge(
        id = config.id,
        code = config.profile.code,
        name = config.name,
        environment = config.profile.environment,
        readOnly = config.profile.writePolicy == WritePolicy.WRITE_WINDOW,
        insecure = config.insecure,
    )

    /**
     * The dock shows the first discovery short name (`po`, `deploy`, `hr`), else the plural. Before discovery has
     * answered, a few core kinds use the kubectl short names so the dock does not flicker from `pod` to `po`; this is
     * display only, typed words always resolve through the palette's `KindIndex`.
     */
    fun kind(kind: GroupKind, catalog: KindCatalog?): KindBadge {
        val type = catalog?.find(kind)
        return if (type != null) kind(type) else KindBadge(
            kind,
            wellKnownShortNames[kind] ?: kind.kind.lowercase(),
            kind.kind.lowercase() + "s",
        )
    }

    fun kind(type: ResourceType): KindBadge = KindBadge(type.groupKind, type.shortNames.firstOrNull() ?: type.plural, type.plural)

    /** `apps` for a deployment, nothing for the core group. */
    fun groupLabel(type: ResourceType): String = type.group

    private val wellKnownShortNames = mapOf(
        GroupKind.POD to "po",
        GroupKind.SERVICE to "svc",
        GroupKind.NODE to "no",
        GroupKind.NAMESPACE to "ns",
        GroupKind.CONFIG_MAP to "cm",
        GroupKind.EVENT to "ev",
        GroupKind.PERSISTENT_VOLUME_CLAIM to "pvc",
        GroupKind.DEPLOYMENT to "deploy",
        GroupKind.STATEFUL_SET to "sts",
        GroupKind.DAEMON_SET to "ds",
        GroupKind.REPLICA_SET to "rs",
        GroupKind.CRON_JOB to "cj",
    )
}
