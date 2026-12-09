package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.NotificationPermission

/**
 * The platform's notifications, as far as a forward needs them: the foreground service shows its forwards in one, and
 * a forward nobody can see must not keep running in the background (spec, "Port-forward"). A port because only the app
 * can read the permission and show the system dialog. Platforms without notifications use [Always].
 */
interface NotificationAccess {
    /** The state now. Cheap; the user can change it in the settings at any time. */
    fun permission(): NotificationPermission

    /** Shows the system dialog and returns the permission once the user answered it. */
    suspend fun request(): NotificationPermission

    /** Opens the app's notification settings and returns the permission once the user comes back. */
    suspend fun openSettings(): NotificationPermission

    /** Nothing to ask: desktop shows its forwards in the window, which is as long as they run. */
    object Always : NotificationAccess {
        override fun permission(): NotificationPermission = NotificationPermission.GRANTED

        override suspend fun request(): NotificationPermission = NotificationPermission.GRANTED

        override suspend fun openSettings(): NotificationPermission = NotificationPermission.GRANTED
    }
}
