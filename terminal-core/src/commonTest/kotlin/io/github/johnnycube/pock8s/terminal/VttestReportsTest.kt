package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/** vttest, menu 6 "Test of terminal reports": device attributes, status, cursor position, terminal parameters. */
class VttestReportsTest {
    private val host = RecordingHost()
    private val terminal = Terminal(80, 24, host = host)

    @Test
    fun `primary device attributes name a VT100 with advanced video`() {
        terminal.write("${CSI}c${CSI}0c")
        assertEquals(listOf("$CSI?1;2c", "$CSI?1;2c"), host.replies)
    }

    @Test
    fun `secondary device attributes answer without a version`() {
        terminal.write("$CSI>c")
        assertEquals(listOf("$CSI>0;0;0c"), host.replies)
    }

    @Test
    fun `tertiary device attributes are not answered they would carry a unit id`() {
        terminal.write("$CSI=c")
        assertEquals(emptyList(), host.replies)
    }

    @Test
    fun `device status is always ok`() {
        terminal.write("${CSI}5n")
        assertEquals(listOf("${CSI}0n"), host.replies)
    }

    @Test
    fun `cursor position reports are one-based also in the DEC form`() {
        terminal.write(cup(3, 10) + "${CSI}6n" + "${CSI}?6n")
        assertEquals(listOf("${CSI}3;10R", "$CSI?3;10R"), host.replies)
    }

    @Test
    fun `the cursor position after a pending wrap is the last column`() {
        terminal.write(cup(1, 79) + "ab" + "${CSI}6n")
        assertEquals(listOf("${CSI}1;80R"), host.replies)
    }

    @Test
    fun `terminal parameters are reported solicited and unsolicited`() {
        terminal.write("${CSI}0x${CSI}1x${CSI}2x")
        assertEquals(listOf("${CSI}2;1;1;112;112;1;0x", "${CSI}3;1;1;112;112;1;0x"), host.replies)
    }

    @Test
    fun `unknown status requests are not answered`() {
        terminal.write("${CSI}15n${CSI}?15n${CSI}99n")
        assertEquals(emptyList(), host.replies)
    }
}
