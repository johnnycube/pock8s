package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test

/**
 * vttest, menu 1 "Test of cursor movements", at 80 by 24. Each test sends what vttest sends and compares the screen
 * with what vttest asks the user to check.
 */
class VttestCursorMovementTest {
    @Test
    fun `a box of E's inside a border of stars and pluses`() {
        val terminal = Terminal(80, 24)
        val out = StringBuilder()
        val innerLeft = 10
        val innerRight = 71
        out.append(DECALN)
        out.append(cup(9, innerLeft)).append(ed(1))
        out.append(cup(18, 60)).append(ed(0)).append(el(1))
        out.append(cup(9, innerRight)).append(el(0))
        for (row in 10..16) {
            out.append(cup(row, innerLeft)).append(el(1))
            out.append(cup(row, innerRight)).append(el(0))
        }
        out.append(cup(17, 30)).append(el(2))
        for (column in 1..80) {
            out.append(hvp(24, column)).append("*")
            out.append(hvp(1, column)).append("*")
        }
        out.append(cup(2, 2))
        for (row in 2..23) out.append("+").append(cub(1)).append(IND)
        out.append(cup(23, 79))
        for (row in 23 downTo 2) out.append("+").append(cub(1)).append(RI)
        out.append(cup(2, 1))
        for (row in 2..23) {
            out.append("*").append(cup(row, 80)).append("*").append(cub(10))
            out.append(if (row < 10) NEL else tty("\n"))
        }
        out.append(cup(2, 10)).append(cub(42)).append(cuf(2))
        for (column in 3..78) out.append("+").append(cuf(0)).append(cub(2)).append(cuf(1))
        out.append(cup(23, 70)).append(cuf(42)).append(cub(2))
        for (column in 78 downTo 3) out.append("+").append(cub(1)).append(cuf(1)).append(cub(0)).append("\b")
        out.append(cup(1, 1)).append(cuu(10)).append(cuu(1)).append(cuu(0))
        out.append(cup(24, 80)).append(cud(10)).append(cud(1)).append(cud(0))
        out.append(cup(10, 2 + innerLeft))
        for (row in 10..15) {
            for (column in 2 + innerLeft..innerRight - 2) out.append(" ")
            out.append(cud(1)).append(cub(58))
        }
        out.append(cuu(5)).append(cuf(1))
        out.append("The screen should have a box")
        out.append(cup(12, 13)).append("of E's inside a border of")
        out.append(cup(13, 13)).append("*'s and +'s.")
        terminal.write(out.toString())

        terminal.assertScreen(
            """
            |********************************************************************************
            |*++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+        EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE        +*
            |*+        E                                                          E        +*
            |*+        E The screen should have a box                             E        +*
            |*+        E of E's inside a border of                                E        +*
            |*+        E *'s and +'s.                                             E        +*
            |*+        E                                                          E        +*
            |*+        E                                                          E        +*
            |*+        EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE        +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*+                                                                            +*
            |*++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++++*
            |********************************************************************************
            """,
        )
        terminal.checkInvariants()
    }

    @Test
    fun `autowrap mixing control and print characters keeps the letters in order on both margins`() {
        val terminal = Terminal(80, 24)
        val columns = 80
        val region = 24 - 6
        val out = StringBuilder()
        out.append(cup(1, 1)).append(ed(2))
        out.append(tty("Test of autowrap, mixing control and print characters.\n"))
        out.append(tty("The left/right margins should have letters in order:\n"))
        out.append(decstbm(3, region + 3)).append(decset(6))
        for (i in 0 until 26) {
            val left = 'A' + i
            val right = 'a' + i
            when (i % 4) {
                0 -> {
                    out.append(cup(region + 1, 1)).append(left)
                    out.append(cup(region + 1, columns)).append(right)
                    out.append(tty("\n"))
                }
                1 -> {
                    out.append(cup(region, columns)).append(right - 1).append(left)
                    out.append(cup(region + 1, columns)).append(left).append("\b ").append(right)
                    out.append(tty("\n"))
                }
                2 -> {
                    out.append(cup(region + 1, columns)).append(left).append("\b\b\t\t").append(right)
                    out.append(cup(region + 1, 2)).append("\b").append(left).append(tty("\n"))
                }
                else -> {
                    out.append(cup(region + 1, columns)).append(tty("\n"))
                    out.append(cup(region, 1)).append(left)
                    out.append(cup(region, columns)).append(right)
                }
            }
        }
        out.append(decrst(6)).append(decstbm(0, 0)).append(cup(22, 1))
        terminal.write(out.toString())

        terminal.assertScreen(
            """
            |Test of autowrap, mixing control and print characters.
            |The left/right margins should have letters in order:
            |I                                                                              i
            |J                                                                              j
            |K                                                                              k
            |L                                                                              l
            |M                                                                              m
            |N                                                                              n
            |O                                                                              o
            |P                                                                              p
            |Q                                                                              q
            |R                                                                              r
            |S                                                                              s
            |T                                                                              t
            |U                                                                              u
            |V                                                                              v
            |W                                                                              w
            |X                                                                              x
            |Y                                                                              y
            |Z                                                                              z
            |
            |
            |
            |
            """,
        )
        terminal.checkInvariants()
    }

    @Test
    fun `cursor control characters inside sequences act and the sequence goes on`() {
        val terminal = Terminal(80, 24)
        val out = StringBuilder()
        out.append(tty("A B C D E F G H I\n"))
        for (i in 1 until 10) out.append('@' + i).append("${CSI}2\bC")
        out.append(tty("\n"))
        out.append("A ")
        for (i in 2 until 10) out.append("$CSI\r${2 * i - 2}C").append('@' + i)
        out.append(tty("\n"))
        out.append("${CSI}20l")
        for (i in 1 until 10) out.append('@' + i).append(" ").append("${CSI}1\u000bA")
        out.append(tty("\n"))
        terminal.write(out.toString())

        terminal.assertScreen(
            """
            |A B C D E F G H I
            |A B C D E F G H I
            |A B C D E F G H I
            |A B C D E F G H I
            """,
        )
    }

    @Test
    fun `leading zeros in parameters are read as numbers`() {
        val terminal = Terminal(80, 24)
        val sentence = "This is a correct sentence"
        val out = StringBuilder()
        for ((index, char) in sentence.withIndex()) out.append("${CSI}00000000004;00000000${index + 1}H").append(char)
        terminal.write(out.toString())

        terminal.assertScreen(
            """
            |
            |
            |
            |This is a correct sentence
            """,
        )
    }
}
