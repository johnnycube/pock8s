package io.github.johnnycube.pock8s.domain.usecase

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.palette.KindEntry
import io.github.johnnycube.pock8s.domain.palette.KindIndex
import io.github.johnnycube.pock8s.domain.palette.KindResolution

/**
 * The palette's [KindIndex] over the preferred versions of a catalog. Every use case that turns a typed word into a
 * kind goes through it, so the palette, the kind picker and deep links agree on what `po` means: core wins a clash,
 * a clash between other groups is ambiguous. Descriptor and user aliases join through [aliases].
 */
internal fun KindCatalog.kindIndex(aliases: Map<GroupKind, Set<String>> = emptyMap()): KindIndex =
    KindIndex(preferred.map { KindEntry(it.groupKind, it.plural, it.shortNames.toSet(), aliases[it.groupKind].orEmpty()) })

internal fun KindCatalog.resolveName(input: String, index: KindIndex = kindIndex()): Outcome<ResourceType> =
    when (val resolution = index.resolve(input)) {
        is KindResolution.Resolved ->
            find(resolution.entry.target)?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.UnknownKind(input))
        is KindResolution.Ambiguous -> Outcome.Failure(KubeFailure.AmbiguousKind(input, resolution.choices))
        KindResolution.Unknown -> Outcome.Failure(KubeFailure.UnknownKind(input))
    }
