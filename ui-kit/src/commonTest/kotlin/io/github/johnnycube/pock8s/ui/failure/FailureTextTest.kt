package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class FailureTextTest {
    private val denied = KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop")

    @Test
    fun aDenialNamesThePermissionAndTheCommandToCheckIt() {
        assertEquals("list on pods in namespace shop", denied.missingPermission())
        assertEquals("kubectl auth can-i list pods -n shop", denied.kubectl())
        val clusterWide = KubeFailure.Forbidden(AccessQuery("list", "apps", "deployments"), null)
        assertEquals("list on deployments.apps", clusterWide.missingPermission())
    }

    @Test
    fun everyFailureHasASentence() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent {
            Column {
                Text(failureText(denied))
                Text(failureText(KubeFailure.Server(500, "etcdserver: request timed out")))
                Text(failureText(KubeFailure.Timeout))
            }
        }

        onNodeWithText("RBAC denies list on pods in namespace shop.").assertExists()
        onNodeWithText("The server answered 500: etcdserver: request timed out").assertExists()
        onNodeWithText("The cluster did not answer in time.").assertExists()
    }
}
