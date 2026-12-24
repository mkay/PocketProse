// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backslash escapes (issue #5), in every place that reads them. */
class EscapesTest {

    private fun live(text: String, cursor: Int = -5) = Live.of(text, cursor..cursor)

    private fun shown(text: String, cursor: Int = -5) = Live.shownText(text, live(text, cursor).hide)

    private fun marks(text: String) = Live.scan(text).map { it.mark }.filter { it != Mark.ESCAPE }

    private fun excerpt(body: String) =
        Excerpt.of(Note.parse("---\ntitle: \"x\"\ntags: []\n---\n\n$body\n"))

    @Test
    fun `the backslash is hidden and the character is shown`() {
        // Sieger sehen anders aus 2.md
        assertEquals("Verse: \tA B G#m C#m", shown("Verse: \tA B G\\#m C\\#m"))
        assertEquals("ein \\ allein", shown("ein \\\\ allein"))
        assertEquals("A B G#m", excerpt("A B G\\#m"))
    }

    @Test
    fun `every ASCII punctuation character can be escaped and nothing else can`() {
        for (c in "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~") assertEquals("a${c}b", shown("a\\${c}b"))
        for (text in listOf("a\\b", "a\\1", "a\\ b", "a\\ä", "a\\\nb", "a\\")) assertEquals(text, shown(text))
    }

    @Test
    fun `an escaped marker marks nothing`() {
        for ((text, expected) in listOf(
            "\\*wort*" to "*wort*",
            "\\*wort\\*" to "*wort*",
            "\\_wort_" to "_wort_",
            "\\`wort`" to "`wort`",
            "\\# Lorem" to "# Lorem",
            "\\## Lorem" to "## Lorem",
            "\\> Lorem" to "> Lorem",
            "\\- - -" to "- - -",
            "\\+1" to "+1",
        )) {
            assertEquals(expected, shown(text))
            assertEquals(text, emptyList<Mark>(), marks(text))
            assertEquals(expected, excerpt(text))
        }
    }

    @Test
    fun `an escaped backslash escapes nothing after it`() {
        assertEquals("\\wort", shown("\\\\*wort*"))
        assertEquals(listOf(Mark.ITALIC), marks("\\\\*wort*"))
    }

    @Test
    fun `an escape inside emphasis stays inside it`() {
        assertEquals("a*b", shown("**a\\*b**"))
        assertEquals(listOf(Mark.BOLD), marks("**a\\*b**"))
        assertEquals("*", shown("*\\**"))
        assertEquals(listOf(Mark.ITALIC), marks("*\\**"))
    }

    @Test
    fun `in code a backslash is a backslash`() {
        assertEquals("a\\*b", shown("`a\\*b`"))
        assertEquals("a\\*b", excerpt("`a\\*b`"))
        // …the last one included: it does not keep the code from closing.
        assertEquals("a\\", shown("`a\\`"))
    }

    @Test
    fun `the backslash comes back when the cursor touches it`() {
        val text = "A G\\#m C"
        for (cursor in 3..5) {
            assertEquals(text, shown(text, cursor))
            assertTrue(live(text, cursor).styles.any { it.isMarker && it.start == 3 && it.end == 4 })
        }
        assertEquals("A G#m C", shown(text, 2))
        assertEquals("A G#m C", shown(text, 6))
    }

    @Test
    fun `an escaped link or image is text`() {
        assertEquals(emptyList<LinkRef>(), Segments.linksIn("\\[so](x.pdf)"))
        assertEquals("[so](x.pdf)", excerpt("\\[so](x.pdf)"))
        assertEquals(listOf("y.pdf"), Segments.linksIn("\\[so [weit](y.pdf)").map { it.target })
        assertEquals(listOf("x.pdf"), Segments.linksIn("\\\\[so](x.pdf)").map { it.target })

        val image = "\\![so](x.png)\n"
        assertTrue(Segments.split(image).single() is Segment.Prose)
        assertEquals(emptyList<ImageRef>(), Segments.imagesIn(image))
        // Without its `!` it is the link CommonMark says it is; with it, still no link.
        assertEquals(listOf("x.png"), Segments.linksIn(image).map { it.target })
        assertEquals(emptyList<LinkRef>(), Segments.linksIn("![so](x.png)"))
        assertEquals("!so", excerpt("\\![so](x.png)"))
    }

    @Test
    fun `reading a note with escapes leaves its bytes alone`() {
        val raw = "---\ntitle: \"x\"\ntags: []\n---\n\nG\\#m \\*so\\*\n\\![a](b)\n![c](d\\_e.png)\n\\\\\n"
        val note = Note.parse(raw)
        assertEquals(note.body, Segments.join(Segments.split(note.body)))
        assertTrue(raw.endsWith(note.body))
    }
}
