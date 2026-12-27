package io.github.johnnycube.pock8s.feature.terminal

import java.awt.Font
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Holds the terminal's own lines to the names Unicode gives them, and the fixtures to what no system font draws. */
class CellDrawingNamesTest {
    @Test
    fun theArmsAreThoseOfTheUnicodeNames() {
        for (code in FIRST_BOX until FIRST_BLOCK) {
            val name = Character.getName(code)
            assertContentEquals(armsOfName(name), armsOf(code), name)
        }
    }

    /** "BOX DRAWINGS DOWN LIGHT AND RIGHT HEAVY", or a weight before the directions it holds for. */
    private fun armsOfName(name: String): IntArray {
        val arms = IntArray(4)
        if ("ARC" in name || "DIAGONAL" in name) return arms
        var weight = NONE
        // "DOUBLE DASH" counts dashes, it is no weight.
        name.removePrefix("BOX DRAWINGS ").replace("DOUBLE DASH", "DASH").split(" AND ").forEach { part ->
            val words = part.split(' ')
            weight = words.firstNotNullOfOrNull { WEIGHTS[it] } ?: weight
            words.flatMap { SIDES[it].orEmpty() }.forEach { arms[it] = weight }
        }
        return arms
    }

    /** A character neither the bundled font nor the terminal draws comes from a system font, and the golden fails elsewhere. */
    @Test
    fun theGoldensNeedNoSystemFont() {
        val path = "composeResources/io.github.johnnycube.pock8s.ui.resources/font/atkinson_mono_regular.ttf"
        val font = assertNotNull(javaClass.classLoader.getResourceAsStream(path), path).use { Font.createFont(Font.TRUETYPE_FONT, it) }
        val frames = listOf<(Int, Int) -> TerminalFrame>(
            TerminalFixtures::shell,
            TerminalFixtures::vi,
            TerminalFixtures::colours,
            TerminalFixtures::drawings,
        )
        val foreign = frames.flatMap { frame -> frame(80, 40).lines }.flatMap { it.codes.toList() }.distinct()
            .filter { it != 0 && !isDrawnByCell(it) && !font.canDisplay(it) }
        assertEquals(emptyList(), foreign.map { "U+%04X".format(it) })
    }

    private companion object {
        val WEIGHTS = mapOf("LIGHT" to LIGHT, "SINGLE" to LIGHT, "HEAVY" to HEAVY, "DOUBLE" to DOUBLE)
        val SIDES = mapOf(
            "LEFT" to listOf(LEFT),
            "UP" to listOf(UP),
            "RIGHT" to listOf(RIGHT),
            "DOWN" to listOf(DOWN),
            "HORIZONTAL" to listOf(LEFT, RIGHT),
            "VERTICAL" to listOf(UP, DOWN),
        )
    }
}
