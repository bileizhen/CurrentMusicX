package io.github.currencortex.music.core.links

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import io.github.currencortex.music.data.netease.listen.ListenTogetherInvitation
import java.util.Locale

sealed interface MusicWebLink {
    data object Home : MusicWebLink
    sealed interface SongTarget : MusicWebLink
    data class Song(val id: Long) : SongTarget
    data class QqSong(val mid: String) : SongTarget
    data class QishuiSong(val id: String) : SongTarget
    data class KugouSong(val id: Long) : SongTarget
    data class KugouHashSong(val hash: String) : SongTarget
    data class KugouSongPage(val url: HttpUrl, val code: String) : MusicWebLink
    data class Post(val id: Long, val webUrl: HttpUrl) : MusicWebLink
    data class Page(val route: String) : MusicWebLink
    data class ShortLink(val url: HttpUrl) : MusicWebLink
    data class ListenTogether(val invitation: ListenTogetherInvitation) : MusicWebLink

    companion object {
        private val projectHosts = setOf("music.20110208.xyz", "cm.bileizhen.top",
            "currentmusic.geekertao.com", "music.ctcehs.com")
        private val neteaseHosts = setOf("music.163.com", "y.music.163.com")
        private val qqMid = Regex("[A-Za-z0-9]{1,64}")
        private val qishuiId = Regex("[0-9]{1,30}")
        private val kugouHash = Regex("[A-Fa-f0-9]{32}")
        private val kugouSongCode = Regex("[a-z0-9]{1,32}")
        private val kugouShortHost = Regex("t[1-9]\\.kugou\\.com")
        private val shortCode = Regex("/[A-Za-z0-9_-]{1,128}/?")
        private val sharedUrl = Regex("""(?<![A-Za-z0-9_])https?://[^\s<>"“”‘’「」『』【】《》（）。，！？；、]+""",
            RegexOption.IGNORE_CASE)

        /** Recognize known song routes or official short links embedded in shared text. */
        internal fun findCopiedSong(text: CharSequence): String? {
            if (text.length > 8192) return null
            return sharedUrl.findAll(text)
                .map { it.value.trimEnd('.', ',', ';', '!', '?', ')', ']', '}') }
                .firstOrNull { url -> parse(url).let { it is SongTarget || it is ShortLink || it is KugouSongPage } }
        }

        /** Only public content routes are accepted; URLs cannot change servers or account state. */
        fun parse(raw: String): MusicWebLink? {
            if (raw.length > 8192) return null
            val trimmed = raw.trim()
            if (trimmed.startsWith("currentmusicx://", ignoreCase = true)) {
                return parseCustomScheme(trimmed)
            }
            val url = trimmed.toHttpUrlOrNull() ?: return null
            if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.port != HttpUrl.defaultPort(url.scheme)) return null
            if (isShortLink(url)) return ShortLink(url.newBuilder().scheme("https").build())
            if (url.host == "st.music.163.com") {
                if (url.encodedPath != "/listen-together/share/index.html") return null
                return ListenTogetherInvitation.parse(url.toString())?.let(::ListenTogether)
            }
            if (url.host in projectHosts) {
                if (url.encodedPath !in setOf("/", "/app", "/app/", "/app/index.html")) return null
                val fragment = url.encodedFragment.orEmpty()
                if (fragment.isEmpty()) return Home
                val route = fragment.removePrefix("!").substringBefore('?').trimEnd('/')
                if (route in setOf("", "/home")) return Home
                val parts = route.split('/')
                if (parts.size != 3 || parts[0].isNotEmpty()) return null
                val id = positiveId(parts[2]) ?: return null
                if (parts[1] == "post") {
                    return Post(id, url.newBuilder().scheme("https").encodedPath("/app/")
                        .query(null).fragment("/post/$id").build())
                }
                return target(parts[1], id, project = true)
            }
            when (url.host) {
                "y.qq.com", "i.y.qq.com" -> return qqSong(url)
                "music.douyin.com", "qishui.douyin.com" -> {
                    if (url.encodedPath.trimEnd('/') != "/qishui/share/track") return null
                    return url.queryParameterValues("track_id").singleOrNull()
                        ?.takeIf(qishuiId::matches)?.let(::QishuiSong)
                }
                "www.kugou.com", "m.kugou.com", "kugou.com" -> return kugouSong(url)
            }
            if (url.host !in neteaseHosts) return null
            // Desktop hash routes, mobile /m/ routes and ordinary query-string links.
            val content = url.encodedFragment?.takeIf { it.startsWith('/') || it.startsWith("!/") }
                ?.removePrefix("!")?.let { "https://music.163.com$it".toHttpUrlOrNull() } ?: url
            val route = content.encodedPath.removePrefix("/m/").trim('/')
            if ('/' in route) return null
            val ids = content.queryParameterValues("id")
            if (ids.size != 1) return null
            val id = positiveId(ids.single().orEmpty()) ?: return null
            return target(route, id, project = false)
        }

        private fun parseCustomScheme(raw: String): MusicWebLink? {
            val rest = raw.substring("currentmusicx://".length)
            if (rest.any { it <= ' ' || it == '\u007f' || it == '\\' }) return null
            val authorityAndPath = rest.substringBefore('#').substringBefore('?')
            val slashIndex = authorityAndPath.indexOf('/')
            val rawHost = if (slashIndex < 0) authorityAndPath else authorityAndPath.substring(0, slashIndex)
            val rawPath = if (slashIndex < 0) "" else authorityAndPath.substring(slashIndex)
            if ('@' in rawHost || ':' in rawHost) return null
            val host = rawHost.lowercase(Locale.ROOT)
            val path = rawPath.trimEnd('/')
            val segments = if (path.isEmpty()) emptyList() else path.removePrefix("/").split('/')
            if (segments.any { it.isEmpty() }) return null
            return when (host) {
                "home" -> if (segments.isEmpty()) Home else null
                "song", "album", "artist", "mv", "ncmpl", "pl", "post" -> {
                    if (segments.size != 1) return null
                    val id = positiveId(segments[0]) ?: return null
                    if (host == "post") Post(id, "https://music.20110208.xyz/app/#/post/$id".toHttpUrl())
                    else target(host, id, project = true)
                }
                "qq" -> if (segments.size == 2 && segments[0] == "song") {
                    segments[1].takeIf(qqMid::matches)?.let(::QqSong)
                } else null
                "qishui" -> if (segments.size == 2 && segments[0] == "song") {
                    segments[1].takeIf(qishuiId::matches)?.let(::QishuiSong)
                } else null
                "kugou" -> if (segments.size == 2) when (segments[0]) {
                    "song" -> positiveId(segments[1])?.let(::KugouSong)
                    "hash" -> segments[1].takeIf(kugouHash::matches)?.let(::KugouHashSong)
                    else -> null
                } else null
                else -> null
            }
        }

        private fun isShortLink(url: HttpUrl): Boolean = when {
            url.host == "163cn.tv" -> true // Also used by existing non-song app links.
            url.host == "c6.y.qq.com" -> url.encodedPath == "/base/fcgi-bin/u" &&
                url.queryParameterValues("__").singleOrNull()?.matches(qqMid) == true
            url.host == "qishui.douyin.com" -> url.encodedPath.startsWith("/s/") &&
                shortCode.matches(url.encodedPath.removePrefix("/s"))
            kugouShortHost.matches(url.host) -> shortCode.matches(url.encodedPath)
            else -> false
        }

        private fun qqSong(url: HttpUrl): QqSong? {
            val path = url.encodedPath.trimEnd('/')
            val mid = when {
                path.startsWith("/n/ryqq/songDetail/") -> path.removePrefix("/n/ryqq/songDetail/")
                path.startsWith("/n/ryqq_v2/songDetail/") -> path.removePrefix("/n/ryqq_v2/songDetail/")
                path.startsWith("/n/yqq/song/") && path.endsWith(".html") ->
                    path.removePrefix("/n/yqq/song/").removeSuffix(".html")
                path == "/v8/playsong.html" -> url.queryParameterValues("songmid").singleOrNull()
                else -> null
            }
            return mid?.takeIf(qqMid::matches)?.let(::QqSong)
        }

        private fun kugouSong(url: HttpUrl): MusicWebLink? {
            val path = url.encodedPath.trimEnd('/')
            if (path.startsWith("/mixsong/") && path.endsWith(".html")) {
                val id = path.removePrefix("/mixsong/").removeSuffix(".html")
                return positiveId(id)?.let(::KugouSong)
                    ?: id.takeIf(kugouSongCode::matches)?.let {
                        KugouSongPage(url.newBuilder().scheme("https").host("www.kugou.com")
                            .query(null).fragment(null).build(), it)
                    }
            }
            if (path != "/song") return null
            val content = url.encodedFragment?.let {
                url.newBuilder().encodedQuery(it).fragment(null).build()
            } ?: url
            return content.queryParameterValues("hash").singleOrNull()
                ?.takeIf(kugouHash::matches)?.let(::KugouHashSong)
        }

        private fun positiveId(value: String): Long? = value.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
            ?.toLongOrNull()?.takeIf { it > 0 }

        private fun target(kind: String, id: Long, project: Boolean): MusicWebLink? = when (kind) {
            "song" -> Song(id)
            "album", "artist", "mv" -> Page("lib/$kind/$id")
            "playlist" -> if (project) null else Page("lib/ncmplaylist/$id")
            "ncmpl" -> if (project) Page("lib/ncmplaylist/$id") else null
            "pl" -> if (project) Page("lib/playlist/$id") else null
            else -> null
        }
    }
}
