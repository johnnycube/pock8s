package io.github.johnnycube.pock8s.domain.usecase.portforward

import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.testing.FakeNotificationAccess
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ForwardNotificationsTest {
    @Test
    fun theDialogWhileAndroidShowsItTheSettingsAfter() = runTest {
        val access = FakeNotificationAccess(NotificationPermission.NOT_ASKED)
        access.answer = NotificationPermission.DENIED
        assertEquals(NotificationPermission.DENIED, RequestForwardNotifications(access)())
        access.answer = NotificationPermission.DENIED_PERMANENTLY
        assertEquals(NotificationPermission.DENIED_PERMANENTLY, RequestForwardNotifications(access)())
        assertEquals(2, access.requests)
        access.answer = NotificationPermission.GRANTED
        assertEquals(NotificationPermission.GRANTED, RequestForwardNotifications(access)())
        assertEquals(2, access.requests)
        assertEquals(1, access.settingsOpened)
        assertEquals(NotificationPermission.GRANTED, CheckForwardNotifications(access)())
    }

    @Test
    fun aBlockedChannelOpensTheSettings() = runTest {
        val access = FakeNotificationAccess(NotificationPermission.BLOCKED)
        RequestForwardNotifications(access)()
        assertEquals(0, access.requests)
        assertEquals(1, access.settingsOpened)
    }
}
