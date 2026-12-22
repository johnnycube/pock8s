package io.github.johnnycube.pock8s.app.descriptor

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The live tests' guard refuses the owner's clusters by context and by server, and takes a throwaway k3d cluster. */
class LiveClusterGuardTest {
    @Test
    fun theOwnersContextsAreRefused() {
        for (context in listOf("admin@prod", "branch", "oidc@prod", "oidc@branch", "k3d-other", "other")) {
            assertNotNull(LiveClusterGuard.refusal(context, "0.0.0.0"), context)
        }
    }

    @Test
    fun onlyK3dContextsAreTaken() {
        for (context in listOf("default", "pock8s-a4b-flux", "kind-flux", "")) {
            assertNotNull(LiveClusterGuard.refusal(context, "0.0.0.0"), context)
        }
    }

    @Test
    fun theOwnersServersAreRefusedWhateverTheContextSays() {
        for (host in listOf("192.168.10.1", "192.168.10.254", "192.168.11.10", " 192.168.10.20 ")) {
            assertNotNull(LiveClusterGuard.refusal("k3d-pock8s-a4b-flux", host), host)
        }
    }

    @Test
    fun aThrowawayK3dClusterIsTaken() {
        assertEquals(null, LiveClusterGuard.refusal("k3d-pock8s-a4b-flux", "0.0.0.0"))
        assertEquals(null, LiveClusterGuard.refusal("k3d-pock8s-a4b-flux", "127.0.0.1"))
        assertEquals(null, LiveClusterGuard.refusal("k3d-pock8s-a4b-flux", "172.18.0.1"))
        assertEquals(null, LiveClusterGuard.refusal("k3d-pock8s-a4b-flux", "10.0.0.5"))
    }
}
