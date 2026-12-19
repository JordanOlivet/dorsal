package io.lakio.dorsal.ui.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.highlightedCodeBlock
import com.mikepenz.markdown.compose.elements.highlightedCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.model.rememberMarkdownState

/**
 * The one place the screens name the Markdown library (ADR-008): a message's text as Markdown, with
 * the highlighted code blocks of the `-code` module. The conversation replaces the streamed item
 * whole at every event, so the text arrives complete and the state re-parses it; this wrapper is
 * where a streaming state would go if that re-parse ever cost too much.
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val components = markdownComponents(
        codeBlock = highlightedCodeBlock,
        codeFence = highlightedCodeFence,
    )
    Markdown(
        markdownState = rememberMarkdownState(text),
        components = components,
        modifier = modifier,
    )
}
