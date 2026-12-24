package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.usecase.browse.CheckPaletteVerb
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObservePaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.RecordPaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListText
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveKindAliases
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.search.SearchAcrossClusters

/**
 * The use cases behind the palette. Resolution is the domain's ([ResolvePaletteCommand]), and so are the suggestions for
 * the word at the caret ([ObservePaletteSuggestions]); the palette only shows what a line would do and runs the result
 * through the same switch use cases as the chips.
 */
class PaletteUseCases(
    val resolve: ResolvePaletteCommand,
    /** RBAC's answer for the verb of a line, asked before [resolve] says what the line does. */
    val checkVerb: CheckPaletteVerb,
    val suggest: ObservePaletteSuggestions,
    val observeBrowseContext: ObserveBrowseContext,
    val observeClusters: ObserveClusters,
    val observeKinds: ObserveKinds,
    /** The list in view as its screen reads it, with its kind's descriptor applied, so a hit has the health of its row. */
    val observeDescribedList: ObserveDescribedList,
    val observeHistory: ObserveHistory,
    val recordCommand: RecordPaletteCommand,
    val setFavourite: SetFavourite,
    val switchCluster: SwitchCluster,
    val switchNamespace: SwitchNamespace,
    val switchKind: SwitchKind,
    /** The palette's `/text` sets the list's text filter where its filter field keeps it. */
    val saveListText: SaveListText,
    /** Descriptor aliases of the kinds a cluster serves (M6-2), joined to the kind index. */
    val observeKindAliases: ObserveKindAliases,
    /** The names of every cluster for plain text with the scope "All clusters" (M7-2). Asks no question of the user. */
    val searchClusters: SearchAcrossClusters,
)
