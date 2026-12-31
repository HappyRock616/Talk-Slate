package app.talkslate.tts.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.talkslate.tts.reader.ReadingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A paragraph as it is shown. What is read is always [text]. */
data class ShownParagraph(val text: String, val kind: Kind = Kind.Body) {
    enum class Kind { Body, Title, Heading, Quote, ListItem }
}

/** The text being read, with the sentence one hears marked and in view. Tapping a paragraph reads on from there. */
@Composable
fun ReadingText(
    paragraphs: List<ShownParagraph>,
    state: ReadingState,
    sentences: (String) -> List<Sentence>,
    size: Int,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(18.dp),
    onTap: (Int) -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(state.index, state.active) {
        if (state.active && !list.shows(state.index)) list.animateScrollToItem(state.index)
    }
    LazyColumn(modifier, list, padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(paragraphs) { i, p ->
            val here = state.active && i == state.index
            Paragraph(p, state.at.takeIf { here }, sentences, size, Modifier.quietClick { onTap(i) })
        }
    }
}

private fun LazyListState.shows(index: Int) = layoutInfo.visibleItemsInfo.any { it.index == index }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Paragraph(p: ShownParagraph, at: Float?, sentences: (String) -> List<Sentence>, size: Int, modifier: Modifier) {
    val c = Slate.colors
    val view = remember { BringIntoViewRequester() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // Only the paragraph being read is taken apart.
    val parts by produceState(emptyList<Sentence>(), p.text, at != null) {
        if (at != null && value.isEmpty()) value = withContext(Dispatchers.Default) { sentences(p.text) }
    }
    val heard = if (at == null) null else parts.lastOrNull { it.at <= at } ?: parts.firstOrNull()
    LaunchedEffect(heard, layout) {
        val shown = layout ?: return@LaunchedEffect
        if (heard == null || heard.end > shown.layoutInput.text.length) return@LaunchedEffect
        val first = shown.getLineForOffset(heard.start)
        val last = shown.getLineForOffset(heard.end)
        view.bringIntoView(Rect(0f, shown.getLineTop(first), shown.size.width.toFloat(), shown.getLineBottom(last) + size))
    }
    val scale = when (p.kind) {
        ShownParagraph.Kind.Title -> 1.35f
        ShownParagraph.Kind.Heading -> 1.15f
        else -> 1f
    }
    Text(
        buildAnnotatedString {
            append(p.text)
            if (heard != null) addStyle(SpanStyle(background = c.highlight), heard.start, heard.end)
        },
        modifier.bringIntoViewRequester(view)
            .padding(start = if (p.kind == ShownParagraph.Kind.Quote || p.kind == ShownParagraph.Kind.ListItem) 16.dp else 0.dp),
        color = if (p.kind == ShownParagraph.Kind.Quote) c.muted else c.text,
        fontSize = (size * scale).sp,
        lineHeight = (size * scale * 1.5f).sp,
        fontWeight = if (scale > 1f) FontWeight.SemiBold else null,
        onTextLayout = { layout = it },
    )
}

/** A sentence of a paragraph: where it is in the text, and how far into the speech it starts, 0 to 1. */
data class Sentence(val start: Int, val end: Int, val at: Float)

object Sentences {
    private val END = Regex("(?<=[.!?…][\"'”’)\\]]?)\\s+(?=[\\p{Lu}\\p{N}\"'“‘(\\[])|\\n+")

    /**
     * [text]'s sentences. [spoken] gives each as it is read aloud: "$5" is
     * short on the screen and long to say.
     */
    fun of(text: String, spoken: (String) -> String): List<Sentence> {
        val ends = END.findAll(text).map { it.range.first to it.range.last + 1 }.toList() + (text.length to text.length)
        var start = 0
        val spans = ends.mapNotNull { (end, next) ->
            (start until end).also { start = next }.takeIf { text.substring(it).isNotBlank() }
        }
        val lengths = spans.map { spoken(text.substring(it)).length }
        val total = lengths.sum().coerceAtLeast(1)
        var before = 0
        return spans.mapIndexed { i, span ->
            Sentence(span.first, span.last + 1, before.toFloat() / total).also { before += lengths[i] }
        }
    }
}
