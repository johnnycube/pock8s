package io.github.johnnycube.pock8s.feature.terminal

import io.github.johnnycube.pock8s.ui.speech.Announcer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a screen reader hears of a program's output, on real frames of the terminal. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutputSpeechTest {
    private class Session(scope: TestScope, columns: Int = 40, rows: Int = 10) {
        val engine = TerminalEngine(columns, rows, UnconfinedTestDispatcher(scope.testScheduler))
        val speech = OutputSpeech()

        /** The program prints [text] and rests; what is said of it. */
        suspend fun printed(text: String, typed: Boolean = false): Said? {
            if (typed) speech.typed()
            engine.feed(text.encodeToByteArray())
            return rested()
        }

        fun rested(): Said? {
            speech.arrived()
            return speech.rested(engine.frame.value)
        }
    }

    private fun session(columns: Int = 40, rows: Int = 10, test: suspend Session.() -> Unit) = runTest {
        val session = Session(this, columns, rows)
        assertNull(session.printed("$ "), "the shell's first prompt")
        session.test()
    }

    @Test
    fun aCommandsOutputIsSaidWithoutTheLineThatWasTyped() = session {
        assertNull(printed("echo hello", typed = true))
        assertEquals(Said.Lines(2, listOf("hello", "$")), printed("\r\nhello\r\n$ ", typed = true))
        assertNull(printed(""), "once")
    }

    @Test
    fun moreThanFourLinesSayTheirCountAndTheLastFour() = session {
        val said = printed("seq 36\r\n" + (1..36).joinToString("") { "$it\r\n" } + "$ ", typed = true)
        assertEquals(Said.Lines(37, listOf("34", "35", "36", "$")), said)
    }

    @Test
    fun aBlankLineIsNotSaidAndNotCounted() = session {
        assertEquals(Said.Lines(2, listOf("one", "two")), printed("\r\none\r\n\r\ntwo"))
    }

    @Test
    fun aLongLineIsCutToTheBound() = session(columns = 200) {
        val said = assertIs<Said.Lines>(printed("\r\n" + "a".repeat(190) + "\r\n" + "b".repeat(190) + "\r\nend"))
        assertTrue(said.last.sumOf { it.length } <= 300, "${said.last.map { it.length }}")
        assertEquals("end", said.last.last())
        assertTrue(said.last.first().endsWith("…"))
        assertEquals(3, said.count)
    }

    @Test
    fun columnsOfATableTakeNoRoom() = session {
        assertEquals(Said.Lines(1, listOf("NAME READY")), printed("\r\nNAME        READY"))
    }

    @Test
    fun typingOnTheSameLineSaysNothing() = session {
        assertNull(printed("l", typed = true))
        assertNull(printed("s", typed = true))
    }

    /** At the edge bash prints a blank to make the terminal wrap the line, and the `sh` of BusyBox feeds a line itself. */
    @Test
    fun aTypedLineThatWrapsIsNotSaid() = SHELLS_AT_THE_EDGE.forEach { edge ->
        session {
            assertNull(printed(FULL_ROW + edge + "secret", typed = true), "a pause while typing")
            assertNull(printed(" -o name", typed = true), "typed on in the second row")
            assertEquals(Said.Lines(2, listOf("done", "$")), printed("\r\ndone\r\n$ ", typed = true))
        }
    }

    @Test
    fun theWrappedRestOfACommandIsNotSaidWithItsOutput() = SHELLS_AT_THE_EDGE.forEach { edge ->
        session {
            val command = FULL_ROW + edge + "b".repeat(40) + edge + "secret"
            assertEquals(Said.Lines(2, listOf("done", "$")), printed("$command\r\ndone\r\n$ ", typed = true))
        }
    }

    /** A pasted token can be longer than the screen: its first row is out of view when the output rests. */
    @Test
    fun aTypedLineLongerThanTheScreenIsNotSaid() = SHELLS_AT_THE_EDGE.forEach { edge ->
        session(rows = 4) {
            val command = FULL_ROW + (1..8).joinToString("") { edge + "b".repeat(40) } + edge + "secret"
            assertNull(printed(command, typed = true))
            assertEquals(Said.Lines(2, listOf("done", "$")), printed("\r\ndone\r\n$ ", typed = true))
        }
        session(rows = 4) {
            val command = FULL_ROW + (1..8).joinToString("") { edge + "b".repeat(40) } + edge + "secret"
            assertEquals(Said.Lines(2, listOf("done", "$")), printed("$command\r\ndone\r\n$ ", typed = true))
        }
    }

    @Test
    fun aLineOfOutputThatWrapsIsSaidWhole() = session {
        val said = printed("cat a\r\n" + "a".repeat(40) + "end\r\n$ ", typed = true)
        assertEquals(Said.Lines(3, listOf("a".repeat(40), "end", "$")), said)
    }

    @Test
    fun aPromptWithoutALineBreakIsSaidWhenNothingWasTyped() = session {
        assertEquals(Said.Lines(1, listOf("Password:")), printed("\rPassword: "))
        assertEquals(Said.Lines(1, listOf("Copied 50 %")), printed("\rCopied 50 %"))
    }

    /** A program that pauses between its lines leaves the cursor on a blank one: what comes there is new. */
    @Test
    fun aLineOnTheRowTheCursorRestedOnIsSaid() = session {
        assertNull(printed("sleep 2; echo a; sleep 2; echo b\r\n", typed = true))
        assertEquals(Said.Lines(1, listOf("a")), printed("a\r\n"))
        assertEquals(Said.Lines(2, listOf("b", "$")), printed("b\r\n$ "))
    }

    /** The echo of a key can come after the output before it rested. */
    @Test
    fun aKeyTypedWhileTheOutputRestsIsNotSaid() = session {
        printed("ls", typed = true)
        engine.feed("\r\na.txt\r\n$ ".encodeToByteArray())
        speech.arrived()
        speech.typed()
        assertEquals(Said.Lines(2, listOf("a.txt", "$")), speech.rested(engine.frame.value))
        assertNull(printed("l"))
    }

    @Test
    fun aFullScreenProgramSaysSoOnceAndNothingOfItsScreen() = session {
        assertEquals(Said.FullScreen, printed("\u001b[?1049h\u001b[Hapiv1\r\nkind"))
        assertNull(printed("\r\nmore\r\nand more"))
    }

    @Test
    fun leavingTheFullScreenProgramSaysBackAtTheShell() = session {
        printed("\u001b[?1049h\u001b[Hapiv1")
        assertEquals(Said.BackAtShell, printed("\u001b[?1049l\r\n$ "))
        assertEquals(Said.Lines(1, listOf("next")), printed("\r\nnext"))
    }

    /** `top` never rests: that it has the screen is said all the same. */
    @Test
    fun aFullScreenProgramThatNeverRestsSaysSo() = session {
        engine.feed("\u001b[?1049h\u001b[Htop".encodeToByteArray())
        assertEquals(Said.FullScreen, speech.flooding(engine.frame.value))
        assertNull(speech.flooding(engine.frame.value))
    }

    @Test
    fun aFloodSaysThatOutputIsStillComingAndThenItsEnd() = session {
        engine.feed("\r\n1\r\n2".encodeToByteArray())
        assertEquals(Said.StillComing, speech.flooding(engine.frame.value))
        assertEquals(Said.Lines(3, listOf("1", "2", "3")), printed("\r\n3"))
    }

    @Test
    fun scrolledBackSaysNothingAndTheReturnSaysWhatCame() = session {
        printed("\r\n" + (1..30).joinToString("\r\n"))
        engine.scrollBy(5)
        assertNull(printed("\r\nnew"))
        assertNull(speech.flooding(engine.frame.value))
        engine.scrollToBottom()
        assertEquals(Said.Lines(1, listOf("new")), rested())
    }

    @Test
    fun aResizeStartsOverWithoutAWord() = session {
        engine.feed("\r\none\r\ntwo".encodeToByteArray())
        engine.resize(20, 6)
        assertNull(rested())
        assertEquals(Said.Lines(1, listOf("three")), printed("\r\nthree"))
    }

    /** `clear` puts the cursor back to the top: no output, and what comes after it is said. */
    @Test
    fun aClearedScreenStartsOver() = session {
        printed("\r\none\r\ntwo\r\nthree")
        assertNull(printed("\u001b[H\u001b[2J$ ", typed = true))
        assertEquals(Said.Lines(1, listOf("four")), printed("\r\nfour"))
    }

    @Test
    fun theCountIsRightWhenTheScrollbackIsFull() = session {
        printed((1..5_500).joinToString("") { "$it\r\n" })
        assertEquals(Said.Lines(50, listOf("47", "48", "49", "50")), printed((1..50).joinToString("\r\n")))
    }

    /** The sheet's keyboard makes the terminal shorter, and at its end taller again. What came before and between is not lost. */
    @Test
    fun outputUnderASheetIsNotedOverAResize() = listOf(true, false).forEach { before ->
        session {
            printed("ls", typed = true)
            speech.typed()
            speech.unheard(engine.frame.value)
            if (before) engine.feed("\r\na.txt\r\n$ ".encodeToByteArray())
            speech.unheard(engine.frame.value)
            engine.resize(40, 5)
            speech.unheard(engine.frame.value)
            if (!before) engine.feed("\r\na.txt\r\n$ ".encodeToByteArray())
            speech.uncovered(engine.frame.value)
            assertEquals(Said.Missed, speech.missed())
            assertNull(speech.missed(), "once")
            engine.resize(40, 10)
            assertNull(rested())
        }
    }

    /** Each step of the keyboard's way in or out can come in one picture with output. */
    @Test
    fun outputInOnePictureWithAnotherHeightIsNoted() = listOf(10 to 5, 5 to 10).forEach { (from, to) ->
        session(rows = from) {
            printed("\r\n" + (1..30).joinToString("\r\n"))
            speech.unheard(engine.frame.value)
            engine.feed("\r\na.txt".encodeToByteArray())
            engine.resize(40, to)
            speech.unheard(engine.frame.value)
            speech.uncovered(engine.frame.value)
            assertEquals(Said.Missed, speech.missed(), "from $from rows to $to")
        }
    }

    /** A taller terminal takes lines back from the scrollback, a shorter one gives them up: neither is output. */
    @Test
    fun anotherHeightAloneNotesNothing() = session {
        printed("\r\n" + (1..30).joinToString("\r\n") + "\r\n$ ")
        speech.unheard(engine.frame.value)
        for (rows in listOf(8, 5, 7, 12, 10, 4, 10)) {
            engine.resize(40, rows)
            engine.feed("\r\u001b[K$ ".encodeToByteArray())
            speech.unheard(engine.frame.value)
        }
        speech.uncovered(engine.frame.value)
        assertNull(speech.missed())
    }

    /** Another width wraps the lines anew, so none can be told from before. */
    @Test
    fun outputInOnePictureWithAnotherWidthStartsOver() = session {
        speech.unheard(engine.frame.value)
        engine.feed("\r\na.txt".encodeToByteArray())
        engine.resize(20, 10)
        speech.unheard(engine.frame.value)
        speech.uncovered(engine.frame.value)
        assertNull(speech.missed())
        engine.feed("\r\nb.txt".encodeToByteArray())
        assertEquals(Said.Lines(1, listOf("b.txt")), rested())
    }

    /** A sheet opens between the decision to say something and its words: it was never heard, so it is noticed. */
    @Test
    fun aSentenceThatASheetCutsOffBeforeItsWordsIsNoted() = runTest {
        val session = Session(this)
        session.printed("$ ")
        session.engine.feed("\r\nhello\r\n$ ".encodeToByteArray())
        val asked = mutableListOf<Said>()
        val speaking = launch {
            announceOutput({ session.engine.frame.value }, session.speech, Announcer()) {
                asked += it
                awaitCancellation()
            }
        }
        advanceTimeBy(1_000)
        assertEquals(listOf<Said>(Said.Lines(2, listOf("hello", "$"))), asked)
        speaking.cancelAndJoin()
        assertEquals(Said.Missed, session.speech.missed())
    }

    /** Scrolled back nothing is said anyway, and the return says it: a notice would be one too many. */
    @Test
    fun outputUnderASheetWhileScrolledBackIsSaidAtTheReturn() = session {
        printed("\r\n" + (1..30).joinToString("\r\n"))
        engine.scrollBy(5)
        speech.unheard(engine.frame.value)
        engine.feed("\r\nnew".encodeToByteArray())
        speech.uncovered(engine.frame.value)
        assertNull(speech.missed())
        engine.scrollToBottom()
        assertEquals(Said.Lines(1, listOf("new")), rested())
    }

    /** Neither the echo of what was typed right before nor a prompt that the shell draws anew for the new size is output. */
    @Test
    fun aSheetWithoutOutputNotesNothing() = session {
        speech.typed()
        speech.unheard(engine.frame.value)
        engine.feed("l".encodeToByteArray())
        speech.unheard(engine.frame.value)
        engine.resize(40, 5)
        speech.unheard(engine.frame.value)
        engine.feed("\r\u001b[K$ l".encodeToByteArray())
        speech.uncovered(engine.frame.value)
        assertNull(speech.missed())
        assertNull(rested())
    }

    /** Nothing in an announcement turns its direction, hides, or is a control character: only words the program printed. */
    @Test
    fun anAnnouncementCarriesNoControlOrDirectionCharacter() = session {
        val said = assertIs<Said.Lines>(printed("\r\nweb\u202Egpj.exe\u200B\u2066 ok\u001b[31m red\u001b[0m\u0007"))
        assertEquals("webgpj.exe ok red", said.last.single())
    }

    private companion object {
        /** What is typed behind the prompt until the row of 40 columns is full. */
        val FULL_ROW = "a".repeat(38)

        /** What bash and BusyBox print between a full row and the character that follows. */
        val SHELLS_AT_THE_EDGE = listOf(" \r", "\r\r\n")
    }
}
