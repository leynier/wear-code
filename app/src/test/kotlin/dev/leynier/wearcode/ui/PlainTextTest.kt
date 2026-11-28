package dev.leynier.wearcode.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainTextTest {
    @Test
    fun stripsMarkdownForTheWatch() {
        val (text, truncated) = plainText("## Done\n\n**Fixed** the `login` bug, see [PR](https://x/1).\n\n```kotlin\nval a = 1\n```\n- item")
        assertEquals("Done\n\nFixed the login bug, see PR.\n\n … \nitem", text)
        assertFalse(truncated)
    }

    @Test
    fun flattensTables() {
        val (text, _) = plainText("Sections:\n| Section | What |\n|---|---|\n| Needs | Approvals |")
        assertEquals("Sections:\nSection · What\nNeeds · Approvals", text)
    }

    @Test
    fun truncatesLongMessages() {
        val (text, truncated) = plainText("a".repeat(700), limit = 600)
        assertTrue(truncated)
        assertEquals(601, text.length)
    }
}
