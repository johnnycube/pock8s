package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

class CloseWriteWindowTest {
    @Test
    fun closingNeedsNoProofAndLeavesOtherClustersOpen() = runTest {
        val window = WriteWindow(TestTimeSource())
        val verifier = FakeReauthProofVerifier()
        val prod = ClusterId("prod")
        val other = ClusterId("prod-us")
        for (id in listOf(prod, other)) OpenWriteWindow(window, verifier)(id, verifier.issue(ReauthPurpose.OpenWriteWindow(id)))
        CloseWriteWindow(window)(prod)
        assertFalse(window.isOpen(prod))
        assertTrue(window.isOpen(other))
    }
}
