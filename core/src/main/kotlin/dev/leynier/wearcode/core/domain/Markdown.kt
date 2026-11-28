package dev.leynier.wearcode.core.domain

/** One run of text with its inline styles. */
data class InlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: Boolean = false,
    /** The target of a link span; null for plain text. */
    val url: String? = null,
)

/** The block structure agents use: paragraphs, headings, (nested) lists, code, quotes, rules and tables. */
sealed interface MarkdownBlock {
    data class Paragraph(val spans: List<InlineSpan>) : MarkdownBlock
    data class Heading(val level: Int, val spans: List<InlineSpan>) : MarkdownBlock
    data class ListItem(val depth: Int, val marker: String, val spans: List<InlineSpan>) : MarkdownBlock
    data class Quote(val spans: List<InlineSpan>) : MarkdownBlock
    data class Code(val text: String) : MarkdownBlock
    data class TableRow(val cells: List<List<InlineSpan>>, val header: Boolean) : MarkdownBlock
    data object Rule : MarkdownBlock
}

/**
 * A small CommonMark subset sized for a watch: enough to keep an agent's answer readable
 * (bold, code, lists with nesting, headings) without a full renderer. Soft line breaks inside a
 * paragraph become spaces, as in the apps.
 */
object Markdown {
    private val Fence = Regex("""^\s*(```|~~~)""")
    private val HeadingLine = Regex("""^\s{0,3}(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val RuleLine = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
    private val ListLine = Regex("""^(\s*)([-*+•]|\d{1,3}[.)])\s+(.*)$""")
    private val QuoteLine = Regex("""^\s{0,3}>\s?(.*)$""")
    private val TableSeparator = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$""")

    fun parse(text: String): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = StringBuilder()
        var listItem: Triple<Int, String, StringBuilder>? = null
        var quote: StringBuilder? = null
        var tableRows = 0

        fun flush() {
            if (paragraph.isNotBlank()) blocks += MarkdownBlock.Paragraph(inline(paragraph.toString().trim()))
            paragraph.clear()
            listItem?.let { (depth, marker, body) -> blocks += MarkdownBlock.ListItem(depth, marker, inline(body.toString().trim())) }
            listItem = null
            quote?.let { if (it.isNotBlank()) blocks += MarkdownBlock.Quote(inline(it.toString().trim())) }
            quote = null
        }

        val lines = text.replace("\r\n", "\n").split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (Fence.containsMatchIn(line)) {
                flush()
                tableRows = 0
                val fence = Fence.find(line)!!.groupValues[1]
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                blocks += MarkdownBlock.Code(code.toString().trimEnd())
                i++
                continue
            }
            if (line.isBlank()) {
                flush()
                tableRows = 0
                i++
                continue
            }
            val trimmed = line.trim()
            if (trimmed.startsWith("|") || (tableRows > 0 && trimmed.contains('|'))) {
                flush()
                if (!TableSeparator.matches(line)) {
                    val cells = trimmed.trim('|').split('|').map { inline(it.trim()) }
                    blocks += MarkdownBlock.TableRow(cells, header = tableRows == 0 && i + 1 < lines.size && TableSeparator.matches(lines[i + 1]))
                }
                tableRows++
                i++
                continue
            }
            tableRows = 0
            val heading = HeadingLine.matchEntire(line)
            if (heading != null) {
                flush()
                blocks += MarkdownBlock.Heading(heading.groupValues[1].length, inline(heading.groupValues[2]))
                i++
                continue
            }
            if (RuleLine.matches(line)) {
                flush()
                blocks += MarkdownBlock.Rule
                i++
                continue
            }
            val listMatch = ListLine.matchEntire(line)
            if (listMatch != null) {
                flush()
                val indent = listMatch.groupValues[1].replace("\t", "    ").length
                val raw = listMatch.groupValues[2]
                val marker = if (raw.first().isDigit()) raw.dropLast(1) + "." else "•"
                listItem = Triple((indent / 2).coerceAtMost(3), marker, StringBuilder(listMatch.groupValues[3]))
                i++
                continue
            }
            val quoteMatch = QuoteLine.matchEntire(line)
            if (quoteMatch != null) {
                if (quote == null) flush()
                val q = quote ?: StringBuilder().also { quote = it }
                if (q.isNotEmpty()) q.append(' ')
                q.append(quoteMatch.groupValues[1])
                i++
                continue
            }
            // A continuation line: belongs to the open list item or quote, else to the paragraph.
            val open = listItem
            when {
                open != null -> open.third.append(' ').append(trimmed)
                quote != null -> quote!!.append(' ').append(trimmed)
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(trimmed)
                }
            }
            i++
        }
        flush()
        return blocks
    }

    /** Inline code first (its content stays literal), then links, then emphasis. */
    fun inline(text: String): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        var rest = text
        val code = Regex("`+([^`]+?)`+")
        while (true) {
            val m = code.find(rest) ?: break
            out += emphasis(links(rest.substring(0, m.range.first)))
            out += InlineSpan(m.groupValues[1], code = true)
            rest = rest.substring(m.range.last + 1)
        }
        out += emphasis(links(rest))
        return merge(out.filter { it.text.isNotEmpty() })
    }

    private val Link = Regex("""!?\[([^\]]*)]\(([^)\s]*)(?:\s+"[^"]*")?\)""")

    private fun links(text: String): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        var last = 0
        for (m in Link.findAll(text)) {
            if (m.range.first > last) out += InlineSpan(text.substring(last, m.range.first))
            out += InlineSpan(m.groupValues[1].ifEmpty { m.groupValues[2] }, link = true, url = m.groupValues[2].ifEmpty { null })
            last = m.range.last + 1
        }
        if (last < text.length) out += InlineSpan(text.substring(last))
        return out.flatMap(::autolinks)
    }

    private val BareUrl = Regex("""https?://[^\s<>()`]+[^\s<>()`.,;:!?'"]""")

    /** Bare `https://…` addresses in plain text become links, as GitHub-flavoured Markdown does. */
    private fun autolinks(span: InlineSpan): List<InlineSpan> {
        if (span.link || span.code) return listOf(span)
        val out = mutableListOf<InlineSpan>()
        var last = 0
        for (m in BareUrl.findAll(span.text)) {
            if (m.range.first > last) out += span.copy(text = span.text.substring(last, m.range.first))
            out += span.copy(text = m.value, link = true, url = m.value)
            last = m.range.last + 1
        }
        if (last < span.text.length) out += span.copy(text = span.text.substring(last))
        return out
    }

    private val Emphasis = listOf(
        Regex("""\*\*(?=\S)(.+?)(?<=\S)\*\*""") to { s: InlineSpan -> s.copy(bold = true) },
        Regex("""(?<![\w])__(?=\S)(.+?)(?<=\S)__(?![\w])""") to { s: InlineSpan -> s.copy(bold = true) },
        Regex("""~~(?=\S)(.+?)(?<=\S)~~""") to { s: InlineSpan -> s.copy(strike = true) },
        Regex("""(?<![*\w])\*(?=[^\s*])(.+?)(?<=[^\s*])\*(?![*\w])""") to { s: InlineSpan -> s.copy(italic = true) },
        Regex("""(?<![\w])_(?=\S)(.+?)(?<=\S)_(?![\w])""") to { s: InlineSpan -> s.copy(italic = true) },
    )

    private fun emphasis(spans: List<InlineSpan>): List<InlineSpan> = Emphasis.fold(spans) { acc, (regex, style) ->
        acc.flatMap { span ->
            if (span.code || span.link) return@flatMap listOf(span)
            val parts = mutableListOf<InlineSpan>()
            var last = 0
            for (m in regex.findAll(span.text)) {
                if (m.range.first > last) parts += span.copy(text = span.text.substring(last, m.range.first))
                parts += style(span.copy(text = m.groupValues[1]))
                last = m.range.last + 1
            }
            if (last < span.text.length) parts += span.copy(text = span.text.substring(last))
            parts
        }
    }

    private fun merge(spans: List<InlineSpan>): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        for (span in spans) {
            val prev = out.lastOrNull()
            if (prev != null && prev.copy(text = "") == span.copy(text = "")) out[out.lastIndex] = prev.copy(text = prev.text + span.text)
            else out += span
        }
        return out
    }

    /** Plain text of a span list, for previews and accessibility. */
    fun plain(spans: List<InlineSpan>): String = spans.joinToString("") { it.text }
}
