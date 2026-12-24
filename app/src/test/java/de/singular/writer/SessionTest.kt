// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer

import org.junit.Assert.assertEquals
import org.junit.Test

/** What happens to the open note when the folder is read again underneath it. */
class SessionTest {

    @Test
    fun `an untouched note follows the file`() {
        assertEquals(Reread.SAME, onReread("a", "a", edited = false))
        assertEquals(Reread.RELOAD, onReread("a", "b", edited = false))
        assertEquals(Reread.CLOSE, onReread("a", null, edited = false))
    }

    @Test
    fun `unsaved writing is never dropped and never rebased onto a version it has not seen`() {
        assertEquals(Reread.SAME, onReread("a", "a", edited = true))
        assertEquals(Reread.KEEP, onReread("a", "b", edited = true))
        assertEquals(Reread.KEEP, onReread("a", null, edited = true))
    }
}
