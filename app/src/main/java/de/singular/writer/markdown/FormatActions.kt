// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

/** Text after a formatting action, and where the selection should end up. */
data class Formatted(val text: String, val selectionStart: Int, val selectionEnd: Int)

/**
 * What the format bar's buttons do to the text.
 *
 * Pure functions, deliberately, and lifted out of the composable that used to hold them. These are
 * the only code in the app besides the save path that changes a note's bytes on the user's behalf,
 * and until this file existed they had no tests at all — which is precisely the wrong combination.
 *
 * Every action toggles. Without that the Bold button is a one-way door, and the way back is to find
 * and delete asterisks the editor is deliberately hiding.
 */
object FormatActions {

    /** What the selection strip can show as switched on for a selection. */
    enum class Format { BOLD, ITALIC, QUOTES }

    /**
     * Which of the strip's toggles are on for the selection [start] until [end] — what the strip
     * shows highlighted, and therefore what a press on that button takes off.
     *
     * Bold and italic are on when the selection lies within one span of that emphasis, its markers
     * included or not: selecting `Pocket` inside `**Pocket Prose**` is selecting bold text, and so is
     * selecting `**Pocket Prose**` with the markers the cursor revealed. A selection reaching past
     * the span is only partly bold, and shows bold as off — a press then makes all of it bold.
     */
    fun formats(text: String, start: Int, end: Int): Set<Format> {
        val (a, b) = tightened(text, start, end) ?: return emptySet()
        val spans = Emphasis.spans(text)
        val out = HashSet<Format>()
        if (covering(spans, a, b, Format.BOLD) != null) out += Format.BOLD
        if (covering(spans, a, b, Format.ITALIC) != null) out += Format.ITALIC
        if (wrappedBy(text, a, b, QUOTE_MARKS) != null) out += Format.QUOTES
        return out
    }

    /** The bold toggle: see [emphasis]. */
    fun bold(text: String, start: Int, end: Int): Formatted = emphasis(text, start, end, Format.BOLD)

    /** The italic toggle: see [emphasis]. */
    fun italic(text: String, start: Int, end: Int): Formatted = emphasis(text, start, end, Format.ITALIC)

    /** The quotes toggle: `"` around the selection, see [wrap]. */
    fun quotes(text: String, start: Int, end: Int): Formatted = wrap(text, start, end, QUOTE_MARKS)

    /**
     * Take [kind] off the selection if [formats] says it is on, or put it on if not — asking the
     * text what it is rather than looking for markers next to the selection.
     *
     * The first version did the latter: `**` directly outside the selection meant bold, anything
     * else meant not. A selection that caught the markers the cursor had revealed — easy to do,
     * since they appear exactly when the selection reaches the word — saw no `**` outside itself and
     * wrapped a second pair around the first, `****Pocket Prose****`. Asking [Emphasis] instead
     * finds the span whichever way it was selected and whichever way it is spelled:
     *
     * - **Off** removes that span's markers — all of them, not just round the selected part, so a
     *   second press after the first always gives back what was there. `__so__` loses its
     *   underscores; bold off `***so***` leaves `*so*`, italic off `**_so_**` leaves `**so**`.
     * - **On** wraps the selection in `**` or `*`. Spans of the same kind that it overlaps are
     *   absorbed — their markers go and the new pair spans all of them — so a selection across half
     *   of a bold word never produces markers inside markers.
     *
     * Whitespace at the edges of the selection stays outside the markers, as in [wrap]. The
     * selection stays on the same words.
     */
    private fun emphasis(text: String, start: Int, end: Int, kind: Format): Formatted {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(0, text.length)
        val (a, b) = tightened(text, from, to) ?: return Formatted(text, from, to)
        val spans = Emphasis.spans(text)

        covering(spans, a, b, kind)?.let { span ->
            return edited(text, markersOf(text, span, kind), emptyList(), a, b)
        }

        val absorbed = spans.filter { carries(it.mark, kind) && it.open.first < b && it.close.last + 1 > a }
        val outerStart = (absorbed.map { it.open.first } + a).min()
        val outerEnd = (absorbed.map { it.close.last + 1 } + b).max()
        val marker = if (kind == Format.BOLD) "**" else "*"
        return edited(
            text = text,
            removed = absorbed.flatMap { markersOf(text, it, kind) },
            inserted = listOf(outerStart to marker, outerEnd to marker),
            a = a,
            b = b,
        )
    }

    /**
     * [start] until [end] with whitespace taken off both ends, or null if nothing is left.
     *
     * An edge between an escaping backslash and its character moves out to take in both. The
     * backslash is usually hidden, so nobody can see that they selected only the `#` of `G\#m`, and
     * a marker written into the gap would be escaped in the `#`'s place.
     */
    private fun tightened(text: String, start: Int, end: Int): Pair<Int, Int>? {
        var a = start.coerceIn(0, text.length)
        var b = end.coerceIn(0, text.length)
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        if (a >= b) return null
        if ('\\' in text) {
            for (s in Emphasis.spans(text)) {
                if (s.mark != Mark.ESCAPE) continue
                if (a == s.content.first) a--
                if (b == s.content.first) b++
            }
        }
        return a to b
    }

    private fun carries(mark: Mark, kind: Format): Boolean = when (kind) {
        Format.BOLD -> mark == Mark.BOLD || mark == Mark.BOLD_ITALIC
        Format.ITALIC -> mark == Mark.ITALIC || mark == Mark.BOLD_ITALIC
        Format.QUOTES -> false
    }

    /**
     * The innermost span of [kind] that holds the selection [a] until [b] — markers counted as part
     * of it, but at least one character of its words selected.
     */
    private fun covering(spans: List<Span>, a: Int, b: Int, kind: Format): Span? =
        spans.filter {
            carries(it.mark, kind) && it.open.first <= a && b <= it.close.last + 1 &&
                a <= it.content.last && b > it.content.first
        }.maxByOrNull { it.open.first }

    /**
     * The marker characters of [span] that mean [kind]. For bold or italic that is the open and
     * close; a bold italic's three-character markers are a bold pair and an italic pair, one inside
     * the other, and the doubled characters are the bold — `**_` opens bold then italic, `_**`
     * italic then bold, and the close is the open reversed.
     */
    private fun markersOf(text: String, span: Span, kind: Format): List<IntRange> {
        if (span.mark != Mark.BOLD_ITALIC) return listOf(span.open, span.close)
        val o = span.open.first
        val c = span.close.first
        val boldOutside = text[o] == text[o + 1]
        return if ((kind == Format.BOLD) == boldOutside) {
            if (kind == Format.BOLD) listOf(o..o + 1, c + 1..c + 2) else listOf(o..o, c + 2..c + 2)
        } else {
            if (kind == Format.BOLD) listOf(o + 1..o + 2, c..c + 1) else listOf(o + 2..o + 2, c..c)
        }
    }

    /**
     * [text] with [removed] taken out and [inserted] put in (positions in the original), and the
     * selection [a] until [b] carried over to the same words. An insertion at the selection's start
     * lands outside it, as does one at its end.
     */
    private fun edited(text: String, removed: List<IntRange>, inserted: List<Pair<Int, String>>, a: Int, b: Int): Formatted {
        val gone = BooleanArray(text.length)
        for (r in removed) for (k in r) gone[k] = true
        val at = inserted.groupBy({ it.first }, { it.second })
        val sb = StringBuilder()
        var newA = -1
        var newB = -1
        for (k in 0..text.length) {
            at[k]?.forEach(sb::append)
            if (k == a) newA = sb.length
            if (k == b) newB = sb.length
            if (k < text.length && !gone[k]) sb.append(text[k])
        }
        // A selection edge inside a removed marker lands where the marker was; the end of one must
        // not land after an insertion at the same place, which belongs outside it.
        if (b in at) newB -= at.getValue(b).sumOf { it.length }
        return Formatted(sb.toString(), newA, newB.coerceAtLeast(newA))
    }

    /** What the quotes button writes on each side. */
    private const val QUOTE_MARKS = "\""

    /**
     * Where [marker] wraps the selection [a] until [b], as the two ranges to remove, or null.
     * Outside — `"` either side of it — or inside, the selection beginning and ending with one, as
     * when the quotes were selected along with the words. Inside counts only when nothing between
     * holds another, so that `"a" und "b"` selected whole is two quotations, not one inside out.
     */
    private fun wrappedBy(text: String, a: Int, b: Int, marker: String): Pair<IntRange, IntRange>? {
        val n = marker.length
        if (a >= n && b + n <= text.length &&
            text.regionMatches(a - n, marker, 0, n) && text.regionMatches(b, marker, 0, n)
        ) return (a - n until a) to (b until b + n)
        if (b - a > 2 * n && text.regionMatches(a, marker, 0, n) && text.regionMatches(b - n, marker, 0, n) &&
            !text.substring(a + n, b - n).contains(marker)
        ) return (a until a + n) to (b - n until b)
        return null
    }

    /**
     * Put [marker] on both sides of the selection, or take it off again if it is already there —
     * outside the selection, or selected along with it.
     *
     * Whitespace at the edges of the selection is left **outside** the markers. Selecting a line by
     * dragging past its end catches the trailing space, and `**bold **` is both ugly and, in
     * CommonMark, not bold at all — a closing marker preceded by a space does not close. So the
     * range is tightened before the markers go on, and an all-whitespace selection is left alone.
     *
     * Plain characters only: bold and italic go through [emphasis], which knows what the text means
     * rather than what sits next to the selection.
     */
    fun wrap(text: String, start: Int, end: Int, marker: String): Formatted {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(0, text.length)
        val (a, b) = tightened(text, from, to) ?: return Formatted(text, from, to)
        val wrapped = wrappedBy(text, a, b, marker)
        return if (wrapped != null) {
            edited(text, listOf(wrapped.first, wrapped.second), emptyList(), a, b)
        } else {
            edited(text, emptyList(), listOf(a to marker, b to marker), a, b)
        }
    }

    /**
     * Indent the lines the selection covers by putting `> ` in front of each, or take the indent off
     * again if every one of them already has it.
     *
     * Line-based, like a heading and unlike Bold: a collapsed cursor indents the line it sits on,
     * and a selection indents every line it touches, however little of each. A block is the unit
     * the author thinks in, and dragging exactly from the first character to the last is not
     * something anyone does on a phone.
     *
     * Blank lines inside a selection are left blank both ways. CommonMark ends a quote at a blank
     * line, so two verses indented together become two quotes rather than one — which this app
     * draws identically, and which spares the file the `>` alone on a line that keeping them one
     * block would need. A bare cursor on a blank line is the exception: that is somebody about to
     * start an indented block, and the `> ` goes on so what they type next is in it.
     *
     * One button, toggling, as the rest of the bar: all covered lines indented means take it off,
     * anything else means put it on where it is missing. The selection is kept over the same lines
     * afterwards so a second tap undoes the first.
     */
    fun quote(text: String, start: Int, end: Int): Formatted = prefixLines(text, start, end, QUOTE, QUOTE_MARK)

    /**
     * Mark the lines the selection covers as scratch by putting `+` in front of each, or take the
     * mark off again if every one of them has it — see `Scratch` for the convention. The same
     * line-based toggle as [quote], for the same reason: hitting exactly the first character of a
     * line is not something anyone does on a phone, and that is the one place the `+` can go.
     */
    fun scratch(text: String, start: Int, end: Int): Formatted = prefixLines(text, start, end, SCRATCH, SCRATCH_MARK)

    /**
     * The toggle behind [quote] and [scratch]: [mark] goes in front of every covered line that
     * [marked] does not already match, or comes off every line if all of them match.
     */
    private fun prefixLines(text: String, start: Int, end: Int, mark: String, marked: Regex): Formatted {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)
        val firstLine = lineStart(text, from)
        val lastLineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }

        val lines = text.substring(firstLine, lastLineEnd).split('\n')
        val allMarked = lines.filter { it.isNotBlank() }.let { it.isNotEmpty() && it.all(marked::containsMatchIn) }
        val starting = from == to && lines.size == 1 && lines.single().isBlank()

        var newFrom = from
        var newTo = to
        var at = firstLine
        val rebuilt = lines.joinToString("\n") { line ->
            val out = when {
                starting -> mark + line
                line.isBlank() -> line
                allMarked -> marked.replace(line, "")
                marked.containsMatchIn(line) -> line
                else -> "$mark$line"
            }
            val delta = out.length - line.length
            // A change on this line moves every selection edge on it — the start edge even when it
            // sits exactly at the line's start, so a cursor there lands after the mark and the next
            // character typed goes into the block rather than in front of it — but never off the
            // line's own start.
            if (from >= at) newFrom = (newFrom + delta).coerceAtLeast(at)
            if (to > at) newTo = (newTo + delta).coerceAtLeast(at)
            at += line.length + 1
            out
        }
        val result = text.substring(0, firstLine) + rebuilt + text.substring(lastLineEnd)
        return Formatted(result, newFrom, newTo.coerceAtLeast(newFrom))
    }

    /** What the indent writes. */
    private const val QUOTE = "> "

    /** `> ` at the start of a line, the space optional, as `Blocks` reads it. */
    private val QUOTE_MARK = Regex("""^ {0,3}>[ \t]?""")

    /** What the scratch button writes: the `+` alone, glued to the line — `+ ` would be a bullet. */
    private const val SCRATCH = "+"

    /**
     * A scratch line's mark, as `Scratch` reads it — plus a `+` alone on a line, which the toggle
     * left there on an empty line and should be able to take back.
     */
    private val SCRATCH_MARK = Regex("""^\+(?!\s)""")

    /** Where the line holding [at] begins. */
    private fun lineStart(text: String, at: Int): Int =
        text.lastIndexOf('\n', (at - 1).coerceAtLeast(0)).let { if (it < 0 || at == 0) 0 else it + 1 }

    /**
     * Copy the lines the selection covers and put the copy directly under them.
     *
     * A lyric repeats — a refrain sung twice, a chorus that comes back — and the way to write that
     * with a keyboard is select, copy, go to the end, Enter, paste, four steps for one intention.
     * Line-based like [quote]: a bare cursor copies its line, a selection every line it touches.
     *
     * The selection lands on the copy, so a second tap makes a third, which is what "3x" wants.
     * The lines' own newlines are kept as they are; a last line without one gets a newline put in
     * front of its copy instead, and the copy is then the line without one.
     */
    fun duplicate(text: String, start: Int, end: Int): Formatted {
        val from = start.coerceIn(0, text.length)
        val to = end.coerceIn(from, text.length)
        val firstLine = lineStart(text, from)
        val lastLineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }
        val block = text.substring(firstLine, lastLineEnd)

        val inserted = "\n$block"
        val result = text.substring(0, lastLineEnd) + inserted + text.substring(lastLineEnd)
        val shift = lastLineEnd + 1 - firstLine
        return Formatted(result, from + shift, to + shift)
    }

    /**
     * Put a horizontal rule on a line of its own after the line the cursor is in.
     *
     * Spelled `- - -`, which is what the archive uses: 20 notes carry that form against 2 with a
     * bare `---`. Both parse identically here, so the choice is only about which one the folder
     * already looks like — and the app has no business introducing a second spelling of something
     * the author has already settled.
     *
     * A blank line is kept on each side, which is what every rule in the archive has and what stops
     * the line above from becoming a setext heading in any stricter reader.
     *
     * The caret lands on the blank line **after** the rule, because a rule is something you put
     * between two things and the second one is usually next.
     */
    fun rule(text: String, at: Int): Formatted {
        val cursor = at.coerceIn(0, text.length)
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it }

        // The newline that ends the current line is still in the tail, so what goes in front of the
        // rule is one newline plus a blank line, and what goes behind it is a blank line only when
        // the next line is not already one. At the end of the note it is the newline every note in
        // the archive ends with.
        val before = if (endsBlank(text, lineEnd)) "\n" else "\n\n"
        val atEnd = lineEnd >= text.length
        val after = if (!atEnd && startsBlank(text, lineEnd)) "" else "\n"
        val inserted = before + RULE + after

        val result = text.substring(0, lineEnd) + inserted + text.substring(lineEnd)
        val caret = lineEnd + inserted.length
        return Formatted(result, caret, caret)
    }

    /** The archive's spelling of a rule. 20 notes use it; 2 use a bare `---`. */
    private const val RULE = "- - -"

    private fun endsBlank(text: String, lineEnd: Int): Boolean {
        val lineStart = text.lastIndexOf('\n', (lineEnd - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        return lineEnd <= lineStart || text.substring(lineStart, lineEnd).isBlank()
    }

    private fun startsBlank(text: String, lineEnd: Int): Boolean {
        if (lineEnd >= text.length) return true
        val next = text.indexOf('\n', lineEnd + 1).let { if (it < 0) text.length else it }
        return text.substring((lineEnd + 1).coerceAtMost(text.length), next).isBlank()
    }
}
