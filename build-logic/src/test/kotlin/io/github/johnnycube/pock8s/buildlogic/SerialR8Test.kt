package io.github.johnnycube.pock8s.buildlogic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SerialR8Test {
    @Test
    fun `the two R8 runs in turn pass`() {
        val planned = mapOf(
            "assembleRelease" to emptySet(),
            SerialR8.RELEASE to emptySet(),
            SerialR8.MINIFIED to setOf(SerialR8.RELEASE, "compileMinifiedKotlin"),
        )
        assertNull(SerialR8.problem(planned))
    }

    @Test
    fun `one R8 run alone needs no order`() {
        assertNull(SerialR8.problem(mapOf(SerialR8.RELEASE to emptySet())))
        assertNull(SerialR8.problem(mapOf(SerialR8.MINIFIED to emptySet())))
        assertNull(SerialR8.problem(mapOf("assembleDebug" to emptySet())))
    }

    @Test
    fun `two R8 runs without the order fail`() {
        val problem = SerialR8.problem(mapOf(SerialR8.RELEASE to emptySet(), SerialR8.MINIFIED to emptySet()))
        assertEquals(
            "minifyMinifiedWithR8 may run beside minifyReleaseWithR8: it must run after it, so the two R8 runs never " +
                "share the memory of CI's daemon.",
            problem,
        )
    }

    @Test
    fun `the order the wrong way round fails`() {
        val planned = mapOf(SerialR8.RELEASE to setOf(SerialR8.MINIFIED), SerialR8.MINIFIED to emptySet())
        assertNotNull(SerialR8.problem(planned))
    }

    @Test
    fun `R8 tasks under names the order does not know fail`() {
        val planned = mapOf(
            "minifyReleaseWithR8Full" to emptySet(),
            "minifyMinifiedWithR8Full" to setOf("minifyReleaseWithR8Full"),
        )
        val problem = assertNotNull(SerialR8.problem(planned))
        assertTrue("minifyMinifiedWithR8Full, minifyReleaseWithR8Full" in problem, problem)
    }

    @Test
    fun `a third R8 run fails`() {
        val planned = mapOf(
            SerialR8.RELEASE to emptySet(),
            SerialR8.MINIFIED to setOf(SerialR8.RELEASE),
            "minifyBenchmarkWithR8" to emptySet(),
        )
        assertNotNull(SerialR8.problem(planned))
    }
}
