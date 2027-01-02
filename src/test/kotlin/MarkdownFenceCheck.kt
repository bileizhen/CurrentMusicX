import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import io.github.currencortex.music.feature.update.MarkdownBlock
import io.github.currencortex.music.feature.update.MarkdownKind
import io.github.currencortex.music.feature.update.inlineMarkdown
import io.github.currencortex.music.feature.update.markdownBlocks

private fun code(text: String) = MarkdownBlock(MarkdownKind.CODE, text)
private fun text(text: String) = MarkdownBlock(MarkdownKind.TEXT, text)

private fun blocks(source: String, vararg expected: MarkdownBlock) {
    val actual = markdownBlocks(source)
    check(actual == expected.toList()) { "$source\n$actual" }
}

private fun inline(source: String, expected: String, vararg codeSpans: String) {
    val rendered = inlineMarkdown(source, SpanStyle()) {}
    val spans = rendered.spanStyles.filter { it.item.fontFamily == FontFamily.Monospace }
        .map { rendered.text.substring(it.start, it.end) }
    check(rendered.text == expected && spans == codeSpans.toList()) { "$source\n${rendered.text}\n$spans" }
}

/** Posts and release notes: a one-line ```code``` must not turn the rest of the text into code. */
internal fun markdownFenceCheck() {
    blocks("```adb logcat``` 运行后\n## 标题\n正文",
        text("```adb logcat``` 运行后"), MarkdownBlock(MarkdownKind.HEADING, "标题", 2), text("正文"))

    // A fence is closed by the same marker, at least as long as the opening one.
    blocks("````\na\n````\n之后", code("a"), text("之后"))
    blocks("````md\n```\na\n```\n````\n之后", code("```\na\n```"), text("之后"))
    blocks("```kotlin\nval a = `b`\n```\n之后", code("val a = `b`"), text("之后"))
    blocks("~~~\n```\na\n~~~\n之后", code("```\na"), text("之后"))
    blocks("```\n还没写完", code("还没写完"))

    // Comments are kept inside code spans and dropped outside them.
    blocks("`a ``` <!-- keep --> b` <!-- drop -->", text("`a ``` <!-- keep --> b`"))
    blocks("``a ` <!-- keep --> ` b`` <!-- drop -->", text("``a ` <!-- keep --> ` b``"))

    inline("先 ```adb logcat``` 再试", "先 adb logcat 再试", "adb logcat")
    inline("先 `a` 再 ``b``", "先 a 再 b", "a", "b")
    inline("用 ``foo ` bar`` 示例", "用 foo ` bar 示例", "foo ` bar")
    inline("用 `` `foo` `` 示例", "用 `foo` 示例", "`foo`")
    inline("```a``", "```a``")
    inline("```未闭合 `ok`", "```未闭合 ok", "ok")
    inline("` ` 和 ``  ``", "  和   ", " ", "  ")

    // The other inline styles and links behave as before.
    val rendered = inlineMarkdown(
        "**粗体** *斜体* _下斜_ [链接](https://example.com) <https://example.org> https://example.net。", SpanStyle()) {}
    check(rendered.text == "粗体 斜体 下斜 链接 https://example.org https://example.net。") { rendered.text }
    check(rendered.spanStyles.filter { it.item.fontWeight == FontWeight.SemiBold }
        .map { rendered.text.substring(it.start, it.end) } == listOf("粗体"))
    check(rendered.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }
        .map { rendered.text.substring(it.start, it.end) } == listOf("斜体", "下斜"))
    check(rendered.getLinkAnnotations(0, rendered.length).map { (it.item as LinkAnnotation.Clickable).tag } ==
        listOf("https://example.com", "https://example.org", "https://example.net"))
    println("PASS MarkdownFenceCheck")
}
