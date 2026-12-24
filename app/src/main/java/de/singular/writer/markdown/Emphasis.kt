// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

/**
 * Bold, italic, code and backslash escapes inside a stretch of text, as [Span]s in its own coordinates.
 *
 * One scanner for every place that needs to know where emphasis is: the editor's live styling
 * ([Live.scan]) and the library's excerpt ([Inline.strip]), so that what a row strips and what the
 * editor hides are the same characters.
 *
 * ## Delimiter runs, not marker pairs (issue #4)
 *
 * The first version tried `***`, `**`, `*` (and the `_` spellings) in turn at each position, took
 * the first one that closed, and carried on *after* it. So nothing inside a span was ever looked at
 * again: `**_so_**` was bold with two underscores in it, and bold italic existed only as the
 * three-character spelling. Mixing the two characters is how people actually write it, and how
 * other editors' bold and italic buttons produce it.
 *
 * Emphasis is now matched the way CommonMark matches it. A **delimiter run** is a stretch of one
 * character, `*` or `_`; each closing run looks back for the nearest opening run of the same
 * character, and the pair takes two characters from each if both have two (bold) or one (italic),
 * from the inside out. What is left of either run stays in play. So `**_so_**` is an italic inside
 * a bold, `***so** weit*` is a bold inside an italic, and `**so *weit***` an italic inside a bold —
 * the closing `***` gives one to each.
 *
 * Kept from the old scanner, because the archive and its tests depend on them:
 *
 * - **Flanking is whitespace only.** A run can open if a non-space follows it and close if a
 *   non-space precedes it. `* ` at the start of a line is a bullet and `a * b * c` arithmetic.
 *   CommonMark's punctuation clauses and its ban on intraword `_` are not adopted: they would change
 *   what existing notes look like for no case anybody has reported.
 * - **Nothing crosses a blank line.** A stray asterisk must not italicise the rest of the note.
 * - **Unclosed is text.** `**so` shows as typed; `**so*` is an italic with the spare `*` showing.
 * - **Code first.** A backtick pair is found before any emphasis, and a `*` inside it is code.
 * - **An escaped character is never a marker** — `\*`, `\_`, or a backtick that would open code. Inside
 *   code a backslash is a backslash. See [Escapes].
 *
 * A pair directly inside another pair with nothing between their markers — `***so***`, `_**so**_` —
 * comes back as one [Mark.BOLD_ITALIC] span, as the three-character spelling always did.
 */
object Emphasis {

    /** One run of `*` or `_`, shrinking from both ends as its characters are paired off. */
    private class Run(
        val ch: Char,
        var start: Int,
        var end: Int,
        val length: Int,
        val canOpen: Boolean,
        val canClose: Boolean,
        val paragraph: Int,
    ) {
        var active = true
        val left get() = end - start
    }

    /**
     * Every emphasis, code and escape span in [text], sorted by where it opens. A position for which [skip]
     * is true is never a marker — [Live] passes the lines that are rules.
     */
    fun spans(text: String, skip: (Int) -> Boolean = { false }): List<Span> {
        // Paragraph number of every position: emphasis and code never pair across a blank line.
        val paragraph = IntArray(text.length + 1)
        var p = 0
        for (i in text.indices) {
            if (i > 0 && text[i - 1] == '\n' && text[i] == '\n') p++
            paragraph[i] = p
        }
        paragraph[text.length] = p

        val out = ArrayList<Span>()
        // Characters that are no emphasis marker: everything in code, and whatever is escaped.
        val literal = BooleanArray(text.length)

        var i = 0
        while (i < text.length) {
            if (text[i] == '\\' && i + 1 < text.length && Escapes.isEscapable(text[i + 1])) {
                out += Span(Mark.ESCAPE, i until i + 1, i + 1 until i + 2, i + 2 until i + 2)
                literal[i + 1] = true
                i += 2
                continue
            }
            if (text[i] != '`' || skip(i)) { i++; continue }
            val contentStart = i + 1
            if (contentStart >= text.length || text[contentStart].isWhitespace()) { i++; continue }
            var j = contentStart + 1
            var closed = false
            while (j < text.length && paragraph[j] == paragraph[i]) {
                if (text[j] == '`' && !text[j - 1].isWhitespace() && !skip(j)) {
                    out += Span(Mark.CODE, i until contentStart, contentStart until j, j until j + 1)
                    for (k in i..j) literal[k] = true
                    i = j + 1
                    closed = true
                    break
                }
                j++
            }
            if (!closed) i++
        }

        val runs = ArrayList<Run>()
        i = 0
        while (i < text.length) {
            val c = text[i]
            if ((c != '*' && c != '_') || literal[i] || skip(i)) { i++; continue }
            var e = i + 1
            while (e < text.length && text[e] == c && !literal[e] && !skip(e)) e++
            runs += Run(
                ch = c,
                start = i,
                end = e,
                length = e - i,
                canOpen = e < text.length && !text[e].isWhitespace(),
                canClose = i > 0 && !text[i - 1].isWhitespace(),
                paragraph = paragraph[i],
            )
            i = e
        }

        val pairs = ArrayList<Span>()
        var c = 0
        while (c < runs.size) {
            val closer = runs[c]
            if (!closer.canClose || closer.left == 0) { c++; continue }
            var o = c - 1
            while (o >= 0) {
                val r = runs[o]
                if (r.active && r.left > 0 && r.ch == closer.ch && r.canOpen &&
                    r.paragraph == closer.paragraph && !ruleOfThree(r, closer)
                ) break
                o--
            }
            if (o < 0) { c++; continue }
            val opener = runs[o]
            val n = if (opener.left >= 2 && closer.left >= 2) 2 else 1
            pairs += Span(
                mark = if (n == 2) Mark.BOLD else Mark.ITALIC,
                open = opener.end - n until opener.end,
                content = opener.end until closer.start,
                close = closer.start until closer.start + n,
            )
            opener.end -= n
            closer.start += n
            // Runs between the two can no longer pair with anything outside them.
            for (k in o + 1 until c) runs[k].active = false
            if (opener.left == 0) opener.active = false
        }

        out += merged(pairs)
        return out.sortedBy { it.open.first }
    }

    /**
     * CommonMark's "multiple of 3" rule: a run that could both open and close does not pair with
     * one whose length makes the sum a multiple of three, unless both are. It is what reads
     * `*so**weit*` as one italic around `so**weit` rather than an italic `so` and stray asterisks.
     */
    private fun ruleOfThree(opener: Run, closer: Run): Boolean =
        (opener.canClose || closer.canOpen) &&
            (opener.length + closer.length) % 3 == 0 &&
            !(opener.length % 3 == 0 && closer.length % 3 == 0)

    /** A bold directly inside an italic, or the other way round, with adjacent markers: one span. */
    private fun merged(pairs: List<Span>): List<Span> {
        val used = HashSet<Int>()
        val out = ArrayList<Span>()
        for ((a, outer) in pairs.withIndex()) {
            val b = pairs.indices.firstOrNull { b ->
                val inner = pairs[b]
                b !in used && a !in used && inner.mark != outer.mark &&
                    outer.open.last + 1 == inner.open.first && inner.close.last + 1 == outer.close.first
            } ?: continue
            val inner = pairs[b]
            used += a
            used += b
            out += Span(
                mark = Mark.BOLD_ITALIC,
                open = outer.open.first..inner.open.last,
                content = inner.content,
                close = inner.close.first..outer.close.last,
            )
        }
        pairs.forEachIndexed { k, s -> if (k !in used) out += s }
        return out
    }
}
