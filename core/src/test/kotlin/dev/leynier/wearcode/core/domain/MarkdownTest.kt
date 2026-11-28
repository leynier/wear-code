package dev.leynier.wearcode.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownTest {
    @Test fun agentSummary() {
        val text = """
            Todos limpios — 0 archivos modificados.

            Resumen por repo en `/home/x`:

            1. **api-server** — `develop` — activo:
               - `24cd857` Merge #5305
               - Tiene 2 stash viejos
            2. **web-client** — `develop`

            Sin git:
            - `backups/` — solo un csv
        """.trimIndent()
        val blocks = Markdown.parse(text)
        assertEquals(MarkdownBlock.Paragraph(listOf(InlineSpan("Todos limpios — 0 archivos modificados."))), blocks[0])
        val intro = blocks[1] as MarkdownBlock.Paragraph
        assertEquals(listOf(InlineSpan("Resumen por repo en "), InlineSpan("/home/x", code = true), InlineSpan(":")), intro.spans)
        val first = blocks[2] as MarkdownBlock.ListItem
        assertEquals(0, first.depth)
        assertEquals("1.", first.marker)
        assertEquals(InlineSpan("api-server", bold = true), first.spans.first())
        val nested = blocks[3] as MarkdownBlock.ListItem
        assertEquals(1, nested.depth)
        assertEquals("•", nested.marker)
        assertEquals(InlineSpan("24cd857", code = true), nested.spans.first())
        assertTrue(blocks.any { it is MarkdownBlock.Paragraph && Markdown.plain(it.spans) == "Sin git:" })
        assertEquals(8, blocks.size)
    }

    @Test fun codeFenceTableHeadingAndQuote() {
        val blocks = Markdown.parse("# Title\n\n```kotlin\nval a = 1\n```\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n> note\n> more\n\n---")
        assertEquals(MarkdownBlock.Heading(1, listOf(InlineSpan("Title"))), blocks[0])
        assertEquals(MarkdownBlock.Code("val a = 1"), blocks[1])
        assertEquals(true, (blocks[2] as MarkdownBlock.TableRow).header)
        assertEquals(listOf(listOf(InlineSpan("1")), listOf(InlineSpan("2"))), (blocks[3] as MarkdownBlock.TableRow).cells)
        assertEquals(MarkdownBlock.Quote(listOf(InlineSpan("note more"))), blocks[4])
        assertEquals(MarkdownBlock.Rule, blocks[5])
    }

    @Test fun emphasisLeavesIdentifiersAlone() {
        assertEquals(listOf(InlineSpan("snake_case_name and "), InlineSpan("it", italic = true)), Markdown.inline("snake_case_name and *it*"))
        assertEquals(listOf(InlineSpan("docs", link = true, url = "https://x.y")), Markdown.inline("[docs](https://x.y)"))
        assertEquals(listOf(InlineSpan("see "), InlineSpan("https://a.b/c", link = true, url = "https://a.b/c"), InlineSpan(".")), Markdown.inline("see https://a.b/c."))
        assertEquals(listOf(InlineSpan("**no**", code = true)), Markdown.inline("`**no**`"))
    }

    @Test fun softBreaksJoinParagraphs() {
        assertEquals(listOf(MarkdownBlock.Paragraph(listOf(InlineSpan("one two")))), Markdown.parse("one\ntwo"))
    }
}
