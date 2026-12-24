package io.github.johnnycube.pock8s.ui.list

import kotlin.test.Test
import kotlin.test.assertEquals

class LazyKeysTest {
    @Test
    fun aRepeatedNameCarriesHowOftenItCameBefore() {
        assertEquals(listOf("c:0:a", "c:0:b", "c:1:a", "c:2:a"), lazyKeys("c", listOf("a", "b", "a", "a")))
    }

    /** A name of the cluster that looks like a key of another row is still a key of its own. */
    @Test
    fun aCraftedNameNeverMeetsAnotherKey() {
        val keys = lazyKeys("c", listOf("a", "a", "1:a", "0:a", "c:1:a", "", ""))
        assertEquals(keys.size, keys.toSet().size, "$keys")
    }

    @Test
    fun aRowKeepsItsKeyWhenOthersComeOrGo() {
        assertEquals("c:0:b", lazyKeys("c", listOf("a", "b")).last())
        assertEquals("c:0:b", lazyKeys("c", listOf("b")).last())
    }
}
