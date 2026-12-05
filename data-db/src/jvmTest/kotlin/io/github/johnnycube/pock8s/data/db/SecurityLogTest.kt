package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.guard.SecurityAuditLog
import io.github.johnnycube.pock8s.domain.guard.SecuritySettingChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class SecurityLogTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val time = TestTime()
    private val log = SqlSecurityLog(db.database, EmptyCoroutineContext, time, retention = 3)
    private val lab = ClusterId("lab")

    @Test
    fun `lifecycle events and settings changes share one timeline`() = runTest {
        val lifecycle: SecurityLog = log
        val audit: SecurityAuditLog = log
        lifecycle.record(SecurityEvent(Fixtures.Now, SecurityEventKind.CLUSTER_IMPORTED, lab, "context lab"))
        time.advanceBy(5.seconds)
        audit.record(lab, SecuritySettingChange.EnvironmentChange(Environment.PRODUCTION, Environment.LAB))
        audit.record(lab, SecuritySettingChange.WritePolicyChange(WritePolicy.WRITE_WINDOW, WritePolicy.OPEN))

        val entries = log.newest(10).first()
        assertEquals(listOf("WRITE_POLICY", "ENVIRONMENT", "CLUSTER_IMPORTED"), entries.map { it.kind })
        assertEquals("PRODUCTION -> LAB", entries[1].detail)
        assertEquals(SecurityLogEntry.Source.SETTINGS, entries[1].source)
        assertEquals(Fixtures.Now + 5.seconds, entries[1].at)
        assertEquals(SecurityLogEntry.Source.LIFECYCLE, entries[2].source)
        assertEquals(lab, entries[2].cluster)
    }

    @Test
    fun `entries outlive their cluster and cannot be changed`() = runTest {
        log.record(SecurityEvent(Fixtures.Now, SecurityEventKind.CLUSTER_REMOVED, ClusterId("gone"), "homelab"))
        db.assertRejected("UPDATE security_log SET detail = 'nothing happened'")
        assertEquals("homelab", log.newest(1).first().single().detail)
    }

    @Test
    fun `only the newest entries beyond the retention are kept`() = runTest {
        repeat(5) { log.record(SecurityEvent(Fixtures.Now, SecurityEventKind.CA_PINNED, lab, "pin $it")) }
        assertEquals(listOf("pin 4", "pin 3", "pin 2"), log.newest(10).first().map { it.detail })
    }
}
