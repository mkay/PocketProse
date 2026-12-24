// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

/**
 * Inline markup inside a line: emphasis, links, images, code, escapes.
 *
 * Only [strip] so far, which is what the library list needs. Emphasis and code are found by
 * [Emphasis], the scanner the editor's live styling uses too, so a row strips exactly the markers
 * the editor hides.
 */
object Inline {

    /**
     * `<!-- ... -->` — an HTML comment.
     *
     * Three notes carry 24 of these, all of them the same `<!-- {"embed":"true", "preview":"true"} -->`
     * left behind beside a PDF link by the export. They are invisible in any Markdown renderer
     * and must stay invisible here — but they are also bytes the user never asked us to touch, so
     * they are stripped for *display* only and never removed from a file.
     */
    private val COMMENT = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)

    /** `![alt](path)` — dropped entirely from an excerpt, since a picture has no first line. */
    private val IMAGE = Regex("""!\[([^\]]*)]\([^)]*\)""")

    /** `[text](url)` — the text survives, the target does not. */
    private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")

    /**
     * [text] with its markup removed, leaving what a reader would actually read.
     *
     * Images go first and completely: an excerpt of a chord sheet should be its words, not the word
     * "attachments" eight times. Links keep their label. Emphasis keeps its content.
     *
     * This is for display in places too small for styling — a list row. It is never used to write a
     * file, and nothing here ever reaches disk.
     */
    fun strip(text: String): String = text
        .let { Escapes.replaceUnescaped(COMMENT, it) { "" } }
        .let { Escapes.replaceUnescaped(IMAGE, it) { "" } }
        .let { Escapes.replaceUnescaped(LINK, it) { m -> m.groupValues[1] } }
        .let(::withoutMarkers)
        .trim()

    /**
     * [text] without the markers of its emphasis and code, or its escaping backslashes — the same characters the editor hides,
     * found by the same scanner, nested emphasis included (issue #4).
     */
    private fun withoutMarkers(text: String): String {
        val markers = Emphasis.spans(text).flatMap { listOf(it.open, it.close) }.sortedByDescending { it.first }
        val sb = StringBuilder(text)
        for (r in markers) sb.delete(r.first, r.last + 1)
        return sb.toString()
    }
}
