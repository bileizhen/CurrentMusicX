package io.github.currencortex.music.feature.update

import androidx.compose.ui.text.SpanStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownFenceTest {
    private fun code(text: String) = MarkdownBlock(MarkdownKind.CODE, text)
    private fun text(text: String) = MarkdownBlock(MarkdownKind.TEXT, text)

    @Test fun oneLineTripleBackticksDoNotSwallowTheRest() {
        assertEquals(listOf(text("```adb logcat``` 运行后"), MarkdownBlock(MarkdownKind.HEADING, "标题", 2), text("正文")),
            markdownBlocks("```adb logcat``` 运行后\n## 标题\n正文"))
    }

    @Test fun longerFenceIsClosedByItsOwnLength() {
        assertEquals(listOf(code("a"), text("之后")), markdownBlocks("````\na\n````\n之后"))
    }

    @Test fun longerFenceKeepsShorterFencesInside() {
        assertEquals(listOf(code("```\na\n```"), text("之后")), markdownBlocks("````md\n```\na\n```\n````\n之后"))
    }

    @Test fun ordinaryFencesStillWork() {
        assertEquals(listOf(code("val a = `b`"), text("之后")), markdownBlocks("```kotlin\nval a = `b`\n```\n之后"))
        assertEquals(listOf(code("```\na"), text("之后")), markdownBlocks("~~~\n```\na\n~~~\n之后"))
        assertEquals(listOf(code("还没写完")), markdownBlocks("```\n还没写完"))
    }

    @Test fun codeSpansDropEveryDelimiter() {
        fun plain(source: String) = inlineMarkdown(source, SpanStyle()) {}.text
        assertEquals("先 adb logcat 再试", plain("先 ```adb logcat``` 再试"))
        assertEquals("先 a 再 b", plain("先 `a` 再 ``b``"))
    }
}
