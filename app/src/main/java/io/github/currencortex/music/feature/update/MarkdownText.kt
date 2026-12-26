// Adapted from XBlocker ui/MarkdownText.kt (MIT, Copyright 2026 XBlocker contributors).
package io.github.currencortex.music.feature.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.currencortex.music.ui.theme.MusicTypographySpacing
import io.github.suqi8.coui.kmp.basic.HorizontalDivider
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import io.github.suqi8.coui.kmp.basic.TextButton

/** Ordered-list items: the number is kept so the rendering stays readable when copied. */
private val orderedItem = Regex("""^(\d{1,3})[.)]\s+(.+)$""")
private val heading = Regex("""^(#{1,6})\s+(.+)$""")
internal enum class MarkdownKind { TEXT, HEADING, BULLET, ORDERED, RULE, CODE, QUOTE, IMAGE }
internal data class MarkdownBlock(val kind: MarkdownKind, val text: String = "", val level: Int = 0,
    val number: String = "", val imageUrl: String = "")
private val imageSyntax = Regex("""!\[([^]]*)]\(\s*(<[^>]+>|[^\s)]+)(?:\s+["'][^"']*["'])?\s*\)|<img\b[^>]*>""", RegexOption.IGNORE_CASE)
private val imageAttributes = Regex("""\b(src|alt)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
private fun imageBlock(match: MatchResult): MarkdownBlock {
    val html = match.value.startsWith("<")
    val attributes = if (html) imageAttributes.findAll(match.value).associate { attribute ->
        attribute.groupValues[1].lowercase() to attribute.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
    } else emptyMap()
    val alt = if (html) attributes["alt"].orEmpty() else match.groupValues[1]
    val url = (if (html) attributes["src"].orEmpty() else match.groupValues[2].removeSurrounding("<", ">"))
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
    val safe = url.toHttpUrlOrNull()?.let { it.scheme == "https" && it.username.isEmpty() && it.password.isEmpty() } == true
    return if (safe) MarkdownBlock(MarkdownKind.IMAGE, alt, imageUrl = url)
    else MarkdownBlock(MarkdownKind.TEXT, alt.ifBlank { "图片地址不可用" })
}

/**
 * The marker run opening a fenced code block, or null. Text after a backtick fence cannot contain
 * backticks, so a one-line ```code``` stays inline instead of swallowing everything after it.
 */
private fun openingFence(line: String): String? {
    val mark = line.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    val run = line.takeWhile { it == mark }
    return run.takeIf { it.length >= 3 && (mark == '~' || '`' !in line.substring(it.length)) }
}

/** A closing fence uses the same marker and is at least as long as the opening one. */
private fun closesFence(line: String, fence: String): Boolean =
    line.length >= fence.length && line.all { it == fence[0] }

/** Finds the start index of the next run of exactly [count] backticks at or after [start], or -1. */
private fun findClosingBackticks(text: String, start: Int, count: Int): Int {
    var index = start
    while (index < text.length) {
        if (text[index] == '`') {
            var end = index + 1
            while (end < text.length && text[end] == '`') end++
            if (end - index == count) return index
            index = end
        } else index++
    }
    return -1
}

internal fun markdownBlocks(markdown: String): List<MarkdownBlock> {
    val blocks = mutableListOf<MarkdownBlock>()
    var fence: String? = null
    var inComment = false
    val code = mutableListOf<String>()
    fun visibleLine(raw: String): String = buildString {
        var index = 0
        while (index < raw.length) {
            when {
                inComment -> {
                    val end = raw.indexOf("-->", index)
                    if (end < 0) break
                    inComment = false
                    index = end + 3
                }
                raw.startsWith("<!--", index) -> { inComment = true; index += 4 }
                raw[index] == '`' -> {
                    var runEnd = index + 1
                    while (runEnd < raw.length && raw[runEnd] == '`') runEnd++
                    val count = runEnd - index
                    val close = findClosingBackticks(raw, runEnd, count)
                    val next = if (close < 0) runEnd else close + count
                    append(raw.substring(index, next)); index = next
                }
                else -> append(raw[index++])
            }
        }
    }
    fun appendText(line: String) {
        val title = heading.matchEntire(line)
        val ordered = orderedItem.matchEntire(line)
        val block = when {
            line.isBlank() -> return
            line.length >= 3 && line.all { it == '-' || it == '*' || it == '_' } -> MarkdownBlock(MarkdownKind.RULE)
            title != null -> MarkdownBlock(MarkdownKind.HEADING, title.groupValues[2], title.groupValues[1].length)
            line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ") -> MarkdownBlock(MarkdownKind.BULLET, line.substring(2))
            ordered != null -> MarkdownBlock(MarkdownKind.ORDERED, ordered.groupValues[2], number = ordered.groupValues[1])
            line.startsWith("> ") -> MarkdownBlock(MarkdownKind.QUOTE, line.substring(2))
            else -> MarkdownBlock(MarkdownKind.TEXT, line)
        }
        blocks += block
    }
    for (raw in markdown.replace("\r\n", "\n").lines()) {
        if (fence != null) {
            val line = raw.trim()
            if (closesFence(line, fence)) {
                blocks += MarkdownBlock(MarkdownKind.CODE, code.joinToString("\n")); code.clear(); fence = null
            } else code += raw
            continue
        }
        val line = visibleLine(raw).trim()
        fence = openingFence(line)
        if (fence != null) continue
        var cursor = 0
        for (image in imageSyntax.findAll(line)) {
            appendText(line.substring(cursor, image.range.first).trim())
            val block = imageBlock(image)
            blocks += if (block.kind == MarkdownKind.IMAGE && blocks.count { it.kind == MarkdownKind.IMAGE } >= 8)
                MarkdownBlock(MarkdownKind.TEXT, block.text.ifBlank { "更多图片请查看发布页面" }) else block
            cursor = image.range.last + 1
        }
        appendText(line.substring(cursor).trim())
    }
    if (fence != null) blocks += MarkdownBlock(MarkdownKind.CODE, code.joinToString("\n"))
    return blocks
}

/** The dialog title already includes the release version. */
internal fun stripVersionHeadings(version: String, notes: String): String {
    if (version.isBlank()) return notes
    val versionHeading = Regex("^#{1,6}\\s+v?${Regex.escape(version)}\\s*$")
    return notes.lines().filterNot { versionHeading.matches(it.trim()) }.joinToString("\n").trim()
}

/**
 * Renders the markdown subset that release notes actually use: ##/### headings,
 * "- " bullets, "1. " ordered items, --- rules, **bold**, `code` spans and
 * [label](url) links, HTTPS Markdown images and GitHub's HTML img tags. Anything else stays plain text, so unknown syntax degrades
 * to readable content instead of breaking layout.
 */
@Composable
internal fun MarkdownText(markdown: String, modifier: Modifier = Modifier, onLinkClick: ((String) -> Unit)? = null,
                          compact: Boolean = false, allowImages: Boolean = true) {
    val context = LocalContext.current
    val linkStyle = SpanStyle(color = COUITheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    val blocks = remember(markdown, allowImages) { markdownBlocks(markdown).map {
        if (!allowImages && it.kind == MarkdownKind.IMAGE) MarkdownBlock(MarkdownKind.TEXT, it.text) else it
    } }
    val onLink: (String) -> Unit = onLinkClick ?: { openLink(context, it) }
    val bodyStyle = if (compact) MusicTheme.typography.bodyPrimary else MusicTheme.typography.bodyReading
    val orderedNumberStyle = bodyStyle.copy(fontFeatureSettings = "tnum, lnum, kern")
    Column(modifier.fillMaxWidth().widthIn(max = MusicTypographySpacing.ProseMaxWidth), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEachIndexed { index, block ->
            when (block.kind) {
                MarkdownKind.IMAGE -> ReleaseNoteImage(block.imageUrl, block.text, compact)
                MarkdownKind.RULE ->
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                MarkdownKind.HEADING -> Text(inlineMarkdown(block.text, linkStyle, onLink),
                    modifier = Modifier.padding(top = if (index == 0) 0.dp else 14.dp, bottom = 0.dp),
                    style = if (compact) when (block.level) {
                        1 -> MusicTheme.typography.sectionTitle
                        2 -> MusicTheme.typography.subsectionTitle
                        else -> MusicTheme.typography.trackTitle
                    } else when (block.level) {
                        1 -> MusicTheme.typography.pageTitle
                        2 -> MusicTheme.typography.sectionTitle
                        3 -> MusicTheme.typography.subsectionTitle
                        else -> MusicTheme.typography.trackTitle
                    })
                MarkdownKind.BULLET -> Row {
                    Text("•  ", style = bodyStyle)
                    Text(inlineMarkdown(block.text, linkStyle, onLink), modifier = Modifier.weight(1f),
                        style = bodyStyle)
                }
                MarkdownKind.ORDERED -> Row {
                    Text("${block.number}.  ", style = orderedNumberStyle)
                    Text(inlineMarkdown(block.text, linkStyle, onLink), modifier = Modifier.weight(1f),
                        style = bodyStyle)
                }
                MarkdownKind.CODE -> Text(block.text, style = MusicTheme.typography.codeInline, modifier = Modifier.padding(8.dp))
                MarkdownKind.QUOTE -> Text(inlineMarkdown(block.text, linkStyle, onLink), modifier = Modifier.padding(start = 12.dp),
                    style = if (compact) MusicTheme.typography.bodySecondary else MusicTheme.typography.bodyPrimary,
                    color = COUITheme.colorScheme.labelSecondaryVariant)
                MarkdownKind.TEXT -> Text(inlineMarkdown(block.text, linkStyle, onLink), style = bodyStyle)
            }
        }
    }
}

@Composable
private fun ReleaseNoteImage(url: String, alt: String, compact: Boolean = false) {
    val context = LocalContext.current
    var attempt by remember(url) { mutableIntStateOf(0) }
    var loaded by remember(url, attempt) { mutableStateOf(false) }
    var failed by remember(url, attempt) { mutableStateOf(false) }
    var ratio by remember(url) { mutableFloatStateOf(16f / 9f) }
    val imageSize = if (compact) Modifier.heightIn(max = 152.dp).aspectRatio(16f / 9f)
        else Modifier.heightIn(max = 240.dp).aspectRatio(ratio)
    Box(Modifier.fillMaxWidth().then(imageSize)
        .clip(RoundedCornerShape(16.dp)).background(COUITheme.colorScheme.labelPrimary.copy(alpha = .05f))
        .testTag("update_note_image"), contentAlignment = Alignment.Center) {
        AsyncImage(model = remember(context, url, attempt) {
            ImageRequest.Builder(context).data(url).size(1200, 1200)
                .memoryCacheKey("release-note:$url:$attempt").diskCacheKey("release-note:$url:$attempt").build()
        }, contentDescription = alt.ifBlank { "版本更新图片" }, contentScale = if (compact) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.matchParentSize(), onSuccess = {
                loaded = true
                if (it.result.image.height > 0) ratio = (it.result.image.width.toFloat() / it.result.image.height).coerceIn(.35f, 3f)
            }, onError = { failed = true })
        if (failed) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("图片暂时无法加载", style = MusicTheme.typography.bodyCompact, modifier = Modifier.testTag("update_note_image_error"))
            TextButton("重新加载图片", onClick = { attempt++ },
                material = io.github.suqi8.coui.kmp.basic.ButtonMaterial.None)
        } else if (!loaded) Text("图片加载中…", style = MusicTheme.typography.bodyCompact,
            color = COUITheme.colorScheme.labelSecondaryVariant)
    }
}

private val inlineSyntax = Regex("""\*\*(.+?)\*\*|\[([^]]+)]\(([^)]+)\)|(?<!`)(`++)(.+?)(?<!`)\4(?!`)|(?<!\*)\*([^*]+)\*(?!\*)|(?<!_)_([^_]+)_(?!_)|<(https?://[^\s<>]+)>|(https?://[^\s<>]+)""")

/** Strips one CommonMark padding space from each end when the span isn't all spaces. */
private fun codeSpanText(raw: String): String =
    if (raw.length >= 2 && raw.startsWith(' ') && raw.endsWith(' ') && raw.any { it != ' ' })
        raw.substring(1, raw.length - 1)
    else raw

/** GitHub-generated notes use bare PR URLs; retain their targets with compact readable labels. */
private fun webLinkLabel(url: String): String {
    val parsed = url.toHttpUrlOrNull() ?: return url
    if (parsed.host != "github.com") return url
    val parts = parsed.pathSegments
    if (parts.size == 4 && parts[2] == "pull" && parts[3].all { it.isDigit() } && parts[3].isNotEmpty()) {
        val repo = "${parts[0]}/${parts[1]}"
        return if (repo == "${io.github.currencortex.music.core.config.AppMetadata.RELEASES_OWNER}/${io.github.currencortex.music.core.config.AppMetadata.RELEASES_REPO}")
            "#${parts[3]}" else "$repo#${parts[3]}"
    }
    if (parts.size == 4 && parts[2] == "compare") return "完整改动"
    return url
}

private fun bareUrlEnd(value: String): String {
    var url = value.trimEnd('.', ',', ';', ':', '!', '，', '。', '；', '！', '、')
    while (url.endsWith(')') && url.count { it == ')' } > url.count { it == '(' }) url = url.dropLast(1)
    return url
}

/** Inline parser kept free of composition so the supported subset can be unit tested. */
internal fun inlineMarkdown(text: String, linkStyle: SpanStyle, onLinkClick: (String) -> Unit): AnnotatedString {
    val builder = AnnotatedString.Builder()
    var cursor = 0
    while (cursor < text.length) {
        val match = inlineSyntax.find(text, cursor) ?: run { builder.append(text.substring(cursor)); return builder.toAnnotatedString() }
        builder.append(text.substring(cursor, match.range.first))
        val bold = match.groups[1]
        val code = match.groups[5]
        val italic = match.groups[6] ?: match.groups[7]
        val autoLink = match.groups[8] ?: match.groups[9]
        when {
            bold != null -> {
                val start = builder.length
                builder.append(bold.value)
                builder.addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, builder.length)
            }
            code != null -> {
                val start = builder.length
                builder.append(codeSpanText(code.value))
                builder.addStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.86.em, fontFeatureSettings = "tnum, lnum"), start, builder.length)
            }
            italic != null -> {
                val start = builder.length
                builder.append(italic.value)
                builder.addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, builder.length)
            }
            else -> {
                val start = builder.length
                val url = if (autoLink != null) {
                    if (match.groups[9] != null) bareUrlEnd(autoLink.value) else autoLink.value
                } else match.groupValues[3]
                builder.append(if (autoLink != null && isWebLink(url)) webLinkLabel(url)
                    else if (autoLink != null) url else match.groupValues[2])
                if (isWebLink(url)) {
                    builder.addStyle(linkStyle, start, builder.length)
                    builder.addLink(LinkAnnotation.Clickable(tag = url, styles = TextLinkStyles(linkStyle),
                        linkInteractionListener = { onLinkClick(url) }), start, builder.length)
                }
                if (match.groups[9] != null) builder.append(autoLink!!.value.removePrefix(url))
            }
        }
        cursor = match.range.last + 1
    }
    return builder.toAnnotatedString()
}

private fun isWebLink(url: String): Boolean = url.toHttpUrlOrNull()?.let { it.username.isBlank() && it.password.isBlank() } == true

private fun openLink(context: Context, url: String) {
    if (!isWebLink(url)) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

