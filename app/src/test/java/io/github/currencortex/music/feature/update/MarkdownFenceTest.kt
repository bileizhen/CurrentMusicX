package io.github.currencortex.music.feature.update

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownFenceTest {
    private fun code(text: String) = MarkdownBlock(MarkdownKind.CODE, text)
    private fun text(text: String) = MarkdownBlock(MarkdownKind.TEXT, text)
    private fun render(source: String) = inlineMarkdown(source, SpanStyle()) {}
    private fun codeSpans(source: String): List<String> {
        val rendered = render(source)
        return rendered.spanStyles
            .filter { it.item.fontFamily == FontFamily.Monospace }
            .map { rendered.text.substring(it.start, it.end) }
    }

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
        assertEquals("先 adb logcat 再试", render("先 ```adb logcat``` 再试").text)
        assertEquals(listOf("adb logcat"), codeSpans("先 ```adb logcat``` 再试"))
        assertEquals("先 a 再 b", render("先 `a` 再 ``b``").text)
        assertEquals(listOf("a", "b"), codeSpans("先 `a` 再 ``b``"))
    }

    @Test fun codeSpansRequireMatchingDelimiterLengths() {
        assertEquals("用 foo ` bar 示例", render("用 ``foo ` bar`` 示例").text)
        assertEquals(listOf("foo ` bar"), codeSpans("用 ``foo ` bar`` 示例"))

        assertEquals("用 a ``` b 示例", render("用 ``a ``` b`` 示例").text)
        assertEquals(listOf("a ``` b"), codeSpans("用 ``a ``` b`` 示例"))

        assertEquals("用 `foo` 示例", render("用 `` `foo` `` 示例").text)
        assertEquals(listOf("`foo`"), codeSpans("用 `` `foo` `` 示例"))

        assertEquals("示例 ```adb logcat``` 运行后 完成", render("示例 ` ```adb logcat``` 运行后 ` 完成").text)
        assertEquals(listOf("```adb logcat``` 运行后"), codeSpans("示例 ` ```adb logcat``` 运行后 ` 完成"))

        assertEquals("```a``", render("```a``").text)
        assertEquals(emptyList<String>(), codeSpans("```a``"))

        assertEquals("``a```", render("``a```").text)
        assertEquals(emptyList<String>(), codeSpans("``a```"))

        assertEquals("```未闭合 ok", render("```未闭合 `ok`").text)
        assertEquals(listOf("ok"), codeSpans("```未闭合 `ok`"))

        assertEquals("  和   ", render("` ` 和 ``  ``").text)
        assertEquals(listOf(" ", "  "), codeSpans("` ` 和 ``  ``"))
    }

    @Test fun inlineStylesAndAutoLinksRemainIntactAfterGroupShift() {
        val rendered = render("**粗体** *斜体* _下斜_ [链接](https://example.com) <https://example.org> https://example.net。")
        assertEquals("粗体 斜体 下斜 链接 https://example.org https://example.net。", rendered.text)
        assertEquals(listOf("粗体"), rendered.spanStyles.filter { it.item.fontWeight == FontWeight.SemiBold }
            .map { rendered.text.substring(it.start, it.end) })
        assertEquals(listOf("斜体", "下斜"), rendered.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }
            .map { rendered.text.substring(it.start, it.end) })
        assertEquals(listOf("https://example.com", "https://example.org", "https://example.net"),
            rendered.getLinkAnnotations(0, rendered.length).map { (it.item as LinkAnnotation.Clickable).tag })
    }

    @Test fun htmlCommentsInsideCodeSpansRespectDelimiterLength() {
        assertEquals(listOf(text("`a ``` <!-- keep --> b`")),
            markdownBlocks("`a ``` <!-- keep --> b` <!-- drop -->"))
        assertEquals(listOf(text("``a ` <!-- keep --> ` b``")),
            markdownBlocks("``a ` <!-- keep --> ` b`` <!-- drop -->"))
    }
}
