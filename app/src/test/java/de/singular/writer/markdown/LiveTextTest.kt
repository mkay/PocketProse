// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The offset arithmetic behind the editor's live styling.
 *
 * Hiding `**` makes the text on screen shorter than the text in the file, and everything the editor
 * does afterwards depends on the shift being exact. This is the file where an off-by-one is caught,
 * rather than as a crash on somebody's song.
 *
 * [shown] reconstructs what the reader would actually see, which is the clearest way to assert on a
 * transformation whose whole job is what disappears.
 */
class LiveTextTest {

    /** [text] with everything [Live.of] hides removed — what ends up on screen. */
    private fun shown(text: String, cursor: Int = -1): String {
        val sel = if (cursor < 0) IntRange(-5, -5) else cursor..cursor
        val live = Live.of(text, sel)
        val sb = StringBuilder(text)
        live.hide.sortedByDescending { it.start }.forEach { sb.replace(it.start, it.end, it.with) }
        return sb.toString()
    }

    @Test
    fun `markers are hidden when the cursor is elsewhere`() {
        assertEquals("und das ist gut so", shown("und **das** ist gut so"))
        assertEquals("und das ist gut so", shown("und *das* ist gut so"))
        assertEquals("und das ist gut so", shown("und `das` ist gut so"))
        assertEquals("und das ist gut so", shown("und ___das___ ist gut so"))
    }

    @Test
    fun `markers come back when the cursor is inside the word`() {
        val text = "und **das** ist gut so"
        assertEquals(text, shown(text, cursor = 7))
        // …and at either edge, so arriving from either side shows what the word is made of.
        assertEquals(text, shown(text, cursor = 4))
        assertEquals(text, shown(text, cursor = 10))
        // One character past the closing marker is outside again.
        assertEquals("und das ist gut so", shown(text, cursor = 12))
    }

    @Test
    fun `an unclosed bold shows as typed`() {
        // The two asterisks used to pair up as an empty italic and vanish together.
        assertEquals("**this is bold", shown("**this is bold"))
        assertEquals("und **das", shown("und **das"))
        // One asterisk short is an italic with the spare one showing, as CommonMark reads it.
        assertEquals("*this is bold", shown("**this is bold*"))
        // Nothing between the markers is nothing to style.
        assertEquals("a ** b", shown("a ** b"))
        assertEquals("x**y", shown("x**y"))
    }

    /** The non-marker styles of [text] with the cursor elsewhere, as (visible words, mark). */
    private fun painted(text: String): List<Pair<String, Mark>> {
        val live = Live.of(text, IntRange(-5, -5))
        val visible = shown(text)
        return live.styles.filter { !it.isMarker }.map { visible.substring(it.start, it.end) to it.mark }
    }

    @Test
    fun `emphasis nests inside emphasis`() {
        // Issue #4: the underscores inside the bold stayed on screen and the words stayed upright.
        assertEquals("Pocket Prose", shown("**_Pocket Prose_**"))
        assertEquals(listOf("Pocket Prose" to Mark.BOLD_ITALIC), painted("**_Pocket Prose_**"))
        assertEquals(listOf("Pocket Prose" to Mark.BOLD_ITALIC), painted("_**Pocket Prose**_"))
        assertEquals(listOf("Pocket Prose" to Mark.BOLD_ITALIC), painted("__*Pocket Prose*__"))
        assertEquals(listOf("Pocket Prose" to Mark.BOLD_ITALIC), painted("***Pocket Prose***"))
        assertEquals(listOf("Pocket Prose" to Mark.BOLD_ITALIC), painted("___Pocket Prose___"))
    }

    @Test
    fun `a nested span need not cover the whole of the outer one`() {
        assertEquals("ganz fett und kursiv", shown("**ganz _fett_ und kursiv**"))
        assertEquals(
            listOf("ganz fett und kursiv" to Mark.BOLD, "fett" to Mark.ITALIC),
            painted("**ganz _fett_ und kursiv**"),
        )
        // A closing run of three gives one to each span it closes.
        assertEquals("so weit", shown("**so *weit***"))
        assertEquals(listOf("so weit" to Mark.BOLD, "weit" to Mark.ITALIC), painted("**so *weit***"))
        assertEquals("so weit", shown("***so** weit*"))
        assertEquals(listOf("so weit" to Mark.ITALIC, "so" to Mark.BOLD), painted("***so** weit*"))
    }

    @Test
    fun `each nested span reveals its own markers`() {
        val text = "**ganz _fett_ und**"
        // In the bold but not at the italic: only the bold's markers come back.
        assertEquals("**ganz fett und**", shown(text, cursor = 3))
        // At the italic: both, since the italic is inside the bold.
        assertEquals(text, shown(text, cursor = 9))
    }

    @Test
    fun `code is not scanned for emphasis`() {
        assertEquals("a *b* c", shown("`a *b* c`"))
        assertEquals(listOf("a *b* c" to Mark.CODE), painted("`a *b* c`"))
    }

    @Test
    fun `only the span the cursor is in reveals itself`() {
        val text = "**eins** und **zwei**"
        assertEquals("**eins** und zwei", shown(text, cursor = 3))
        assertEquals("eins und **zwei**", shown(text, cursor = 16))
        assertEquals("eins und zwei", shown(text))
    }

    @Test
    fun `styles land in transformed coordinates`() {
        val live = Live.of("und **das** ist", IntRange(-5, -5))
        val visible = shown("und **das** ist")
        assertEquals("und das ist", visible)
        val bold = live.styles.single { !it.isMarker }
        assertEquals(Mark.BOLD, bold.mark)
        // "das" sits at 4..7 once the four marker characters are gone.
        assertEquals(4, bold.start)
        assertEquals(7, bold.end)
        assertEquals("das", visible.substring(bold.start, bold.end))
    }

    @Test
    fun `a heading loses its hashes and keeps its words`() {
        assertEquals("Strophe", shown("## Strophe"))
        val live = Live.of("## Strophe", IntRange(-5, -5))
        val h = live.styles.single { !it.isMarker }
        assertEquals(Mark.HEADING, h.mark)
        assertEquals(2, h.level)
        assertEquals(0, h.start)
        assertEquals(7, h.end)
    }

    @Test
    fun `a rule is never eaten as emphasis`() {
        // *** is three asterisks and also a horizontal rule. Without the guard the *** spelling
        // would swallow the rule and everything after it. The rule itself is hidden — a line is
        // drawn in its place — but the text after it is untouched.
        assertEquals("\nDu erreichst mich nicht", shown("***\nDu erreichst mich nicht"))
        assertEquals("\nnoch eine Zeile", shown("- - -\nnoch eine Zeile"))
        assertEquals("\ntext", shown("---\ntext"))
        assertTrue(Live.of("***\n*nicht* kursiv", IntRange(-5, -5)).styles.any { it.mark == Mark.ITALIC })
    }

    @Test
    fun `emphasis does not run across a blank line`() {
        // A single stray asterisk must not italicise the rest of the note.
        val text = "eine *Zeile\n\nund noch *eine"
        assertEquals(text, shown(text))
    }

    @Test
    fun `a bullet is not emphasis`() {
        assertEquals("* eins\n* zwei", shown("* eins\n* zwei"))
        assertEquals("- eins\n- zwei", shown("- eins\n- zwei"))
    }

    @Test
    fun `arithmetic and stray marks survive untouched`() {
        assertEquals("a * b * c", shown("a * b * c"))
        assertEquals("2 * 3", shown("2 * 3"))
    }

    @Test
    fun `the archive's awkward strings are left alone`() {
        // A tag, and the one sharp in 168 notes: neither is markup, so neither loses a character.
        assertEquals("#100", shown("#100"))
        assertEquals("Tarantino für zwei in F# Moll.", shown("Tarantino für zwei in F# Moll."))
        assertEquals("#lyrics/snippet", shown("#lyrics/snippet"))
    }

    // ===== indents =====

    /** The seam a boundary newline is shown as, short for the expectations below. */
    private val S = Live.SEAM

    /** The shown text cut at the paragraph boundaries [Live] asks for — one row per entry. */
    private fun paragraphs(text: String, cursor: Int = -1): List<String> {
        val sel = if (cursor < 0) IntRange(-5, -5) else cursor..cursor
        val live = Live.of(text, sel)
        val visible = shown(text, cursor)
        val edges = live.styles.filter { it.mark == Mark.QUOTE && !it.isMarker }
            .flatMap { listOf(it.start, it.end) }
        val cuts = (listOf(0) + edges + visible.length).distinct().sorted()
        return cuts.zipWithNext { a, b -> visible.substring(a, b) }
    }

    @Test
    fun `an indented block is its own paragraphs and the rows come out as the file has them`() {
        // A, blank, B, C, blank, D — the case worked through in the note on `Live.of`.
        val text = "A\n\n> B\n> C\n\nD"
        assertEquals(listOf("A\n$S", "B$S", "C$S", "\nD"), paragraphs(text))
    }

    @Test
    fun `an indented line at either end of the note needs no newline of its own`() {
        assertEquals(listOf("B$S", "C"), paragraphs("> B\nC"))
        assertEquals(listOf("A$S", "B"), paragraphs("A\n> B"))
        assertEquals(listOf("B"), paragraphs("> B"))
        // The newline every note ends with stays: it is the row the cursor sits on.
        assertEquals(listOf("B\n"), paragraphs("> B\n"))
    }

    @Test
    fun `blank lines between two indented blocks are rows inside the first`() {
        // One blank line, one row — the case that came out doubled.
        assertEquals(listOf("B\n$S", "C"), paragraphs("> B\n\n> C"))
        assertEquals(listOf("B\n\n$S", "C"), paragraphs("> B\n\n\n> C"))
    }

    @Test
    fun `blank lines above an indented block at the top of the note stay rows`() {
        assertEquals(listOf("\nB"), paragraphs("\n> B"))
        assertEquals(listOf("\n$S", "B"), paragraphs("\n\n> B"))
        assertEquals(listOf("A\n$S", "B"), paragraphs("A\n\n> B"))
        assertEquals(listOf("A\n\n$S", "B"), paragraphs("A\n\n\n> B"))
    }

    @Test
    fun `every line of the file is one row on screen`() {
        // The invariant behind all of the above, over every arrangement of three kinds of line.
        val kinds = listOf("A", "", "> Q")
        for (a in kinds) for (b in kinds) for (c in kinds) for (d in kinds) {
            val text = listOf(a, b, c, d).joinToString("\n")
            val rows = paragraphs(text).sumOf { it.count { ch -> ch == '\n' } + 1 }
            assertEquals(text.replace("\n", "⏎"), 4, rows)
        }
    }

    @Test
    fun `the indent marker comes back under the cursor, inside its paragraph`() {
        val text = "> eins\n> zwei"
        assertEquals(listOf("eins$S", "zwei"), paragraphs(text))
        assertEquals(listOf("> eins$S", "zwei"), paragraphs(text, cursor = 3))
        assertEquals(listOf("eins$S", "> zwei"), paragraphs(text, cursor = 9))
        // The end of the line reveals it; the start of the next line does not.
        assertEquals(listOf("> eins$S", "zwei"), paragraphs(text, cursor = 6))
        assertEquals(listOf("eins$S", "> zwei"), paragraphs(text, cursor = 7))
    }

    @Test
    fun `the end of a line beside an indented one is somewhere the cursor can be`() {
        // Issue #2: the newline at a paragraph boundary used to be deleted, which left the end of
        // the line and the start of the next as one offset on screen — drawn on the next line, so
        // the end of the line had no cursor position at all. Shown as a seam instead, no newline
        // vanishes: only the `> ` does, and the end of each line is inside its own paragraph.
        val text = "Above the quote\n> eins zwei drei\n\nnach dem Zitat"
        assertEquals(text.length - 2, shown(text).length)
        assertEquals(listOf("Above the quote$S", "eins zwei drei$S", "\nnach dem Zitat"), paragraphs(text))
        for (kinds in listOf("> a\n> b", "a\n> b", "> a\nb", "> a\n\nb", "a\n\n> b")) {
            assertEquals(kinds, kinds.length - kinds.count { it == '>' } * 2, shown(kinds).length)
        }
    }

    @Test
    fun `the end of a row beside an indented line is the end of that line in the file`() {
        // What a tap past the end of a row resolves to, in `tapStaysOnItsRow`. Rows here are the
        // shown text's rows: "Above the quote" + seam, "eins zwei drei" + seam, "", "nach dem Zitat".
        val text = "Above the quote\n> eins zwei drei\n\nnach dem Zitat"
        val hide = Live.of(text, IntRange(-5, -5)).hide
        val shown = Live.shownText(text, hide)
        val firstEnd = shown.indexOf(S) + 1
        val secondEnd = shown.indexOf(S, firstEnd) + 1
        assertEquals(text.indexOf("\n> "), Live.toOriginal(Live.endOfRow(shown, firstEnd), hide))
        assertEquals(text.indexOf("drei") + 4, Live.toOriginal(Live.endOfRow(shown, secondEnd), hide))
        // The position after a seam is the start of the next line, as it was.
        assertEquals(text.indexOf("eins"), Live.toOriginal(firstEnd, hide))
        // A row with no seam ends where it ends.
        assertEquals(shown.length, Live.endOfRow(shown, shown.length))
    }

    @Test
    fun `positions survive the trip to the screen and back`() {
        // Every offset that is shown somewhere comes back as itself; an offset inside a removed
        // marker comes back past it, which is where the reader sees it.
        val text = "## Titel\n**fett** und *kursiv*\n> ein **zwei**\n> drei\n\nEnde"
        for (cursor in listOf(-1, 0, 12, 40, text.length)) {
            val hide = Live.of(text, if (cursor < 0) IntRange(-5, -5) else cursor..cursor).hide
            for (o in 0..text.length) {
                val back = Live.toOriginal(Live.toShown(o, hide), hide)
                val inside = hide.any { it.with.isEmpty() && o > it.start && o < it.end } ||
                    hide.any { it.with.isEmpty() && o == it.start }
                if (!inside) assertEquals("offset $o at cursor $cursor", o, back)
                else assertTrue("offset $o at cursor $cursor came back as $back", back >= o)
            }
        }
    }

    @Test
    fun `emphasis inside an indented line still works`() {
        val live = Live.of("> **eins** zwei", IntRange(-5, -5))
        assertEquals(listOf("eins zwei"), paragraphs("> **eins** zwei"))
        val bold = live.styles.single { it.mark == Mark.BOLD }
        assertEquals(0 to 4, bold.start to bold.end)
    }

    @Test
    fun `a bare angle bracket is text`() {
        assertEquals(">", shown(">"))
        assertEquals("a > b", shown("a > b"))
    }

    // ===== rules =====

    @Test
    fun `a rule is hidden and reported where its empty line lands`() {
        val text = "**eins**\n\n- - -\n\nzwei"
        val live = Live.of(text, IntRange(-5, -5))
        assertEquals("eins\n\n\n\nzwei", shown(text))
        // Offset 6 in what is shown: "eins\n\n" is six characters, and the rule's line begins there.
        assertEquals(listOf(Rule(offset = 6, revealed = false)), live.rules)
    }

    @Test
    fun `a rule the cursor is on shows its dashes and says so`() {
        val text = "eins\n- - -\nzwei"
        assertEquals(text, shown(text, cursor = 7))
        assertEquals(listOf(Rule(offset = 5, revealed = true)), Live.of(text, 7..7).rules)
        // At either end of the line too, so arriving from above or below reveals it.
        assertEquals(text, shown(text, cursor = 5))
        assertEquals(text, shown(text, cursor = 10))
        // The line after it is somewhere else.
        assertEquals("eins\n\nzwei", shown(text, cursor = 11))
    }

    @Test
    fun `a rule directly above an indented line keeps a row of its own`() {
        // Rows: A, the rule's empty row, B. The seam ending the rule's row keeps its offset off the
        // boundary, so the lookup in `RuleLines` lands on the rule's row and not the indent's.
        val text = "A\n- - -\n> B"
        assertEquals(listOf("A\n$S", "B"), paragraphs(text))
        assertEquals(listOf(Rule(offset = 2, revealed = false)), Live.of(text, IntRange(-5, -5)).rules)
    }

    @Test
    fun `every spelling of a rule is one`() {
        for (rule in listOf("---", "- - -", "***", "___", "- - - -")) {
            assertEquals(rule, 1, Live.of("a\n$rule\nb", IntRange(-5, -5)).rules.size)
            assertEquals(rule, "a\n\nb", shown("a\n$rule\nb"))
        }
    }

    @Test
    fun `hidden ranges never overlap and stay inside the text`() {
        val text = "## Titel\n\n**fett** und *kursiv* und `code`\n\n- - -\n\n> ein\n> zwei\n\nEnde"
        for (cursor in -1 until text.length) {
            val live = Live.of(text, if (cursor < 0) IntRange(-5, -5) else cursor..cursor)
            var last = 0
            for (h in live.hide) {
                assertTrue("hidden range out of order at cursor $cursor", h.start >= last)
                assertTrue("hidden range past the end", h.end <= text.length)
                assertTrue("empty or reversed hidden range", h.end > h.start)
                last = h.end
            }
            // Every style must land inside the text that survives.
            val visible = text.length - live.hide.sumOf { it.end - it.start - it.with.length }
            for (s in live.styles) {
                assertTrue("style starts before 0 at cursor $cursor", s.start >= 0)
                assertTrue("style ends past the visible text at cursor $cursor", s.end <= visible)
            }
        }
    }
}
