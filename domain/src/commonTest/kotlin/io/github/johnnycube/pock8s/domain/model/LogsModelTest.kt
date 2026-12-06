package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogsModelTest {
    @Test
    fun ansiColourAndCursorSequencesAreStripped() {
        assertEquals("ERROR disk full", LogText.clean("\u001B[1;31mERROR\u001B[0m disk full"))
        assertEquals("50%", LogText.clean("\u001B[2K\u001B[1G50%"))
        assertEquals("plain", LogText.clean("plain"))
    }

    @Test
    fun terminalTitleSequencesAreStrippedToo() {
        assertEquals("after", LogText.clean("\u001B]0;pwned\u0007after"))
        assertEquals("after", LogText.clean("\u001B]2;title\u001B\\after"))
    }

    @Test
    fun tabsBecomeSpacesAndATrailingCarriageReturnGoes() {
        assertEquals("    at com.example.Main", LogText.clean("\tat com.example.Main"))
        assertEquals("windows line", LogText.clean("windows line\r"))
    }

    @Test
    fun otherControlCharactersStayForTheUntrustedRendererToShow() {
        assertEquals("bell\u0007 and \u0000", LogText.clean("bell\u0007 and \u0000"))
        assertEquals("cut\u001B", LogText.clean("cut\u001B"))
        assertEquals("mid\rline", LogText.clean("mid\rline"))
    }

    @Test
    fun targetsComeFromPodsAndWorkloadsOnly() {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(LogTarget.Pod(pod), LogTarget.of(pod))
        assertEquals(LogTarget.Container(pod, "api"), LogTarget.of(pod, "api"))
        val job = ObjectRef(GroupKind.JOB, "shop", "migrate")
        assertEquals(LogTarget.Workload(job), LogTarget.of(job))
        assertNull(LogTarget.of(ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")))
        assertNull(LogTarget.of(ObjectRef(GroupKind.POD, null, "odd")))
        assertEquals("shop", LogTarget.of(job)?.namespace)
    }

    @Test
    fun failuresOfTheGatewayMapToLogFailures() {
        val forbidden = KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop")
        assertEquals(LogFailure.Forbidden(forbidden), LogFailure.of(forbidden))
        assertEquals(LogFailure.NotFound, LogFailure.of(KubeFailure.NotFound(null)))
        assertEquals(LogFailure.ConnectionLost(KubeFailure.Timeout), LogFailure.of(KubeFailure.Timeout))
        assertEquals(LogFailure.Other(KubeFailure.Unauthorized), LogFailure.of(KubeFailure.Unauthorized))
        assertEquals("get on pods/log", LogFailure.LOG_ACCESS.describe())
    }
}
