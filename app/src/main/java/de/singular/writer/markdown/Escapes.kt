// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.markdown

/**
 * Backslash escapes (issue #5): `\*` is an asterisk that is not a marker, `G\#m` is a G sharp minor.
 *
 * CommonMark's rule, whole: a backslash in front of **ASCII punctuation** makes that character
 * ordinary text and is not itself shown. In front of anything else — a letter, a space, the end of
 * a line — it is a backslash, and inside code it always is.
 *
 * The app writes no escape and removes none; the backslash is hidden on screen like any marker and
 * stays in the file. Finding escapes is [Emphasis]'s job, because which backslashes count depends
 * on where the code is, and where the code is depends on which backticks are escaped. Line markers
 * need nothing: `\# `, `\> ` and `\+` do not begin with the marker, so no line rule matches them.
 */
object Escapes {

    fun isEscapable(c: Char): Boolean = c in '!'..'/' || c in ':'..'@' || c in '['..'`' || c in '{'..'~'

    /** Whether the character at [at] has a live backslash in front of it: an odd run, as `\\` is one backslash. */
    fun isEscaped(text: String, at: Int): Boolean {
        var i = at
        while (i > 0 && text[i - 1] == '\\') i--
        return (at - i) % 2 == 1
    }

    /**
     * The matches of [regex] that do not begin on an escaped character. After one that does, the
     * search resumes on the next character rather than past the match, so that the real link in
     * `\[so [weit](x)` is still found.
     */
    fun findUnescaped(regex: Regex, text: String): Sequence<MatchResult> = sequence {
        var from = 0
        while (from <= text.length) {
            val m = regex.find(text, from) ?: break
            from = if (isEscaped(text, m.range.first)) {
                m.range.first + 1
            } else {
                yield(m)
                maxOf(m.range.last, m.range.first) + 1
            }
        }
    }

    /** [Regex.replace] over [findUnescaped]. */
    fun replaceUnescaped(regex: Regex, text: String, with: (MatchResult) -> String): String {
        val sb = StringBuilder()
        var at = 0
        for (m in findUnescaped(regex, text)) {
            sb.append(text, at, m.range.first).append(with(m))
            at = m.range.last + 1
        }
        return sb.append(text, at, text.length).toString()
    }

    /** [text] with its escaping backslashes taken out and every other marker left in, for searching. */
    fun strip(text: String): String {
        if ('\\' !in text) return text
        val sb = StringBuilder(text)
        for (s in Emphasis.spans(text).asReversed()) if (s.mark == Mark.ESCAPE) sb.deleteCharAt(s.open.first)
        return sb.toString()
    }
}
