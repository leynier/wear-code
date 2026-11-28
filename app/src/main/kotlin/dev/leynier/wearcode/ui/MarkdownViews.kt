package dev.leynier.wearcode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import dev.leynier.wearcode.core.domain.InlineSpan
import dev.leynier.wearcode.core.domain.Markdown
import dev.leynier.wearcode.core.domain.MarkdownBlock

/** Parsing on every recomposition would redo the same work for each frame while scrolling. */
object MarkdownCache {
    private val cache = object : LinkedHashMap<String, List<MarkdownBlock>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MarkdownBlock>>?) = size > 128
    }

    fun parse(text: String): List<MarkdownBlock> = synchronized(cache) { cache.getOrPut(text) { Markdown.parse(text) } }
}

private val InlineCode = Color(0xFF2A2A30)
private val CodeText = Color(0xFFE6C07B)
private val LinkColor = Color(0xFF8AB4F8)

/** What a tapped link does; the app opens a chooser (phone or the watch's browser). Null keeps links inert. */
val LocalLinkHandler = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

fun annotated(spans: List<InlineSpan>, onLink: ((String) -> Unit)? = null): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val style = SpanStyle(
            fontWeight = if (span.bold) FontWeight.SemiBold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            background = if (span.code) InlineCode else Color.Unspecified,
            color = when {
                span.code -> CodeText
                span.link -> LinkColor
                else -> Color.Unspecified
            },
            textDecoration = when {
                span.strike -> TextDecoration.LineThrough
                span.link -> TextDecoration.Underline
                else -> null
            },
        )
        val url = span.url
        if (url != null && onLink != null) {
            withLink(androidx.compose.ui.text.LinkAnnotation.Clickable(tag = url, linkInteractionListener = { onLink(url) })) {
                withStyle(style) { append(span.text) }
            }
        } else {
            withStyle(style) { append(span.text) }
        }
    }
}

/** Message text keeps a straight left edge: centred paragraphs are hard to read. */
@Composable
fun MarkdownBlockView(block: MarkdownBlock, modifier: Modifier = Modifier) {
    val typography = MaterialTheme.typography
    val onLink = LocalLinkHandler.current
    fun annotated(spans: List<InlineSpan>) = annotated(spans, onLink)
    // The theme already scales the type to the user's text size.
    val body = typography.bodyMedium
    val small = typography.bodySmall
    when (block) {
        is MarkdownBlock.Paragraph -> Text(annotated(block.spans), style = body, modifier = modifier.fillMaxWidth())
        is MarkdownBlock.Heading -> Text(
            annotated(block.spans),
            style = if (block.level <= 2) typography.titleMedium else typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = modifier.fillMaxWidth().padding(top = 2.dp),
        )
        is MarkdownBlock.ListItem -> Row(modifier.fillMaxWidth().padding(start = (block.depth * 12).dp)) {
            Text(
                block.marker,
                style = body,
                color = if (block.marker == "•") Muted else Accent,
                modifier = Modifier.width(if (block.marker.length > 2) 28.dp else 18.dp),
            )
            Text(annotated(block.spans), style = body, modifier = Modifier.weight(1f))
        }
        is MarkdownBlock.Quote -> Row(modifier.fillMaxWidth()) {
            Box(Modifier.width(3.dp).height(20.dp).background(Muted, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(8.dp))
            Text(annotated(block.spans), style = body, fontStyle = FontStyle.Italic, color = Muted, modifier = Modifier.weight(1f))
        }
        is MarkdownBlock.Code -> Text(
            block.text,
            fontFamily = FontFamily.Monospace,
            style = small,
            color = CodeText,
            modifier = modifier.fillMaxWidth().background(CodeContainer, RoundedCornerShape(10.dp)).padding(8.dp),
        )
        is MarkdownBlock.TableRow -> Text(
            buildAnnotatedString {
                block.cells.forEachIndexed { index, cell ->
                    if (index > 0) withStyle(SpanStyle(color = Muted)) { append("  ·  ") }
                    if (block.header) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(annotated(cell)) } else append(annotated(cell))
                }
            },
            style = small,
            modifier = modifier.fillMaxWidth(),
        )
        MarkdownBlock.Rule -> Box(modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Muted.copy(alpha = 0.4f)))
    }
}

/** All blocks in one column, for short texts that sit in a single card (user messages, prompts). */
@Composable
fun MarkdownColumn(blocks: List<MarkdownBlock>, modifier: Modifier = Modifier) {
    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(4.dp))
            MarkdownBlockView(block)
        }
    }
}

/** One list item per block, so the crown scrolls a long answer smoothly instead of jumping over one huge item. */
fun TransformingLazyColumnScope.markdownItems(keyPrefix: String, blocks: List<MarkdownBlock>) {
    blocks.forEachIndexed { index, block ->
        item(key = "$keyPrefix-$index") { MarkdownBlockView(block, Modifier.padding(horizontal = 14.dp, vertical = 1.dp)) }
    }
}
