package com.zpyin.tools.plugin.ubuntu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermTest {
    private val replies = StringBuilder()
    private fun term(cols: Int = 10, rows: Int = 4) = Term(cols, rows) { replies.append(String(it)) }
    private fun Term.put(text: String) = apply { feed(text.toByteArray()) }
    private fun Term.lines() = screenText().split("\n")
    private val e = "\u001b"

    @Test fun printsWrapsAndScrolls() {
        val t = term(5, 3).put("abcdefg\r\nx\r\ny")
        assertEquals(listOf("fg", "x", "y"), t.lines())
        assertEquals("abcde", t.copy(0, 0, 0, 4))
        assertEquals("a wrapped line is copied as one", "abcdefg\nx", t.copy(0, 0, 2, 4))
    }

    @Test fun wrapWaitsForTheNextCharacter() {
        val t = term(5, 3).put("abcde")
        assertEquals(4 to 0, t.x to t.y)
        t.put("\r\nz")
        assertEquals(listOf("abcde", "z", ""), t.lines())
    }

    @Test fun movesAndErases() {
        val t = term().put("1111\r\n2222\r\n3333$e[2;2H$e[K")
        assertEquals(listOf("1111", "2", "3333", ""), t.lines())
        t.put("$e[H$e[2P$e[@x")
        assertEquals("x11", t.lines()[0])
        t.put("$e[2J")
        assertEquals("", t.screenText().trim())
    }

    @Test fun scrollRegionKeepsTheRest() {
        val t = term(4, 4).put("a\r\nb\r\nc\r\nd$e[2;3r$e[3;1H\nX")
        assertEquals(listOf("a", "c", "X", "d"), t.lines())
        assertEquals("lines from inside a region are not history", 0, t.history.size)
        t.put("$e[2;1H$e[L")
        assertEquals(listOf("a", "", "c", "d"), t.lines())
    }

    @Test fun alternateScreenRestoresEverything() {
        val t = term().put("shell$e[?1049hvim")
        assertTrue(t.alternate)
        assertFalse(t.lines()[0].contains("shell"))
        t.put("$e[?1049l")
        assertEquals("shell", t.lines()[0])
        assertEquals(5 to 0, t.x to t.y)
    }

    @Test fun wideCharactersAndMarks() {
        val t = term(5, 2).put("中文字")
        assertEquals("the third one does not fit", listOf("中文", "字"), t.lines())
        assertEquals(2, t.x)
        val u = term().put("e\u0301x")
        assertEquals("e\u0301x", u.lines()[0])
        assertEquals(2, u.x)
        // Overwriting half of a wide character removes all of it.
        assertEquals(" ab", term().put("中\u001b[1;2Hab").lines()[0])
    }

    @Test fun utf8SplitAcrossReads() {
        val t = term()
        "你好".toByteArray().forEach { t.feed(byteArrayOf(it)) }
        assertEquals("你好", t.lines()[0])
        t.feed(byteArrayOf(0xE4.toByte(), 'a'.code.toByte()))
        assertEquals("你好\uFFFDa", t.lines()[0])
    }

    @Test fun coloursInEveryNotation() {
        fun fg(sequence: String) = term().put("$e[${sequence}mx").line(0).style[0] and Term.FG_MASK
        assertEquals(1L, fg("31"))
        assertEquals(9L, fg("91"))
        assertEquals(200L, fg("38;5;200"))
        val rgb = (Term.RGB or 0x0A141E).toLong()
        assertEquals(rgb, fg("38;2;10;20;30"))
        assertEquals(rgb, fg("38:2:10:20:30"))
        assertEquals(rgb, fg("38:2::10:20:30"))
        assertEquals(200L, fg("38:5:200"))
        val s = term().put("$e[1;38;5;3;4;48;2;1;2;3mx").line(0).style[0]
        assertEquals(3L, s and Term.FG_MASK)
        assertEquals((Term.RGB or 0x010203).toLong(), s and Term.BG_MASK ushr 25)
        assertTrue(s and Term.BOLD != 0L && s and Term.UNDERLINE != 0L)
        assertEquals(Term.DEFAULT, term().put("$e[1;31m$e[mx").line(0).style[0])
        assertEquals("4:0 turns underline off", Term.DEFAULT, term().put("$e[4m$e[4:0mx").line(0).style[0])
    }

    @Test fun answersQueries() {
        term().put("ab$e[6n$e[5n$e[c$e[?2004h$e[?2004\$p")
        assertEquals("$e[1;3R$e[0n$e[?62;22c$e[?2004;1\$y", replies.toString())
    }

    @Test fun titleClipboardAndIgnoredStrings() {
        val t = term().put("$e]0;hello\u0007$e]52;c;aGk=$e\\${e}Pjunk$e\\ok")
        assertEquals("hello", t.title)
        assertEquals("hi", t.clipboard)
        assertEquals("ok", t.lines()[0])
    }

    @Test fun lineDrawing() = assertEquals("┌─┐x", term().put("$e(0lqk$e(Bx").lines()[0])

    @Test fun resizeKeepsTextAndCursor() {
        val t = term(6, 4).put("1\r\n2\r\n3\r\n4")
        t.resize(6, 2)
        assertEquals(listOf("3", "4"), t.lines())
        assertEquals(1, t.y)
        t.resize(8, 4)
        assertEquals(listOf("1", "2", "3", "4"), t.lines())
        assertEquals(3, t.y)
        t.put("$e[?1049hfull")
        t.resize(5, 3)
        t.put("$e[?1049l")
        assertEquals("4", t.lines().last { it.isNotEmpty() })
    }

    @Test fun survivesAnything() {
        val random = java.util.Random(1)
        val t = term(20, 6)
        val pieces = listOf("$e[", ";", ":", "?", "9999999999", "3", "m", "H", "r", "L", "M", "@", "P", "S", "T", "J", "K", "中", "x", "\n", "\r", "\t", "$e]", "\u0007", "$e", "h", "l", "1049", "b", "\u0301", "X", "6")
        repeat(60_000) {
            t.put(pieces[random.nextInt(pieces.size)])
            if (it % 500 == 0) t.resize(2 + random.nextInt(40), 2 + random.nextInt(20))
            check(t.x in 0 until t.cols && t.y in 0 until t.rows)
        }
        t.screenText()
    }

    @Test fun keys() {
        assertEquals("$e[A", terminalKey(19, 0, 0, false))
        assertEquals("${e}OA", terminalKey(19, 0, 0, true))
        assertEquals("$e[1;5A", terminalKey(19, 0, CTRL, true))
        assertEquals("\u0003", terminalKey(31, 'c'.code, CTRL, false))
        assertEquals("${e}b", terminalKey(30, 'b'.code, ALT, false))
        assertEquals("$e[Z", terminalKey(61, 0, SHIFT, false))
        assertEquals("$e[24~", terminalKey(142, 0, 0, false))
        assertEquals(null, terminalKey(30, 'b'.code, 0, false))
    }
}
