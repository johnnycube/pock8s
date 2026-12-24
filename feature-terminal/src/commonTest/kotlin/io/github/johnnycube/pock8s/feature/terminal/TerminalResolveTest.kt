package io.github.johnnycube.pock8s.feature.terminal

import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which ended shells offer the phone's prompt or the credential beside Reconnect (review findings H2 and M1). */
class TerminalResolveTest {
    private fun ended(failure: ExecFailure) = TerminalPhase.Failed(TerminalFailure.Exec(failure)).toResolve

    @Test
    fun onlyTheTwoNewFailuresHaveAButton() {
        listOf(KubeFailure.ClientKeyNeedsAuthentication, KubeFailure.CredentialMissing)
            .forEach { assertEquals(it, ended(ExecFailure.Kube(it))) }
        assertNull(ended(ExecFailure.Kube(KubeFailure.Timeout)))
        assertNull(ended(ExecFailure.NoShell))
        assertNull(TerminalPhase.Exited(1).toResolve)
    }
}
