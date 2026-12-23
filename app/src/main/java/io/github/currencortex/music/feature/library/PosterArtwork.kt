package io.github.currencortex.music.feature.library

import io.github.currencortex.music.data.qishui.qishuiOriginalCover
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val kugouSize = Regex("""^(/(?:soft/collection|stdmusic|stdalbum|singer|singerhead|custom|rank)/)[1-9]\d{1,3}/""")
private val qqSize = Regex("""^/music/photo_new/T00[12]R\d+x\d+(?=M000)""")

// Only expand known thumbnail formats. Signed URLs and local artwork pass through.
internal fun posterArtworkUrl(cover: String, pixels: Int): String {
    val url = cover.toHttpUrlOrNull() ?: return cover
    val host = url.host
    if (host == "music.126.net" || host.endsWith(".music.126.net")) {
        if (url.queryParameterNames.any { it != "param" }) return cover
        return url.newBuilder().scheme("https").setQueryParameter("param", "${pixels}y$pixels").build().toString()
    }
    if (url.encodedQuery != null) return cover
    qishuiOriginalCover(url)?.let { return it }
    val path = url.encodedPath
    val original = when {
        host == "imge.kugou.com" || host == "imgessl.kugou.com" ->
            kugouSize.replace(path) { it.groupValues[1] + "0/" }
        host == "y.gtimg.cn" ->
            qqSize.replace(path) { it.value.substringBeforeLast('R') + "R000x000" }
        host.endsWith(".hdslb.com") && path.startsWith("/bfs/") -> path.substringBefore('@')
        else -> return cover
    }
    return if (original == path) cover else url.newBuilder().encodedPath(original).build().toString()
}
