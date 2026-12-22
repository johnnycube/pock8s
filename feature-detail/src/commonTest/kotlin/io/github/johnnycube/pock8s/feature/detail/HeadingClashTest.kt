package io.github.johnnycube.pock8s.feature.detail

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A3 review: a descriptor's heading that only looks like an app section still says whose it is (M6-4 makes it real). */
class HeadingClashTest {
    private val app = setOf("Health", "Metadata", "Labels", "Conditions", "Status", "Relations").mapTo(HashSet(), HeadingClash::skeleton)

    private fun marked(heading: String, fromUser: Boolean = false) = HeadingClash.clashes(heading, app, fromUser)

    @Test
    fun theAppsOwnSpellingIsMarkedInAnyCase() {
        assertTrue(marked("Status"))
        assertTrue(marked(" status "))
        assertTrue(marked("STATUS"))
    }

    @Test
    fun lookAlikesFromOtherScriptsAreMarked() {
        assertTrue(marked("St\u0430tus")) // Cyrillic а
        assertTrue(marked("\u0421onditions")) // Cyrillic С
        assertTrue(marked("H\u0435alth")) // Cyrillic е
        assertTrue(marked("Met\u03b1data")) // Greek α
        assertTrue(marked("\uFF33\uFF54\uFF41\uFF54\uFF55\uFF53")) // full width
    }

    @Test
    fun latinLookAlikesAndInvisibleCharactersAreMarked() {
        assertTrue(marked("LabeIs")) // capital I for l
        assertTrue(marked("Labe1s"))
        assertTrue(marked("Stat\u200Bus")) // zero-width space
        assertTrue(marked("Sta tus"))
        assertTrue(marked("Relatlons"))
        assertTrue(marked("Sta\u0301tus")) // a combining accent
        assertTrue(marked("Stat\u200Dus")) // zero-width joiner
    }

    @Test
    fun ordinaryNamesAreNot() {
        assertFalse(marked("Storage"))
        assertFalse(marked("Statuses"))
        assertFalse(marked("Storage (fast)", fromUser = true))
        assertFalse(marked("Source", fromUser = true))
    }

    /** No fold knows every look-alike: a user's heading in letters outside Latin is marked whatever it spells. */
    @Test
    fun aUsersHeadingOutsideLatinIsAlwaysMarked() {
        assertTrue(marked("\u039c\u03b5\u03c4\u03b1", fromUser = true))
        assertTrue(marked("\u30b9\u30c6\u30fc\u30bf\u30b9", fromUser = true))
        assertTrue(marked("\uD835\uDC12tatus", fromUser = true)) // mathematical bold S
        assertFalse(marked("\u039c\u03b5\u03c4\u03b1"))
    }

    /** Review item 5: punctuation around an app title does not hide it. */
    @Test
    fun punctuationDoesNotHideAnAppTitle() {
        assertTrue(marked("Status:"))
        assertTrue(marked("(Status)"))
        assertTrue(marked("Status."))
        assertTrue(marked("- Labels -"))
        assertTrue(marked("Relat\u0131ons")) // dotless i
        assertTrue(marked("Statu\u017F")) // long s
    }

    /** Review item 5: a user's heading is plain only in printable ASCII; an accent that hides at a glance is marked. */
    @Test
    fun aUsersHeadingIsPlainOnlyInAscii() {
        assertTrue(marked("St\u00e0tus", fromUser = true))
        assertTrue(marked("Relat\u0131ons", fromUser = true))
        assertTrue(marked("Statu\u017F", fromUser = true))
        assertTrue(marked("Donn\u00e9es", fromUser = true))
        assertFalse(marked("St\u00e0tus"))
        assertFalse(marked("Storage", fromUser = true))
    }
}
