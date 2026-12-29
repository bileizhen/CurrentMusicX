package io.github.currencortex.music.data.library

import io.github.currencortex.music.core.network.ApiClient
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.bilibili.BilibiliRepository
import io.github.currencortex.music.data.qqmusic.QqMusicParsing
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.QishuiTrackRef
import io.github.currencortex.music.data.song.QqMusicTrackRef
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.data.song.SongExternalIds
import io.github.currencortex.music.testutil.LocalHttpRequest
import io.github.currencortex.music.testutil.LocalHttpResponse
import io.github.currencortex.music.testutil.LocalHttpTestServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class AggregateLibraryRepositoryTest {
    private fun repository(server: LocalHttpTestServer, owner: AtomicReference<RequestSession>,
        afterResponse: () -> Unit = {}): AggregateLibraryRepository {
        val api = ApiClient({ server.url() }, { owner.get().token }, {}, log = { afterResponse() })
        return AggregateLibraryRepository(api, owner::get) { owner.get().token != null }
    }

    @Test
    fun favoritesAndDetailsFollowServerOffsetsInOrder() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            val rows = if (request.path.endsWith("/favorites")) "items" else "tracks"
            val first = request.queryParams["offset"]?.single() == "0"
            val id = if (first) "41" else "42"
            val next = if (first) "7" else "null"
            LocalHttpResponse(body = """{"$rows":[{"provider":"netease","id":"$id"}],"nextOffset":$next}""")
        }.use { server ->
            val library = repository(server, AtomicReference(RequestSession(server.url(), "owner")))
            assertEquals(listOf(41L, 42L), library.allFavorites("netease").songs.map { it.id })
            assertEquals(listOf(41L, 42L), library.playlistDetail("aggregate:12", "netease").songs.map { it.id })
            assertEquals(listOf("0", "7", "0", "7"), requests.map { it.queryParams["offset"]?.single() })
            assertTrue(requests.all { it.queryParams["provider"]?.single() == "netease" })
            assertTrue(requests.take(2).all { it.queryParams["source"]?.single() == "aggregate" })
            assertTrue(requests.takeLast(2).all { it.path.endsWith("/playlists/aggregate:12") })
        }
    }

    @Test
    fun nonAdvancingCursorStopsInsteadOfRequestingTheSamePageAgain() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            LocalHttpResponse(body = if (requests.size == 1) """{"nextOffset":0}""" else "{}")
        }.use { server ->
            val library = repository(server, AtomicReference(RequestSession(server.url(), "owner")))
            val error = runCatching { library.allFavorites() }.exceptionOrNull()
            assertEquals(ErrorKind.Parse, (error as? ApiException)?.kind)
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun changedOwnerCannotReadTheNextPageOrWriteOldFavorites() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            LocalHttpResponse(body = if (requests.size == 1) """{"nextOffset":50}""" else "{}")
        }.use { server ->
            val first = RequestSession(server.url(), "first")
            val owner = AtomicReference(first)
            val library = repository(server, owner) { owner.set(RequestSession(server.url(), "second")) }
            val pageFailure = runCatching { library.allFavorites() }.exceptionOrNull()
            assertEquals(ErrorKind.Unauthorized, (pageFailure as? ApiException)?.kind)
            val song = Song(42L, "Song")
            assertFalse(library.setFavorite(song, true, expectedSession = first))
            val syncFailure = runCatching { library.syncPlatformFavorites("netease", listOf(song), first) }.exceptionOrNull()
            assertEquals(ErrorKind.Unauthorized, (syncFailure as? ApiException)?.kind)
            assertEquals(1, requests.size)
            assertEquals(0L, library.revision.value)
        }
    }

    @Test
    fun partialBackfillInvalidatesThePlaylistAndKeepsTheFailure() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            if (requests.size == 1) LocalHttpResponse(body = """{"added":1}""") else LocalHttpResponse(code = 503)
        }.use { server ->
            val owner = RequestSession(server.url(), "owner")
            val library = repository(server, AtomicReference(owner))
            val songs = (1..AggregateLibraryRepository.BATCH_SIZE + 1).map { Song(it.toLong(), "Song") }
            val failure = runCatching { library.syncPlatformFavorites("netease", songs, owner) }.exceptionOrNull()
            assertTrue(failure is ApiException)
            assertEquals(listOf(AggregateLibraryRepository.BATCH_SIZE, 1), requests.map {
                Json.parseToJsonElement(it.body).jsonObject.getValue("tracks").jsonArray.size
            })
            assertEquals(1L, library.revision.value)
        }
    }

    @Test
    fun serverBoundNeteaseLikesKeepTheirOriginOnMirrorAndBackfill() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            LocalHttpResponse(body = "{}")
        }.use { server ->
            val owner = RequestSession(server.url(), "owner")
            val library = repository(server, AtomicReference(owner))
            val song = Song(42L, "Song", musicSource = MusicSource.NETEASE)
            val origin = aggregateFavoriteOrigin("netease", directNetease = false)
            assertTrue(library.setFavorite(song, true, origin, owner))
            library.syncPlatformFavorites("netease", listOf(song), owner, origin)
            assertEquals(listOf("server", "server"), requests.map {
                Json.parseToJsonElement(it.body).jsonObject.getValue("origin").jsonPrimitive.content
            })
            assertEquals("direct", aggregateFavoriteOrigin("netease", directNetease = true))
            assertEquals("direct", aggregateFavoriteOrigin("qqmusic", directNetease = false))
        }
    }

    @Test
    fun backfillUsesVideoIdentityAndRefreshesMetadataEvenWithoutAdditions() = runBlocking {
        val requests = CopyOnWriteArrayList<LocalHttpRequest>()
        LocalHttpTestServer { request ->
            requests += request
            LocalHttpResponse(body = """{"added":0}""")
        }.use { server ->
            val owner = RequestSession(server.url(), "owner")
            val library = repository(server, AtomicReference(owner))
            val part = AggregateTrackDto(provider = "bilibili", id = "BV1xx411c7mD:123").toDomain()!!
            library.syncPlatformFavorites("bilibili", listOf(part, Song(1L, "NetEase")), owner)
            val track = Json.parseToJsonElement(requests.single().body).jsonObject.getValue("tracks").jsonArray.single().jsonObject
            assertEquals("BV1xx411c7mD", track.getValue("id").jsonPrimitive.content)
            assertFalse(track.getValue("meta").jsonObject.containsKey("cid"))
            assertEquals(1L, library.revision.value)
        }
    }

    @Test
    fun mapsAllFivePlatformsAndDirectOnlyFlag() {
        val ncm = aggregateTrackToSong(
            AggregateTrackDto(provider = "netease", id = "42", name = "NCM Song", artists = "A", directOnly = false)
        )
        assertNotNull(ncm)
        assertEquals(MusicSource.NETEASE, ncm!!.musicSource)
        assertEquals(42L, ncm.id)
        assertFalse(ncm.directPlaybackOnly)

        val kugouHashOnly = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "kugou",
                id = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                name = "KG Hash",
                directOnly = true,
                playbackMode = "direct",
                meta = buildJsonObject { put("albumAudioId", 12345L) },
            )
        )
        assertNotNull(kugouHashOnly)
        assertEquals(MusicSource.KUGOU, kugouHashOnly!!.musicSource)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", kugouHashOnly.kugou?.hash)
        assertEquals(12345L, kugouHashOnly.kugou?.albumAudioId)
        assertTrue(kugouHashOnly.directPlaybackOnly)

        val qq = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "qqmusic",
                id = "001QQMidTest",
                name = "QQ Song",
                qq_id = "999",
                directOnly = false,
                meta = buildJsonObject { put("albumMid", "002Album") },
            )
        )
        assertNotNull(qq)
        assertEquals(MusicSource.QQ_MUSIC, qq!!.musicSource)
        assertEquals(QqMusicParsing.localId("001QQMidTest"), qq.id)
        assertEquals("001QQMidTest", qq.qqMusic?.mid)
        assertEquals(999L, qq.qqMusic?.songId)
        assertEquals("002Album", qq.qqMusic?.albumMid)

        val qishui = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "qishui",
                id = "7123456789012345678",
                name = "QS Song",
                directOnly = true,
                playbackMode = "direct",
                meta = buildJsonObject {
                    put("albumId", "700001")
                    put("artistIds", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("700002")) })
                },
            )
        )
        assertNotNull(qishui)
        assertEquals(MusicSource.QISHUI, qishui!!.musicSource)
        assertEquals("7123456789012345678", qishui.qishui?.id)
        assertEquals("700001", qishui.qishui?.albumId)
        assertEquals(listOf("700002"), qishui.qishui?.artistIds)
        assertTrue(qishui.directPlaybackOnly)

        val bili = aggregateTrackToSong(
            AggregateTrackDto(
                provider = "bilibili",
                id = "BV1xx411c7mD:12345",
                name = "Bili Song",
                directOnly = true,
                playbackMode = "direct",
            )
        )
        assertNotNull(bili)
        assertEquals(MusicSource.BILIBILI, bili!!.musicSource)
        assertEquals(BilibiliRepository.stableId("BV1xx411c7mD"), bili.id)
        assertEquals("BV1xx411c7mD", bili.externalIds.bilibiliBvid)
        assertEquals("12345", bili.externalIds.bilibiliCid)
        assertTrue(bili.directPlaybackOnly)
    }

    @Test
    fun toAggregateTrackJsonExcludesPrivateAndLocalLibraries() {
        val local = Song(1L, "Local", musicSource = MusicSource.LOCAL, localUri = "content://x")
        val navidrome = Song(2L, "Nav", musicSource = MusicSource.NAVIDROME)
        val emby = Song(3L, "Emby", musicSource = MusicSource.EMBY)
        assertNull(toAggregateTrackJson(local))
        assertNull(toAggregateTrackJson(navidrome))
        assertNull(toAggregateTrackJson(emby))

        val qq = Song(
            999L, "QQ", "Artist", "Album", "https://example.com/a.jpg", 180_000L,
            musicSource = MusicSource.QQ_MUSIC,
            qqMusic = QqMusicTrackRef(mid = "001Mid", songId = 999L, albumMid = "002Alb"),
        )
        val json = toAggregateTrackJson(qq)
        assertNotNull(json)
        assertEquals("qqmusic", json!!["provider"]!!.jsonPrimitive.content)
        assertEquals("001Mid", json["id"]!!.jsonPrimitive.content)
        assertEquals("002Alb", json["meta"]!!.jsonObject["albumMid"]!!.jsonPrimitive.content)

        val kugou = Song(
            123L, "KG", "Singer",
            musicSource = MusicSource.KUGOU,
            kugou = KugouTrackRef(hash = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB", albumAudioId = 123L),
        )
        val kgJson = toAggregateTrackJson(kugou)
        assertNotNull(kgJson)
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb-123", kgJson!!["id"]!!.jsonPrimitive.content)

        val qishui = Song(
            10L, "QS", "Artist",
            musicSource = MusicSource.QISHUI,
            externalIds = SongExternalIds(qishuiId = "7123456789012345678"),
            qishui = QishuiTrackRef(id = "7123456789012345678", albumId = "7001"),
        )
        val qsJson = toAggregateTrackJson(qishui)
        assertNotNull(qsJson)
        assertEquals("qishui", qsJson!!["provider"]!!.jsonPrimitive.content)
        assertEquals("7123456789012345678", qsJson["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun normalizeAggregateFavoriteSongStripsBilibiliCidOnly() {
        val biliPart = Song(
            id = BilibiliRepository.stableId("BV1xx411c7mD"),
            name = "Bili Part",
            artists = "UP",
            musicSource = MusicSource.BILIBILI,
            externalIds = SongExternalIds(bilibiliBvid = "BV1xx411c7mD", bilibiliCid = "12345"),
        )
        val normalized = normalizeAggregateFavoriteSong(biliPart)
        assertEquals(biliPart.id, normalized.id)
        assertEquals("BV1xx411c7mD", normalized.externalIds.bilibiliBvid)
        assertNull(normalized.externalIds.bilibiliCid)
        assertEquals("12345", biliPart.externalIds.bilibiliCid)

        val normalizedJson = toAggregateTrackJson(normalized)!!
        assertEquals("bilibili", normalizedJson["provider"]!!.jsonPrimitive.content)
        assertEquals("BV1xx411c7mD", normalizedJson["id"]!!.jsonPrimitive.content)
        assertEquals("BV1xx411c7mD", normalizedJson["meta"]!!.jsonObject["bvid"]!!.jsonPrimitive.content)
        assertNull(normalizedJson["meta"]!!.jsonObject["cid"])

        val partJson = toAggregateTrackJson(biliPart)!!
        assertEquals("BV1xx411c7mD:12345", partJson["id"]!!.jsonPrimitive.content)

        val qq = Song(
            999L, "QQ", "Artist",
            musicSource = MusicSource.QQ_MUSIC,
            externalIds = SongExternalIds(qqMusicId = "001Mid"),
            qqMusic = QqMusicTrackRef(mid = "001Mid", songId = 999L),
        )
        assertEquals(qq, normalizeAggregateFavoriteSong(qq))
    }

    @Test
    fun aggregateProviderLabelsMatchSpec() {
        assertEquals("网易云音乐", MusicSource.NETEASE.aggregateLabel)
        assertEquals("酷狗概念版", MusicSource.KUGOU.aggregateLabel)
        assertEquals("QQ 音乐", MusicSource.QQ_MUSIC.aggregateLabel)
        assertEquals("汽水音乐", MusicSource.QISHUI.aggregateLabel)
        assertEquals("哔哩哔哩", MusicSource.BILIBILI.aggregateLabel)
    }
}
