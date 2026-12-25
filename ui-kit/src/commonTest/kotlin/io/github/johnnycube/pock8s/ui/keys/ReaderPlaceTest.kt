package io.github.johnnycube.pock8s.ui.keys

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderPlaceTest {
    private val place = ReaderPlace()

    @Test
    fun theTagIsKeptUntilTheReaderLeaves() {
        assertNull(place.tag)
        place.at("log:7")
        assertEquals("log:7", place.tag)
        place.at("log:8")
        assertEquals("log:8", place.tag)
        place.left()
        assertNull(place.tag)
    }

    /** A control without a tag is a place too, but one without a name: the tag of the last control must not stay. */
    @Test
    fun aControlWithoutATagLeavesNoTagBehind() {
        place.at("log:7")
        place.at(null)
        assertNull(place.tag)
    }

    @Test
    fun withoutAnAppNothingIsBroughtBack() {
        assertNull(place.mark())
        assertFalse(place.bring("anything"))
    }

    @Test
    fun theAppSaysWhereTheReaderIsAndBringsItBack() {
        val brought = mutableListOf<Any>()
        place.mark = { "here" }
        place.bring = { brought.add(it) }
        assertTrue(place.bring(checkNotNull(place.mark())))
        assertEquals(listOf<Any>("here"), brought)
    }
}
