package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

class FailureTextTest {
    private val ada = AccessSubject("ada@example.com", listOf("platform", "system:authenticated"))
    private val denied = KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop", ada)

    @Test
    fun aDenialNamesThePermissionAndTheCommandToCheckIt() = runComposeUiTest(testTimeout = 5.minutes) {
        val clusterWide = KubeFailure.Forbidden(AccessQuery("list", "apps", "deployments"), null)
        val scale = MissingPermission(AccessQuery("patch", "apps", "deployments", "scale", name = "api"), "shop")
        setContent {
            Column {
                Text(denied.missingPermission())
                Text(clusterWide.missingPermission())
                // The resource is spelled as kubectl and My Access spell it; the object's name is not part of the ask.
                Text(missingPermissionText(scale))
            }
        }
        onNodeWithText("list on pods in namespace shop").assertExists()
        onNodeWithText("list on deployments.apps").assertExists()
        onNodeWithText("needs patch on deployments.apps/scale in namespace shop").assertExists()
        // The command is for the cluster admin: it asks for the subject the request was denied to.
        assertEquals("kubectl auth can-i list pods -n shop --as=ada@example.com --as-group=platform", denied.kubectl())
        val everywhere = "kubectl auth can-i list deployments.apps -A --as=ada@example.com --as-group=platform"
        assertEquals(everywhere, clusterWide.copy(subject = ada).kubectl())
    }

    /**
     * One rule for every copied command: no command when a word of the cluster is not plain, and none when the subject is
     * not known, because a command without `--as` would answer for whoever pastes it.
     */
    @Test
    fun aDenialHasNoCommandWhenAWordIsNotPlainOrTheSubjectIsUnknown() {
        val hostile = listOf("shop; id", "-n", "a b", "q'uote", "line\nbreak", "\u0003")
        for (word in hostile) {
            assertNull(denied.copy(namespace = word).kubectl(), word)
            assertNull(denied.copy(subject = AccessSubject(word, listOf("system:authenticated"))).kubectl(), word)
            assertNull(denied.copy(subject = ada.copy(groups = ada.groups + word)).kubectl(), word)
        }
        assertNull(denied.copy(subject = null).kubectl())
    }

    @Test
    fun everyFailureHasASentence() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent {
            Column {
                Text(failureText(denied))
                Text(failureText(KubeFailure.Server(500, "etcdserver: request timed out")))
                Text(failureText(KubeFailure.Timeout))
                Text(
                    failureText(
                        KubeFailure.AdmissionDenied(
                            403,
                            "admission webhook \"guard.example.com\" denied the request: no",
                            byWebhookOrPolicy = true,
                        ),
                    ),
                )
                Text(failureText(KubeFailure.AdmissionDenied(403, "violates PodSecurity \"restricted:latest\"", byWebhookOrPolicy = false)))
            }
        }

        onNodeWithText("No permission: list on pods in namespace shop.").assertExists()
        onNodeWithText("The server answered 500: etcdserver: request timed out").assertExists()
        onNodeWithText("The cluster did not answer in time.").assertExists()
        // A webhook's 403 names the webhook, never a missing permission (M4-8 A4b).
        onNodeWithText(
            "The cluster's admission control refused it (403), so nothing was changed: " +
                "admission webhook \"guard.example.com\" denied the request: no",
        ).assertExists()
        // Any other refusal that is not RBAC's is the cluster's, in neutral words (re-review L-a).
        onNodeWithText(
            "The cluster refused it (403), so nothing was changed: violates PodSecurity \"restricted:latest\"",
        ).assertExists()
        onAllNodesWithText("admission control", substring = true).assertCountEquals(1)
    }
}
