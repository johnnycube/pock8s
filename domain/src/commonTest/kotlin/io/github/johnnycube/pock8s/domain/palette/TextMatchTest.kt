package io.github.johnnycube.pock8s.domain.palette

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextMatchTest {
    @Test
    fun aPrefixHighlightsTheStart() {
        assertEquals(TextMatch(MatchTier.PREFIX, listOf(0..2)), TextMatch.of("kub", "kube-system"))
        assertEquals(TextMatch(MatchTier.PREFIX, listOf(0..2)), TextMatch.of("KUB", "kube-system"))
    }

    @Test
    fun aSubstringHighlightsWhereItIs() {
        assertEquals(TextMatch(MatchTier.SUBSTRING, listOf(5..10), score = 5), TextMatch.of("system", "kube-system"))
    }

    @Test
    fun aFuzzyMatchTakesTheCharactersInOrder() {
        assertEquals(TextMatch(MatchTier.FUZZY, listOf(0..0, 5..7), score = 7), TextMatch.of("ksys", "kube-system"))
        assertNull(TextMatch.of("syk", "kube-system"))
        assertNull(TextMatch.of("payments", "kube-system"))
    }

    @Test
    fun anEmptyQueryMatchesEverythingAndHighlightsNothing() {
        assertEquals(TextMatch(MatchTier.PREFIX, emptyList()), TextMatch.of("", "default"))
    }
}
