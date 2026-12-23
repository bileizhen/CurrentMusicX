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
private val resizedSuffix = Regex("""${RESIZE}(\d{2,4}):\1\.webp$""")

private fun qishuiCoverBase(url: HttpUrl): String? {
    if (url.host != "p3-luna.douyinpic.com" && url.host != "p6-luna.douyinpic.com") return null
    val path = url.encodedPath
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.encodedQuery != null || !path.startsWith("/img/")
    ) return null
    val suffix = if (path.endsWith(ORIGINAL)) ORIGINAL else resizedSuffix.find(path)?.value ?: return null
    return path.removeSuffix(suffix)
}

internal fun qishuiOriginalCover(url: HttpUrl): String? {
    val base = qishuiCoverBase(url) ?: return null
    return url.newBuilder().encodedPath(base + ORIGINAL).build().toString()
}

internal fun qishuiCoverAtSize(url: HttpUrl, pixels: Int): String? {
    val base = qishuiCoverBase(url) ?: return null
    val displaySize = pixels.coerceIn(32, DEFAULT_SIZE)
    return url.newBuilder().encodedPath(base + "${RESIZE}$displaySize:$displaySize.webp").build().toString()
}

internal fun qishuiArtwork(raw: JsonElement?): String {
    fun https(element: JsonElement?): String? = (element as? JsonPrimitive)?.contentOrNull
        ?.takeIf { it.length <= 4096 && it.startsWith("https://") && it.toHttpUrlOrNull() != null }

    https(raw)?.let { url ->
        return url.toHttpUrlOrNull()?.let { qishuiCoverAtSize(it, DEFAULT_SIZE) } ?: url
    }
    val image = raw as? JsonObject ?: return ""
    val uri = (image["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val template = (image["template_prefix"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val urls = image["urls"] as? JsonArray ?: return ""
    var fallback: String? = null
    for (candidate in urls) {
        val url = https(candidate) ?: continue
        val whole = if (url.endsWith('/')) {
            if (uri.isBlank()) continue
            url + uri + if (template.isBlank()) "" else "~$template-image.image"
        } else url
        if (whole.length > 4096) continue
        val parsed = whole.toHttpUrlOrNull() ?: continue
        qishuiCoverAtSize(parsed, DEFAULT_SIZE)?.let { return it }
        if (fallback == null) fallback = whole
    }
    return fallback.orEmpty()
}
