package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/** vttest, menu 8 "Test of VT102 features": insert and delete line and character, insert mode, erase character. */
class VttestInsertDeleteTest {
    private fun filled(columns: Int, rows: Int): Terminal {
        val terminal = Terminal(columns, rows)
        for (row in 0 until rows) terminal.write(cup(row + 1, 1) + ('A' + row).toString().repeat(columns))
        return terminal
    }

    @Test
    fun `insert line pushes lines down to the bottom margin and delete line pulls them up`() {
        val terminal = filled(10, 5)
        terminal.write(cup(2, 5) + "${CSI}2L")
        assertEquals(0, terminal.cursorColumn, "IL moves to the left margin")
        terminal.assertScreen(
            """
            |AAAAAAAAAA
            |
            |
            |BBBBBBBBBB
            |CCCCCCCCCC
            """,
        )
        terminal.write("${CSI}M")
        terminal.assertScreen(
            """
            |AAAAAAAAAA
            |
            |BBBBBBBBBB
            |CCCCCCCCCC
            """,
        )
    }

    @Test
    fun `the accordion stays inside the scroll region`() {
        val terminal = filled(10, 6)
        terminal.write(decstbm(2, 5) + cup(3, 1))
        terminal.write("${CSI}L" + cup(2, 1) + "${CSI}2M")
        terminal.assertScreen(
            """
            |AAAAAAAAAA
            |CCCCCCCCCC
            |DDDDDDDDDD
            |
            |
            |FFFFFFFFFF
            """,
        )
        terminal.write(cup(6, 1) + "${CSI}L")
        assertEquals("FFFFFFFFFF", terminal.line(5).toText(), "IL outside the region does nothing")
    }

    @Test
    fun `insert and delete character shift the rest of the line`() {
        val terminal = Terminal(10, 2)
        terminal.write("ABCDEFGHIJ" + cup(1, 3) + "${CSI}2@")
        assertEquals("AB  CDEFGH", terminal.line(0).toText())
        terminal.write(cup(1, 1) + "${CSI}3P")
        assertEquals(" CDEFGH", terminal.line(0).toText())
        terminal.write("${CSI}99P")
        assertEquals("", terminal.line(0).toText())
    }

    @Test
    fun `insert mode pushes text right and loses it at the margin`() {
        val terminal = Terminal(10, 2)
        terminal.write("ABCDEFGH" + cup(1, 3) + "${CSI}4h" + "xyz" + "${CSI}4l" + "!")
        assertEquals("ABxyz!DEFG", terminal.line(0).toText())
    }

    @Test
    fun `erase character blanks without shifting`() {
        val terminal = Terminal(10, 2)
        terminal.write("ABCDEFGHIJ" + cup(1, 3) + "${CSI}3X")
        assertEquals("AB   FGHIJ", terminal.line(0).toText())
    }

    @Test
    fun `erase in line and display work from to and around the cursor`() {
        val terminal = filled(6, 4)
        terminal.write(cup(2, 3) + el(0) + cup(3, 3) + el(1) + cup(4, 3) + el(2))
        terminal.assertScreen(
            """
            |AAAAAA
            |BB
            |   CCC
            """,
        )
        val other = filled(6, 4)
        other.write(cup(2, 3) + ed(1))
        other.assertScreen(
            """
            |
            |   BBB
            |CCCCCC
            |DDDDDD
            """,
        )
        other.write(cup(3, 4) + ed(0))
        other.assertScreen(
            """
            |
            |   BBB
            |CCC
            """,
        )
    }

    @Test
    fun `scroll up and down move the region not the cursor`() {
        val terminal = filled(4, 4)
        terminal.write(cup(2, 2) + "${CSI}S")
        assertEquals(listOf("BBBB", "CCCC", "DDDD", ""), (0 until 4).map { terminal.line(it).toText() })
        terminal.write("${CSI}2T")
        assertEquals(listOf("", "", "BBBB", "CCCC"), (0 until 4).map { terminal.line(it).toText() })
        assertEquals(1, terminal.cursorRow)
        assertEquals(1, terminal.cursorColumn)
    }

    @Test
    fun `repeat prints the last character again bounded by the line`() {
        val terminal = Terminal(10, 3)
        terminal.write("ab${CSI}3b")
        assertEquals("abbbb", terminal.line(0).toText())
        terminal.write("${CSI}65535b")
        terminal.checkInvariants()
    }
}
