// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What becomes of the file a killed save leaves behind. */
class RecoverTest {

    @Test
    fun `a draft with words the note does not have is kept`() {
        // Swiped away mid-save on 2026-12-24: the fourth line was in the temp file and nowhere else.
        assertFalse(Vault.isSpent("a word\n\nnumber four\n", "a word\n"))
        // …cut short, it still holds them.
        assertFalse(Vault.isSpent("a word\n\nnumb", "a word\n"))
        assertFalse(Vault.isSpent("a word\n", null))
    }

    @Test
    fun `a draft that says nothing new goes`() {
        assertTrue(Vault.isSpent("", "a word\n"))
        assertTrue(Vault.isSpent("a word\n", "a word\n"))
        assertTrue(Vault.isSpent("a wo", "a word\n"))
    }

    @Test
    fun `it takes the next free number`() {
        assertEquals("Test 2.md", Vault.numbered("Test", setOf("Test.md")))
        assertEquals("Test 4.md", Vault.numbered("Test", setOf("Test.md", "Test 2.md", "Test 3.md")))
    }
}
