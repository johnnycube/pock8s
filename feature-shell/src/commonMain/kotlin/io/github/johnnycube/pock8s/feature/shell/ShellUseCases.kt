package io.github.johnnycube.pock8s.feature.shell

import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchToObject
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterOpens
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenRequestedCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinCluster
import io.github.johnnycube.pock8s.domain.usecase.portforward.ObservePortForwards
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.write.CloseWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveWriteWindows
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites

/**
 * The use cases behind the shell (contracts, "Screens of v0.1": shell, namespace picker, kind picker). One holder so
 * the composition root passes them in one go; the shell sees use cases only, never a port.
 */
class ShellUseCases(
    val observeBrowseContext: ObserveBrowseContext,
    val observeClusters: ObserveClusters,
    val observeNamespaces: ObserveNamespaces,
    val observeKinds: ObserveKinds,
    val observeHistory: ObserveHistory,
    val switchCluster: SwitchCluster,
    val switchNamespace: SwitchNamespace,
    val switchKind: SwitchKind,
    val setFavourite: SetFavourite,
    val switchToObject: SwitchToObject,
    val pinCluster: PinCluster,
    val observeWriteWindows: ObserveWriteWindows,
    val requestWriteWindow: RequestWriteWindow,
    val closeWriteWindow: CloseWriteWindow,
    /** The running forwards are the dock's activity count. */
    val observePortForwards: ObservePortForwards,
    /** Another app's request to open a cluster: when to look for it, and the taking and matching of it. */
    val observeClusterOpens: ObserveClusterOpens,
    val openRequestedCluster: OpenRequestedCluster,
    /** The confirmed writes: those whose screen is not on the display are shown by the shell. */
    val writes: ConfirmedWrites,
)
