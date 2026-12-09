package io.github.currencortex.music.data.qishui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ORIGINAL = "~tplv-b829550vbb-image.image"
private const val RESIZE = "~tplv-b829550vbb-resize:"
private const val DEFAULT_SIZE = 720
private const val DEFAULT_SUFFIX = "${RESIZE}$DEFAULT_SIZE:$DEFAULT_SIZE.webp"

internal fun qishuiCoverAtSize(url: HttpUrl, pixels: Int): String? {
    if (url.host != "p3-luna.douyinpic.com" && url.host != "p6-luna.douyinpic.com") return null
    val path = url.encodedPath
    if (!url.isHttps || url.encodedQuery != null || !path.startsWith("/img/")) return null
    val suffix = when {
        path.endsWith(ORIGINAL) -> ORIGINAL
        path.endsWith(DEFAULT_SUFFIX) -> DEFAULT_SUFFIX
        else -> return null
    }
    val maxSize = pixels.coerceIn(32, 1200)
    val displaySize = minOf(maxSize, DEFAULT_SIZE)
    return url.newBuilder().encodedPath(path.removeSuffix(suffix) + "${RESIZE}$displaySize:$displaySize.webp").build().toString()
}

internal fun qishuiArtwork(raw: JsonElement?): String {
    fun https(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull
        ?.takeIf { it.length <= 4096 && it.startsWith("https://") && it.toHttpUrlOrNull() != null }

    https(raw)?.let { return it }
    val image = raw as? JsonObject ?: return ""
    val uri = (image["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val template = (image["template_prefix"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val urls = image["urls"] as? JsonArray ?: return ""
    for (candidate in urls) {
        val url = https(candidate) ?: continue
        if (!url.endsWith('/')) return qishuiCoverAtSize(url.toHttpUrlOrNull() ?: continue, DEFAULT_SIZE) ?: url
        if (uri.isBlank()) continue
        val whole = url + uri + if (template.isBlank()) "" else "~$template-image.image"
        if (whole.length > 4096) continue
        val parsed = whole.toHttpUrlOrNull() ?: continue
        return qishuiCoverAtSize(parsed, DEFAULT_SIZE) ?: whole
    }
    return ""
}
