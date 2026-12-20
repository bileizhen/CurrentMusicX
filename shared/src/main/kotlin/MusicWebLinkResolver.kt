package io.github.currencortex.music.core.links

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** An anonymous client: short links never receive application cookies or authorization headers. */
class MusicWebLinkResolver(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES).authenticator(okhttp3.Authenticator.NONE)
        .proxyAuthenticator(okhttp3.Authenticator.NONE).retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS).build()

    suspend fun resolve(raw: String): MusicWebLink? {
        var target = MusicWebLink.parse(raw)
        repeat(5) {
            val url = when (val candidate = target) {
                is MusicWebLink.ShortLink -> candidate.url
                is MusicWebLink.KugouSongPage -> candidate.url
                else -> return candidate
            }
            val response = suspendCancellableCoroutine<Response> { continuation ->
                val call = http.newCall(Request.Builder().url(url).get().build())
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isCancelled) continuation.resumeWithException(e)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        continuation.resume(response, onCancellation = { _, value, _ -> value.close() })
                    }
                })
            }
            val next = response.use {
                if (response.code == 429) throw ApiException(ErrorKind.RateLimited, response.code)
                if (response.code in 500..599) throw ApiException(ErrorKind.Server, response.code)
                val page = target as? MusicWebLink.KugouSongPage
                if (page != null) {
                    if (response.code == 404 || response.code == 410) throw ApiException(ErrorKind.NotFound)
                    if (response.isSuccessful) {
                        return parseKugouSongPage(response.peekBody(128L * 1024).string(), page.code)
                    }
                }
                if (response.code !in setOf(301, 302, 303, 307, 308)) return null
                response.header("Location")?.let(url::resolve)?.toString()
            } ?: return null
            // Validate every hop before issuing another request. Never fetch an arbitrary redirect.
            target = MusicWebLink.parse(next)
        }
        return target.takeUnless { it is MusicWebLink.ShortLink || it is MusicWebLink.KugouSongPage }
    }

    internal suspend fun resolve(request: WebLinkRequest): MusicWebLink? {
        val target = resolve(request.url)
        if (request.songsOnly && target !is MusicWebLink.SongTarget) throw ApiException(
            ErrorKind.Parse,
            userMessage = if (target == null) "无法识别此歌曲链接，请重新复制分享链接" else "只支持打开单曲链接",
        )
        return target
    }

    companion object {
        private val kugouSongData = Regex("""(?m)^\s*var\s+dataFromSmarty\s*=\s*(\[\{[^\r\n]{1,16384}?\}\])\s*[,;]""")

        internal fun parseKugouSongPage(html: String, expectedCode: String): MusicWebLink.KugouSong? {
            val json = kugouSongData.find(html)?.groupValues?.get(1) ?: return null
            val rows = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return null
            return rows.filterIsInstance<JsonObject>().firstNotNullOfOrNull { row ->
                val code = (row["encode_album_audio_id"] as? JsonPrimitive)?.contentOrNull
                val id = (row["mixsongid"] as? JsonPrimitive)?.longOrNull
                if (code == expectedCode && id != null && id > 0) MusicWebLink.KugouSong(id) else null
            }
        }
    }
}
