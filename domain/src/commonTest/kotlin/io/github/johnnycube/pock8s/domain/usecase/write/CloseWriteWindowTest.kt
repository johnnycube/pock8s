package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

class CloseWriteWindowTest {
    @Test
    fun closingNeedsNoProofAndLeavesOtherClustersOpen() = runTest {
        val verifier = FakeReauthProofVerifier()
        val prod = ClusterId("prod")
        val other = ClusterId("prod-us")
        val clusters = FakeClusterRepository(listOf(prod, other).map { Fixtures.cluster(id = it.value) })
        val authority = TestWriteAuthority(TestTimeSource(), verifier, clusters = clusters)
        val window = authority.window
        for (id in listOf(prod, other)) authority.openWriteWindow(id, verifier.issue(ReauthPurpose.OpenWriteWindow(id)))
        CloseWriteWindow(window)(prod)
        assertFalse(window.isOpen(prod))
        assertTrue(window.isOpen(other))
    }
}
