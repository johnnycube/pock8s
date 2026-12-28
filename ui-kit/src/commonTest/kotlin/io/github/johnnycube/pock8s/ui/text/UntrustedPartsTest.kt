package io.github.johnnycube.pock8s.ui.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What several values on one line do where they do not all fit: names shrink, everything else is there whole or not at all. */
class UntrustedPartsTest {
    private fun widths(width: Int, vararg parts: Pair<Int, Boolean>) =
        partWidths(parts.map { it.first }, parts.map { it.second }, width, dots = 10, least = 40).widths

    @Test
    fun whatFitsKeepsItsWidth() = assertEquals(listOf(50, 200, 30), widths(280, 50 to true, 200 to false, 30 to true))

    /** `18 (2m ago) · 2d`: the age is left out from the end, with room for the ellipsis that says so. */
    @Test
    fun aTimeIsLeftOutAndNeverCut() {
        assertEquals(listOf(100), widths(129, 100 to true, 30 to true))
        assertEquals(emptyList(), widths(99, 100 to true, 30 to true))
        assertEquals(emptyList(), widths(99, 100 to true))
    }

    /** `17 (5m31s ago) · 2d`: before the restarts are left out, their count stands alone, and the ellipsis says that more is there. */
    @Test
    fun aCountGivesUpItsTimeBeforeItIsLeftOut() {
        fun line(width: Int, vararg natural: Int): PartWidths {
            val short = natural.map { wanted -> 20.takeIf { wanted == 100 } }
            return partWidths(natural.toList(), natural.map { true }, width, dots = 10, least = 40, short)
        }
        assertEquals(PartWidths(listOf(100, 30)), line(130, 100, 30))
        assertEquals(PartWidths(listOf(100)), line(129, 100, 30), "the time goes only when the whole value has no room")
        assertEquals(PartWidths(listOf(20), lastShort = true), line(109, 100, 30))
        assertEquals(PartWidths(listOf(20), lastShort = true), line(30, 100, 30))
        assertEquals(PartWidths(emptyList()), line(29, 100, 30))
        assertEquals(PartWidths(listOf(30, 20), lastShort = true), line(129, 30, 100), "after another value, and as the last one")
    }

    /** `CrashLoopBackOff · 17 …`: the count is drawn from its shorter form, and the ellipsis follows it. */
    @Test
    fun theShorterFormIsTheOneDrawnAndAnEllipsisFollowsIt() {
        // Three parts at 0 to 2, the shorter form of the second at 3, the ellipsis at 4.
        val shortAt = listOf(null, 3, null)
        assertEquals(listOf(0, 1, 2), PartWidths(listOf(50, 100, 30)).drawn(shortAt, parts = 3, dots = 4))
        assertEquals(listOf(0, 3, 4), PartWidths(listOf(50, 20), lastShort = true).drawn(shortAt, parts = 3, dots = 4))
        assertEquals(listOf(0, 1, 4), PartWidths(listOf(50, 100)).drawn(shortAt, parts = 3, dots = 4), "whole, the next one left out")
        assertEquals(listOf(0, 4), PartWidths(listOf(50)).drawn(shortAt, parts = 3, dots = 4))
        assertEquals(listOf(4), PartWidths(emptyList()).drawn(shortAt, parts = 3, dots = 4))
        // The last part alone in its shorter form: nothing is left out but its time, and the ellipsis says that.
        assertEquals(listOf(0, 2, 3), PartWidths(listOf(50, 20), lastShort = true).drawn(listOf(null, 2), parts = 2, dots = 3))
    }

    @Test
    fun onlyACountWithItsTimeHasAShorterForm() {
        assertEquals("17", withoutItsTime("17 (5m31s ago)"))
        listOf("17", "5m31s", "(5m ago)", "1a (5m ago)", "api (5m ago)", "17 (5m)", "").forEach {
            assertEquals(null, withoutItsTime(it), it)
        }
    }

    @Test
    fun aNameGivesWayBeforeTheTimesAroundIt() {
        assertEquals(listOf(50, 70, 30), widths(150, 50 to true, 200 to false, 30 to true))
        assertEquals(listOf(50, 50), widths(110, 50 to true, 200 to false, 30 to true), "too short a name: the time after it goes")
        assertEquals(listOf(50), widths(80, 50 to true, 200 to false, 30 to true))
    }

    @Test
    fun namesShareWhatIsLeftAndAShortOneTakesOnlyWhatItNeeds() {
        assertEquals(listOf(50, 150), widths(200, 50 to false, 300 to false))
        assertEquals(listOf(100, 100), widths(200, 200 to false, 300 to false))
        assertEquals(listOf(99), widths(99, 200 to false))
    }

    @Test
    fun timesCountsAndShortWordsAreWholeAndNamesAreNot() {
        listOf("18 (2m ago)", "100 (12m30s ago)", "2027-12-14T16:26:05Z", "True", "2d", "0/1", "10.0.0.1").forEach {
            assertTrue(isWhole(it), it)
        }
        listOf("system:serviceaccount:cert-manager", "registry.example.com/api:1.4.2", "Back-off restarting failed container")
            .forEach { assertFalse(isWhole(it), it) }
    }
}
