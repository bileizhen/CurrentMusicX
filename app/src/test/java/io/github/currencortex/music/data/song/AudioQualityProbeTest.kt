package io.github.currencortex.music.data.song

import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.lx.LxCapability
import io.github.currencortex.music.data.lx.LxFailureReason
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.lx.lxClassifyFailureReason
import io.github.currencortex.music.data.lx.lxExactTrackRequest
import io.github.currencortex.music.data.lx.lxProbeSong
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.decodeAudioProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AudioQualityProbeTest {

    @Test
    fun lxExactTrackRequestNeverFallsBackAndPreservesDeclaredAliases() {
        val capabilities = listOf(
            LxCapability("tx", listOf("128k", "320k", "flac", "qq_master")),
            LxCapability("qishui", listOf("128k", "hires")),
        )
        val qqSong = lxProbeSong(LxPlatform.QQ_MUSIC)
        assertNull(lxExactTrackRequest(qqSong, "flac24bit", capabilities))
        assertNull(lxExactTrackRequest(qqSong, "hires", capabilities))

        val masterReq = lxExactTrackRequest(qqSong, "master", capabilities)
        assertNotNull(masterReq)
        assertEquals("tx", masterReq!!.platform)
        assertEquals("master", masterReq.quality)
        assertEquals("qq_master", masterReq.data["info"]!!.jsonObject["type"]!!.jsonPrimitive.content)

        val qishuiSong = lxProbeSong(LxPlatform.QISHUI)
        val qishuiReq = lxExactTrackRequest(qishuiSong, "hires", capabilities)
        assertNotNull(qishuiReq)
        assertEquals("qishui", qishuiReq!!.platform)
        assertEquals("hires", qishuiReq.data["info"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertNull(lxExactTrackRequest(qishuiSong, "master", capabilities))
    }

    @Test
    fun lxClassifyFailureReasonMapsSafeCategoriesWithoutExposingRawMessage() {
        assertEquals(LxFailureReason.UNAUTHORIZED, lxClassifyFailureReason("invalid api key: sk-secret", 403))
        assertEquals(LxFailureReason.UNAUTHORIZED, lxClassifyFailureReason("需要 VIP 会员权限", null))
        assertEquals(LxFailureReason.RATE_LIMITED, lxClassifyFailureReason("request failed", 429))
        assertEquals(LxFailureReason.RATE_LIMITED, lxClassifyFailureReason("请求过于频繁，触发限流", null))
        assertEquals(LxFailureReason.TIMEOUT, lxClassifyFailureReason("request timed out", null))
        assertEquals(LxFailureReason.TIMEOUT, lxClassifyFailureReason(null, 504))
        assertEquals(LxFailureReason.COPYRIGHT, lxClassifyFailureReason("该歌曲暂无版权", null))
        assertEquals(LxFailureReason.QUALITY_UNAVAILABLE, lxClassifyFailureReason("unsupported quality", null))
        assertEquals(LxFailureReason.FAILED, lxClassifyFailureReason("unknown upstream error", 500))
    }

    @Test
    fun evaluateResolvedSourceDetectsExactMatchSilentDowngradeAndPreview() {
        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(LxPlatform.NETEASE, QualityProbeTier.HIRES, "https://cdn.example.com/a.flac", "hires"),
        )
        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(LxPlatform.QQ_MUSIC, QualityProbeTier.LOSSLESS, "https://cdn.example.com/a.ogg", "qq_ogg_640"),
        )
        val downgraded = evaluateResolvedSource(
            LxPlatform.NETEASE,
            QualityProbeTier.MASTER,
            "https://cdn.example.com/a.mp3",
            "standard",
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.DOWNGRADED, downgraded.reason)
        assertEquals("已降档(标准)", downgraded.detail)

        val preview = evaluateResolvedSource(
            LxPlatform.NETEASE,
            QualityProbeTier.LOSSLESS,
            "https://cdn.example.com/trial.flac",
            "lossless",
            preview = true,
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.PREVIEW_ONLY, preview.reason)

        val invalidUrl = evaluateResolvedSource(
            LxPlatform.NETEASE,
            QualityProbeTier.STANDARD,
            "not-a-url",
            "standard",
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.FAILED, invalidUrl.reason)

        val missingLevel = evaluateResolvedSource(
            LxPlatform.NETEASE,
            QualityProbeTier.HIRES,
            "https://cdn.example.com/unknown.flac",
            "",
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.UNCONFIRMED, missingLevel.reason)

        assertEquals(AudioProvider.NETEASE, decodeAudioProvider("LEIZ"))

        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(QualityProbePlatform.YTMUSIC, QualityProbeTier.HIGH, "https://cdn.example.com/a.webm", "high"),
        )
        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(QualityProbePlatform.YTMUSIC, QualityProbeTier.STANDARD, "https://cdn.example.com/a.m4a", "standard"),
        )
        val ytDowngraded = evaluateResolvedSource(
            QualityProbePlatform.YTMUSIC,
            QualityProbeTier.HIGH,
            "https://cdn.example.com/a.m4a",
            "standard",
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.DOWNGRADED, ytDowngraded.reason)

        val kugouPreview = evaluateResolvedSource(
            QualityProbePlatform.KUGOU,
            QualityProbeTier.LOSSLESS,
            "https://cdn.example.com/trial.flac",
            "lossless",
            preview = true,
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.PREVIEW_ONLY, kugouPreview.reason)

        val ytPreview = evaluateResolvedSource(
            QualityProbePlatform.YTMUSIC,
            QualityProbeTier.HIGH,
            "https://cdn.example.com/trial.webm",
            "high",
            preview = true,
        ) as TierProbeOutcome.Unavailable
        assertEquals(QualityProbeReason.PREVIEW_ONLY, ytPreview.reason)

        assertEquals("standard", serverProbeLevelFor(QualityProbePlatform.KUGOU, QualityProbeTier.STANDARD))
        assertEquals("exhigh", serverProbeLevelFor(QualityProbePlatform.KUGOU, QualityProbeTier.HIGH))
        assertEquals("lossless", serverProbeLevelFor(QualityProbePlatform.KUGOU, QualityProbeTier.LOSSLESS))
        assertNull(serverProbeLevelFor(QualityProbePlatform.KUGOU, QualityProbeTier.HIRES))
        assertNull(serverProbeLevelFor(QualityProbePlatform.KUGOU, QualityProbeTier.MASTER))
        assertEquals("standard", serverProbeLevelFor(QualityProbePlatform.YTMUSIC, QualityProbeTier.STANDARD))
        assertEquals("high", serverProbeLevelFor(QualityProbePlatform.YTMUSIC, QualityProbeTier.HIGH))
        assertNull(serverProbeLevelFor(QualityProbePlatform.YTMUSIC, QualityProbeTier.LOSSLESS))
    }

    @Test
    fun eligibleProbeSongAndCrossPlatformMappingFilterNonOnlineTracks() {
        assertNull(eligibleProbeSong(null))
        assertNull(eligibleProbeSong(Song(1L, "Local", musicSource = MusicSource.LOCAL)))
        assertNull(eligibleProbeSong(Song(1L, "Video", video = true, musicSource = MusicSource.NETEASE)))
        assertNull(eligibleProbeSong(Song(1L, "Cloud", neteaseCloud = true, musicSource = MusicSource.NETEASE)))

        val song = Song(
            id = 12345L,
            name = "晴天",
            artists = "周杰伦",
            musicSource = MusicSource.NETEASE,
            externalIds = SongExternalIds(qqMusicId = "0039MnYb0qxYhV"),
        )
        assertNotNull(eligibleProbeSong(song))
        assertEquals(12345L, probeSongForPlatform(song, LxPlatform.NETEASE)?.id)
        assertEquals("0039MnYb0qxYhV", probeSongForPlatform(song, LxPlatform.QQ_MUSIC)?.qqMusic?.mid)
        assertNull(probeSongForPlatform(song, LxPlatform.KUGOU))
    }

    @Test
    fun limiterEnforcesCooldownAndRollingWindowQuota() {
        val limiter = AudioQualityProbeLimiter(
            cooldownMs = 30_000L,
            windowMs = 600_000L,
            maxRunsPerWindow = 2,
        )
        assertEquals(QualityProbeStartGate.Allowed, limiter.checkStart(1_000L))

        // Zero-request runs must not trigger cooldown or consume quota.
        limiter.recordRunFinished(1_000L, issuedRequests = 0)
        assertEquals(QualityProbeStartGate.Allowed, limiter.checkStart(1_500L))

        // First real run starts cooldown.
        limiter.recordRunFinished(10_000L, issuedRequests = 6)
        val cooldown = limiter.checkStart(25_000L)
        assertTrue(cooldown is QualityProbeStartGate.Cooldown)
        assertEquals(15_000L, (cooldown as QualityProbeStartGate.Cooldown).remainingMs)
        assertEquals(QualityProbeStartGate.Allowed, limiter.checkStart(40_000L))

        // Second real run exhausts rolling window quota.
        limiter.recordRunFinished(45_000L, issuedRequests = 6)
        val exhausted = limiter.checkStart(80_000L)
        assertTrue(exhausted is QualityProbeStartGate.QuotaExceeded)
        assertEquals(530_000L, (exhausted as QualityProbeStartGate.QuotaExceeded).resetMs)
        assertFalse(limiter.status(80_000L).canStart)

        // Once the first run leaves the 10-minute window, quota opens again.
        assertEquals(QualityProbeStartGate.Allowed, limiter.checkStart(610_000L))
        assertEquals(1, limiter.status(610_000L).remainingRuns)
    }

    @Test
    fun runnerBoundsConcurrencyShortCircuitsRateLimitAndSkipsPreSettledTiers() = runBlocking {
        var now = 100_000L
        var elapsed = 1_000L
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val called = mutableListOf<Pair<QualityProbePlatform, QualityProbeTier>>()

        val executor = object : QualityProbeExecutor {
            override suspend fun prepare(targetMode: QualityProbeTargetMode, currentSong: Song?): AudioQualityProbePlan {
                return AudioQualityProbePlan(
                    sourceIdentity = "test",
                    sourceLabel = "测试音源",
                    targetMode = targetMode,
                    maxConcurrency = 2,
                    tierSpacingMs = 0L,
                    perTierTimeoutMs = 500L,
                    platforms = listOf(
                        PlatformProbePlan(
                            platform = QualityProbePlatform.NETEASE,
                            song = lxProbeSong(LxPlatform.NETEASE),
                            tiers = QualityProbeTier.entries.map { tier ->
                                if (tier == QualityProbeTier.FLAC_24BIT) {
                                    TierProbePlan(
                                        tier,
                                        QualityProbeTierResult(tier, QualityProbeStatus.UNAVAILABLE, reason = QualityProbeReason.NOT_DECLARED),
                                    )
                                } else {
                                    TierProbePlan(tier)
                                }
                            },
                        ),
                        PlatformProbePlan(
                            platform = QualityProbePlatform.QQ_MUSIC,
                            song = lxProbeSong(LxPlatform.QQ_MUSIC),
                            tiers = QualityProbeTier.entries.map { TierProbePlan(it) },
                        ),
                        PlatformProbePlan(
                            platform = QualityProbePlatform.KUGOU,
                            song = lxProbeSong(LxPlatform.KUGOU),
                            tiers = QualityProbeTier.entries.map { TierProbePlan(it) },
                        ),
                    ),
                )
            }

            override suspend fun probeTier(
                platform: QualityProbePlatform,
                song: Song,
                tier: QualityProbeTier,
                firstForPlatform: Boolean,
            ): TierProbeOutcome {
                val active = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(active, ::maxOf)
                synchronized(called) { called += platform to tier }
                try {
                    delay(20)
                    elapsed += 35L
                    return when {
                        platform == QualityProbePlatform.QQ_MUSIC && tier == QualityProbeTier.HIGH ->
                            TierProbeOutcome.Unavailable(QualityProbeReason.RATE_LIMITED)
                        platform == QualityProbePlatform.NETEASE && tier == QualityProbeTier.MASTER ->
                            throw ApiException(ErrorKind.Forbidden)
                        platform == QualityProbePlatform.KUGOU && tier == QualityProbeTier.HIRES -> {
                            delay(1_000)
                            TierProbeOutcome.Available
                        }
                        else -> TierProbeOutcome.Available
                    }
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }

        val limiter = AudioQualityProbeLimiter(cooldownMs = 30_000L, windowMs = 600_000L, maxRunsPerWindow = 5)
        val runner = AudioQualityProbeRunner(
            executor = executor,
            limiter = limiter,
            clockMs = { now },
            elapsedClockMs = { elapsed },
            sleeper = {},
        )

        val updates = mutableListOf<AudioQualityProbeReport>()
        val finalReport = runner.run(QualityProbeTargetMode.FIXED, null) { updates += it }

        assertTrue(updates.isNotEmpty())
        assertFalse(finalReport.running)
        assertTrue("Expected maxConcurrency <= 2, got ${maxInFlight.get()}", maxInFlight.get() <= 2)

        // Pre-settled FLAC_24BIT on NetEase must never hit executor.
        assertFalse((QualityProbePlatform.NETEASE to QualityProbeTier.FLAC_24BIT) in called)

        // NetEase: standard/high/lossless/hires available, flac24bit not declared, master unauthorized.
        val netease = finalReport.platforms.first { it.platform == QualityProbePlatform.NETEASE }
        assertEquals(QualityProbeTier.HIRES, netease.highestAvailableTier)
        assertEquals(
            QualityProbeReason.NOT_DECLARED,
            netease.tiers.first { it.tier == QualityProbeTier.FLAC_24BIT }.reason,
        )
        assertEquals(
            QualityProbeReason.UNAUTHORIZED,
            netease.tiers.first { it.tier == QualityProbeTier.MASTER }.reason,
        )

        // QQ Music: HIGH hit RATE_LIMITED -> subsequent tiers must be short-circuited without executor calls.
        val qq = finalReport.platforms.first { it.platform == QualityProbePlatform.QQ_MUSIC }
        assertEquals(QualityProbeStatus.AVAILABLE, qq.tiers.first { it.tier == QualityProbeTier.STANDARD }.status)
        assertEquals(QualityProbeReason.RATE_LIMITED, qq.tiers.first { it.tier == QualityProbeTier.HIGH }.reason)
        assertEquals(QualityProbeReason.RATE_LIMITED_SKIPPED, qq.tiers.first { it.tier == QualityProbeTier.LOSSLESS }.reason)
        assertEquals(QualityProbeReason.RATE_LIMITED_SKIPPED, qq.tiers.first { it.tier == QualityProbeTier.MASTER }.reason)
        assertFalse((QualityProbePlatform.QQ_MUSIC to QualityProbeTier.LOSSLESS) in called)

        // KuGou: HIRES timed out -> TIMEOUT, while MASTER still ran and succeeded.
        val kugou = finalReport.platforms.first { it.platform == QualityProbePlatform.KUGOU }
        assertEquals(QualityProbeReason.TIMEOUT, kugou.tiers.first { it.tier == QualityProbeTier.HIRES }.reason)
        assertEquals(QualityProbeStatus.AVAILABLE, kugou.tiers.first { it.tier == QualityProbeTier.MASTER }.status)

        // Immediate re-run must be blocked by cooldown.
        val blocked = runner.run(QualityProbeTargetMode.FIXED, null) {}
        assertTrue(blocked.notice.orEmpty().contains("冷却"))
    }

    @Test
    fun runnerPropagatesCancellationCleanly() = runBlocking {
        val executor = object : QualityProbeExecutor {
            override suspend fun prepare(targetMode: QualityProbeTargetMode, currentSong: Song?): AudioQualityProbePlan =
                AudioQualityProbePlan(
                    sourceIdentity = "test",
                    sourceLabel = "测试音源",
                    targetMode = targetMode,
                    maxConcurrency = 1,
                    tierSpacingMs = 0L,
                    platforms = listOf(
                        PlatformProbePlan(
                            platform = QualityProbePlatform.NETEASE,
                            song = lxProbeSong(LxPlatform.NETEASE),
                            tiers = QualityProbeTier.entries.map { TierProbePlan(it) },
                        ),
                    ),
                )

            override suspend fun probeTier(
                platform: QualityProbePlatform,
                song: Song,
                tier: QualityProbeTier,
                firstForPlatform: Boolean,
            ): TierProbeOutcome {
                delay(500)
                return TierProbeOutcome.Available
            }
        }
        val runner = AudioQualityProbeRunner(executor, sleeper = {})
        var cancelled = false
        val job = launch {
            try {
                runner.run(QualityProbeTargetMode.FIXED, null) {}
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        delay(50)
        job.cancel()
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun serverProbeMappingsCoverQqmusicSvipTiers() {
        assertEquals("standard", serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.STANDARD))
        assertEquals("exhigh", serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.HIGH))
        assertEquals("lossless", serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.LOSSLESS))
        assertEquals("hires", serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.HIRES))
        assertEquals("master", serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.MASTER))
        assertNull(serverProbeLevelFor(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.FLAC_24BIT))

        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.MASTER, "https://music.example.test/m", "master"),
        )
        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.HIGH, "https://music.example.test/o", "ogg320"),
        )
        assertEquals(
            TierProbeOutcome.Available,
            evaluateResolvedSource(QualityProbePlatform.QQ_MUSIC, QualityProbeTier.STANDARD, "https://music.example.test/a", "m4a"),
        )
    }
}
