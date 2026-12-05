package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import kotlin.time.Instant

/**
 * Column encodings shared by the adapters.
 *
 * Decoding never throws (A21): a value this version does not know falls back to the safest reading, so an odd row
 * shows up as a stricter cluster instead of a crash on start.
 */
internal object Codecs {
    private const val NANOS_PER_SECOND = 1_000_000_000L

    /** Epoch nanoseconds keep an [Instant] exact through a round trip and fit a Long until the year 2262. */
    fun nanos(instant: Instant): Long = instant.epochSeconds * NANOS_PER_SECOND + instant.nanosecondsOfSecond

    fun instant(nanos: Long): Instant =
        Instant.fromEpochSeconds(nanos.floorDiv(NANOS_PER_SECOND), nanos.mod(NANOS_PER_SECOND).toInt())

    fun bool(value: Boolean): Long = if (value) 1L else 0L

    fun bool(value: Long): Boolean = value != 0L

    inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    /** Scope and name columns. Null scope means "nothing remembered". */
    fun scopeColumns(scope: NamespaceScope?): Pair<String?, String?> = when (scope) {
        null -> null to null
        NamespaceScope.All -> "ALL" to null
        NamespaceScope.ClusterWide -> "CLUSTER_WIDE" to null
        is NamespaceScope.Named -> "NAMED" to scope.name
    }

    fun scope(type: String?, name: String?): NamespaceScope? = when (type) {
        "ALL" -> NamespaceScope.All
        "CLUSTER_WIDE" -> NamespaceScope.ClusterWide
        "NAMED" -> name?.let(NamespaceScope::Named)
        else -> null
    }

    fun kind(group: String?, name: String?): GroupKind? = if (group != null && name != null) GroupKind(group, name) else null
}
