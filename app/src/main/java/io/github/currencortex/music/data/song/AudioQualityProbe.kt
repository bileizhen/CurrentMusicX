package io.github.currencortex.music.data.song

import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.core.logging.DiagnosticEvents
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.network.ApiException
import io.github.currencortex.music.core.network.ApiJson
import io.github.currencortex.music.core.network.ErrorKind
import io.github.currencortex.music.data.lx.LxFailureReason
import io.github.currencortex.music.data.lx.LxPlatform
import io.github.currencortex.music.data.lx.LxQualityProbeOutcome
import io.github.currencortex.music.data.lx.lxKugouHash
import io.github.currencortex.music.data.lx.lxProbeSong
import io.github.currencortex.music.data.lx.lxQqMid
import io.github.currencortex.music.data.qishui.QishuiProtocol
import io.github.currencortex.music.data.settings.AudioProvider
import io.github.currencortex.music.data.settings.AudioSourceAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

enum class QualityProbeTier(val label: String, val lxKey: String) {
    STANDARD("标准", "128k"),
    HIGH("高品", "320k"),
    LOSSLESS("无损", "flac"),
    FLAC_24BIT("24bit 无损", "flac24bit"),
    HIRES("Hi-Res", "hires"),
    MASTER("母带", "master"),
}

enum class QualityProbeTargetMode(val label: String) {
    FIXED("固定测试歌曲"),
    CURRENT_SONG("当前歌曲"),
}

enum class QualityProbeStatus(val label: String) {
    PENDING("待检测"),
    CHECKING("检测中"),
    AVAILABLE("可用"),
    UNAVAILABLE("不可用"),
}

enum class QualityProbeReason(val label: String) {
    NONE(""),
    NOT_DECLARED("未声明"),
    NOT_SUPPORTED("无此档位"),
    NO_COPYRIGHT("无版权/无该音质"),
    UNAUTHORIZED("权限不足"),
    LOGIN_REQUIRED("未登录"),
    PREVIEW_ONLY("仅试听"),
    DOWNGRADED("已降档"),
    UNCONFIRMED("无法确认音质"),
    RATE_LIMITED("触发限流"),
    RATE_LIMITED_SKIPPED("限流跳过"),
    TIMEOUT("超时"),
    FAILED("取链失败"),
}

data class QualityProbeTierResult(
    val tier: QualityProbeTier,
    val status: QualityProbeStatus = QualityProbeStatus.PENDING,
    val elapsedMs: Long? = null,
    val reason: QualityProbeReason = QualityProbeReason.NONE,
    val detail: String? = null,
) {
    val reasonText: String
        get() = detail?.takeIf(String::isNotBlank) ?: reason.label
}

internal enum class QualityProbePlatform(val key: String, val label: String) {
    NETEASE("wy", "网易云"),
    QQ_MUSIC("tx", "QQ 音乐"),
    KUGOU("kg", "酷狗"),
    QISHUI("qs", "汽水音乐"),
    YTMUSIC("ytmusic", "YouTube Music");

    internal fun toLxPlatform(): LxPlatform? = when (this) {
        NETEASE -> LxPlatform.NETEASE
        QQ_MUSIC -> LxPlatform.QQ_MUSIC
        KUGOU -> LxPlatform.KUGOU
        QISHUI -> LxPlatform.QISHUI
        YTMUSIC -> null
    }
}

internal fun LxPlatform.toProbePlatform(): QualityProbePlatform = when (this) {
    LxPlatform.NETEASE -> QualityProbePlatform.NETEASE
    LxPlatform.QQ_MUSIC -> QualityProbePlatform.QQ_MUSIC
    LxPlatform.KUGOU -> QualityProbePlatform.KUGOU
    LxPlatform.QISHUI -> QualityProbePlatform.QISHUI
}

internal const val YTMUSIC_FIXED_PROBE_VIDEO_ID = "hpSrLjc5SMs"

internal val YTMUSIC_FIXED_PROBE_SONG = Song(
    id = 0L,
    name = "Wonderwall",
    artists = "Oasis",
    album = "",
    durationMs = 258_000L,
    musicSource = MusicSource.SERVICE,
)

internal data class QualityProbePlatformResult(
    val platform: QualityProbePlatform,
    val trackTitle: String,
    val trackSubtitle: String,
    val tiers: List<QualityProbeTierResult>,
) {
    val availableCount: Int get() = tiers.count { it.status == QualityProbeStatus.AVAILABLE }
    val highestAvailableTier: QualityProbeTier?
        get() = tiers.lastOrNull { it.status == QualityProbeStatus.AVAILABLE }?.tier
}

internal data class AudioQualityProbeReport(
    val sourceIdentity: String = "",
    val sourceLabel: String = "",
    val targetMode: QualityProbeTargetMode = QualityProbeTargetMode.FIXED,
    val targetSongLabel: String? = null,
    val running: Boolean = false,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
    val platforms: List<QualityProbePlatformResult> = emptyList(),
    val undeclaredPlatforms: List<QualityProbePlatform> = emptyList(),
    val notice: String? = null,
)

data class QualityProbeQuotaStatus(
    val cooldownRemainingMs: Long = 0L,
    val remainingRuns: Int = AudioQualityProbeLimiter.DEFAULT_MAX_RUNS_PER_WINDOW,
    val maxRunsPerWindow: Int = AudioQualityProbeLimiter.DEFAULT_MAX_RUNS_PER_WINDOW,
    val quotaResetMs: Long = 0L,
) {
    val canStart: Boolean get() = cooldownRemainingMs <= 0L && remainingRuns > 0
}

sealed interface QualityProbeStartGate {
    data object Allowed : QualityProbeStartGate
    data class Cooldown(val remainingMs: Long) : QualityProbeStartGate
    data class QuotaExceeded(val resetMs: Long) : QualityProbeStartGate
}

/**
 * Enforces cooldown and rolling-window run limits so manual preflight never spams upstream APIs.
 */
class AudioQualityProbeLimiter(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxRunsPerWindow: Int = DEFAULT_MAX_RUNS_PER_WINDOW,
) {
    companion object {
        const val DEFAULT_COOLDOWN_MS = 30_000L
        const val DEFAULT_WINDOW_MS = 10 * 60_000L
        const val DEFAULT_MAX_RUNS_PER_WINDOW = 5
    }

    private val runTimestamps = ArrayDeque<Long>()
    private var lastFinishedAtMs: Long = Long.MIN_VALUE / 4

    @Synchronized
    fun status(nowMs: Long): QualityProbeQuotaStatus {
        pruneLocked(nowMs)
        val cooldownRemaining = (lastFinishedAtMs + cooldownMs - nowMs).coerceAtLeast(0L)
        val remaining = (maxRunsPerWindow - runTimestamps.size).coerceAtLeast(0)
        val resetMs = if (remaining == 0 && runTimestamps.isNotEmpty()) {
            (runTimestamps.first() + windowMs - nowMs).coerceAtLeast(0L)
        } else {
            0L
        }
        return QualityProbeQuotaStatus(
            cooldownRemainingMs = cooldownRemaining,
            remainingRuns = remaining,
            maxRunsPerWindow = maxRunsPerWindow,
            quotaResetMs = resetMs,
        )
    }

    @Synchronized
    fun checkStart(nowMs: Long): QualityProbeStartGate {
        val current = status(nowMs)
        return when {
            current.cooldownRemainingMs > 0L -> QualityProbeStartGate.Cooldown(current.cooldownRemainingMs)
            current.remainingRuns <= 0 -> QualityProbeStartGate.QuotaExceeded(current.quotaResetMs)
            else -> QualityProbeStartGate.Allowed
        }
    }

    @Synchronized
    fun recordRunFinished(finishedAtMs: Long, issuedRequests: Int) {
        if (issuedRequests <= 0) return
        pruneLocked(finishedAtMs)
        lastFinishedAtMs = finishedAtMs
        runTimestamps.addLast(finishedAtMs)
    }

    private fun pruneLocked(nowMs: Long) {
        while (runTimestamps.isNotEmpty() && nowMs - runTimestamps.first() >= windowMs) {
            runTimestamps.removeFirst()
        }
    }
}

internal data class TierProbePlan(
    val tier: QualityProbeTier,
    val preSettled: QualityProbeTierResult? = null,
)

internal data class PlatformProbePlan(
    val platform: QualityProbePlatform,
    val song: Song,
    val tiers: List<TierProbePlan>,
)

internal data class AudioQualityProbePlan(
    val sourceIdentity: String,
    val sourceLabel: String,
    val targetMode: QualityProbeTargetMode,
    val targetSongLabel: String? = null,
    val maxConcurrency: Int = 2,
    val tierSpacingMs: Long = 120L,
    val perTierTimeoutMs: Long = 10_000L,
    val totalTimeoutMs: Long = 90_000L,
    val maxRequestsPerRun: Int = 24,
    val platforms: List<PlatformProbePlan> = emptyList(),
    val undeclaredPlatforms: List<QualityProbePlatform> = emptyList(),
    val emptyNotice: String? = null,
)

internal sealed interface TierProbeOutcome {
    data object Available : TierProbeOutcome
    data class Unavailable(
        val reason: QualityProbeReason,
        val detail: String? = null,
    ) : TierProbeOutcome
}

internal interface QualityProbeExecutor {
    suspend fun prepare(targetMode: QualityProbeTargetMode, currentSong: Song?): AudioQualityProbePlan
    suspend fun probeTier(platform: QualityProbePlatform, song: Song, tier: QualityProbeTier, firstForPlatform: Boolean): TierProbeOutcome
}

internal class AudioQualityProbeRunner(
    private val executor: QualityProbeExecutor,
    private val limiter: AudioQualityProbeLimiter = AudioQualityProbeLimiter(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val elapsedClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleeper: suspend (Long) -> Unit = { ms -> if (ms > 0L) delay(ms) },
) {
    fun quotaStatus(): QualityProbeQuotaStatus = limiter.status(clockMs())

    suspend fun run(
        targetMode: QualityProbeTargetMode,
        currentSong: Song?,
        onUpdate: (AudioQualityProbeReport) -> Unit,
    ): AudioQualityProbeReport {
        val now = clockMs()
        when (val gate = limiter.checkStart(now)) {
            is QualityProbeStartGate.Cooldown -> {
                val sec = ((gate.remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                return AudioQualityProbeReport(
                    targetMode = targetMode,
                    notice = "请等待 ${sec} 秒冷却后再检测",
                ).also(onUpdate)
            }
            is QualityProbeStartGate.QuotaExceeded -> {
                val min = ((gate.resetMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                return AudioQualityProbeReport(
                    targetMode = targetMode,
                    notice = "10 分钟内检测次数已达上限，请约 ${min} 分钟后再试",
                ).also(onUpdate)
            }
            QualityProbeStartGate.Allowed -> Unit
        }

        val plan = try {
            executor.prepare(targetMode, currentSong)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ApiException) {
            return AudioQualityProbeReport(
                targetMode = targetMode,
                notice = error.message ?: "无法初始化音质检测",
            ).also(onUpdate)
        } catch (error: io.github.currencortex.music.data.lx.LxSourceException) {
            return AudioQualityProbeReport(
                targetMode = targetMode,
                notice = error.message ?: "无法初始化落雪音源",
            ).also(onUpdate)
        } catch (_: Exception) {
            return AudioQualityProbeReport(
                targetMode = targetMode,
                notice = "准备音质检测失败，请重试",
            ).also(onUpdate)
        }

        if (plan.platforms.isEmpty()) {
            return AudioQualityProbeReport(
                sourceIdentity = plan.sourceIdentity,
                sourceLabel = plan.sourceLabel,
                targetMode = plan.targetMode,
                targetSongLabel = plan.targetSongLabel,
                running = false,
                startedAtMs = now,
                finishedAtMs = clockMs(),
                undeclaredPlatforms = plan.undeclaredPlatforms,
                notice = plan.emptyNotice ?: "当前音源没有可检测的平台",
            ).also(onUpdate)
        }

        val stateLock = Any()
        val platformResults = plan.platforms.map { p ->
            QualityProbePlatformResult(
                platform = p.platform,
                trackTitle = p.song.name,
                trackSubtitle = p.song.artists,
                tiers = p.tiers.map { tierPlan ->
                    tierPlan.preSettled ?: QualityProbeTierResult(tierPlan.tier, QualityProbeStatus.PENDING)
                },
            )
        }.toMutableList()

        fun snapshot(running: Boolean, finishedAtMs: Long = 0L, notice: String? = null): AudioQualityProbeReport =
            synchronized(stateLock) {
                AudioQualityProbeReport(
                    sourceIdentity = plan.sourceIdentity,
                    sourceLabel = plan.sourceLabel,
                    targetMode = plan.targetMode,
                    targetSongLabel = plan.targetSongLabel,
                    running = running,
                    startedAtMs = now,
                    finishedAtMs = finishedAtMs,
                    platforms = platformResults.toList(),
                    undeclaredPlatforms = plan.undeclaredPlatforms,
                    notice = notice,
                )
            }

        fun updateTier(platformIndex: Int, tierIndex: Int, value: QualityProbeTierResult) {
            val report = synchronized(stateLock) {
                val current = platformResults[platformIndex]
                val updatedTiers = current.tiers.toMutableList()
                updatedTiers[tierIndex] = value
                platformResults[platformIndex] = current.copy(tiers = updatedTiers)
                AudioQualityProbeReport(
                    sourceIdentity = plan.sourceIdentity,
                    sourceLabel = plan.sourceLabel,
                    targetMode = plan.targetMode,
                    targetSongLabel = plan.targetSongLabel,
                    running = true,
                    startedAtMs = now,
                    platforms = platformResults.toList(),
                    undeclaredPlatforms = plan.undeclaredPlatforms,
                )
            }
            onUpdate(report)
        }

        onUpdate(snapshot(running = true))

        val issuedRequests = AtomicInteger(0)
        val semaphore = Semaphore(plan.maxConcurrency.coerceAtLeast(1))
        var runNotice: String? = null

        try {
            withTimeout(plan.totalTimeoutMs) {
                coroutineScope {
                    plan.platforms.mapIndexed { platformIndex, platformPlan ->
                        async {
                            semaphore.withPermit {
                                var rateLimited = false
                                var firstNetworkTier = true
                                for ((tierIndex, tierPlan) in platformPlan.tiers.withIndex()) {
                                    currentCoroutineContext().ensureActive()
                                    if (tierPlan.preSettled != null) continue
                                    if (rateLimited) {
                                        updateTier(
                                            platformIndex,
                                            tierIndex,
                                            QualityProbeTierResult(
                                                tier = tierPlan.tier,
                                                status = QualityProbeStatus.UNAVAILABLE,
                                                reason = QualityProbeReason.RATE_LIMITED_SKIPPED,
                                            ),
                                        )
                                        continue
                                    }
                                    if (issuedRequests.incrementAndGet() > plan.maxRequestsPerRun) {
                                        issuedRequests.decrementAndGet()
                                        updateTier(
                                            platformIndex,
                                            tierIndex,
                                            QualityProbeTierResult(
                                                tier = tierPlan.tier,
                                                status = QualityProbeStatus.UNAVAILABLE,
                                                reason = QualityProbeReason.FAILED,
                                                detail = "已达请求上限",
                                            ),
                                        )
                                        continue
                                    }
                                    if (!firstNetworkTier && plan.tierSpacingMs > 0L) {
                                        sleeper(plan.tierSpacingMs)
                                    }
                                    val isFirst = firstNetworkTier
                                    firstNetworkTier = false
                                    updateTier(
                                        platformIndex,
                                        tierIndex,
                                        QualityProbeTierResult(
                                            tier = tierPlan.tier,
                                            status = QualityProbeStatus.CHECKING,
                                        ),
                                    )
                                    val started = elapsedClockMs()
                                    val outcome = try {
                                        withTimeout(plan.perTierTimeoutMs) {
                                            executor.probeTier(platformPlan.platform, platformPlan.song, tierPlan.tier, isFirst)
                                        }
                                    } catch (_: TimeoutCancellationException) {
                                        currentCoroutineContext().ensureActive()
                                        TierProbeOutcome.Unavailable(QualityProbeReason.TIMEOUT)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: SocketTimeoutException) {
                                        TierProbeOutcome.Unavailable(QualityProbeReason.TIMEOUT)
                                    } catch (error: ApiException) {
                                        classifyApiException(error)
                                    } catch (_: Exception) {
                                        TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
                                    }
                                    val elapsed = (elapsedClockMs() - started).coerceAtLeast(0L)
                                    val result = when (outcome) {
                                        TierProbeOutcome.Available -> QualityProbeTierResult(
                                            tier = tierPlan.tier,
                                            status = QualityProbeStatus.AVAILABLE,
                                            elapsedMs = elapsed,
                                        )
                                        is TierProbeOutcome.Unavailable -> {
                                            if (outcome.reason == QualityProbeReason.RATE_LIMITED) {
                                                rateLimited = true
                                            }
                                            QualityProbeTierResult(
                                                tier = tierPlan.tier,
                                                status = QualityProbeStatus.UNAVAILABLE,
                                                elapsedMs = elapsed,
                                                reason = outcome.reason,
                                                detail = outcome.detail,
                                            )
                                        }
                                    }
                                    updateTier(platformIndex, tierIndex, result)
                                }
                            }
                        }
                    }.awaitAll()
                }
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            runNotice = "检测总耗时已达上限，部分档位未完成"
            synchronized(stateLock) {
                for (pIndex in platformResults.indices) {
                    val p = platformResults[pIndex]
                    val fixed = p.tiers.map { t ->
                        if (t.status == QualityProbeStatus.PENDING || t.status == QualityProbeStatus.CHECKING) {
                            t.copy(status = QualityProbeStatus.UNAVAILABLE, reason = QualityProbeReason.TIMEOUT)
                        } else t
                    }
                    platformResults[pIndex] = p.copy(tiers = fixed)
                }
            }
        } finally {
            limiter.recordRunFinished(clockMs(), issuedRequests.get())
        }

        val finishedReport = snapshot(running = false, finishedAtMs = clockMs(), notice = runNotice)
        DiagnosticEvents.info(
            "QualityProbe",
            "finished mode=${plan.targetMode.name} platforms=${finishedReport.platforms.size} requests=${issuedRequests.get()}",
        )
        onUpdate(finishedReport)
        return finishedReport
    }
}

internal fun eligibleProbeSong(song: Song?): Song? {
    if (song == null || song.video || song.neteaseCloud) return null
    if (song.musicSource !in setOf(MusicSource.NETEASE, MusicSource.QQ_MUSIC, MusicSource.KUGOU, MusicSource.QISHUI)) {
        return null
    }
    return song.takeIf { LxPlatform.entries.any { platform -> probeSongForPlatform(it, platform) != null } }
}

internal fun probeSongForPlatform(song: Song, platform: LxPlatform): Song? = when (platform) {
    LxPlatform.NETEASE -> when {
        song.musicSource == MusicSource.NETEASE && !song.neteaseCloud && song.id > 0L -> song
        else -> song.externalIds.neteaseId?.toLongOrNull()?.takeIf { it > 0L }?.let { neteaseId ->
            Song(
                id = neteaseId,
                name = song.name,
                artists = song.artists,
                album = song.album,
                durationMs = song.durationMs,
                musicSource = MusicSource.NETEASE,
                externalIds = song.externalIds,
            )
        }
    }
    LxPlatform.QQ_MUSIC -> when {
        song.musicSource == MusicSource.QQ_MUSIC &&
            (song.qqMusic?.mid?.let(lxQqMid::matches) == true ||
                song.externalIds.qqMusicId?.let(lxQqMid::matches) == true) -> song
        else -> song.externalIds.qqMusicId?.takeIf(lxQqMid::matches)?.let { mid ->
            Song(
                id = 0L,
                name = song.name,
                artists = song.artists,
                album = song.album,
                durationMs = song.durationMs,
                musicSource = MusicSource.QQ_MUSIC,
                externalIds = song.externalIds,
                qqMusic = QqMusicTrackRef(mid = mid, mediaMid = mid),
            )
        }
    }
    LxPlatform.KUGOU -> when {
        song.musicSource == MusicSource.KUGOU &&
            (song.kugou?.hash?.let(lxKugouHash::matches) == true ||
                (song.kugou?.albumAudioId ?: 0L) > 0L ||
                song.externalIds.kugouId?.let(lxKugouHash::matches) == true) -> song
        else -> song.externalIds.kugouId?.takeIf(lxKugouHash::matches)?.let { hash ->
            Song(
                id = 0L,
                name = song.name,
                artists = song.artists,
                album = song.album,
                durationMs = song.durationMs,
                musicSource = MusicSource.KUGOU,
                externalIds = song.externalIds,
                kugou = KugouTrackRef(hash = hash.uppercase(Locale.ROOT)),
            )
        }
    }
    LxPlatform.QISHUI -> when {
        song.musicSource == MusicSource.QISHUI &&
            (song.qishui?.id?.let(QishuiProtocol.MEDIA_ID::matches) == true ||
                song.externalIds.qishuiId?.let(QishuiProtocol.MEDIA_ID::matches) == true) -> song
        else -> song.externalIds.qishuiId?.takeIf(QishuiProtocol.MEDIA_ID::matches)?.let { mediaId ->
            Song(
                id = 0L,
                name = song.name,
                artists = song.artists,
                album = song.album,
                durationMs = song.durationMs,
                musicSource = MusicSource.QISHUI,
                externalIds = song.externalIds,
                qishui = QishuiTrackRef(id = mediaId),
            )
        }
    }
}

internal fun directAudioQualityFor(platform: LxPlatform, tier: QualityProbeTier): AudioQuality? = when (platform) {
    LxPlatform.NETEASE -> when (tier) {
        QualityProbeTier.STANDARD -> AudioQuality.STANDARD
        QualityProbeTier.HIGH -> AudioQuality.EXHIGH
        QualityProbeTier.LOSSLESS -> AudioQuality.LOSSLESS
        QualityProbeTier.FLAC_24BIT -> null
        QualityProbeTier.HIRES -> AudioQuality.HIRES
        QualityProbeTier.MASTER -> AudioQuality.JYMASTER
    }
    LxPlatform.QQ_MUSIC -> when (tier) {
        QualityProbeTier.STANDARD -> AudioQuality.STANDARD
        QualityProbeTier.HIGH -> AudioQuality.EXHIGH
        QualityProbeTier.LOSSLESS -> AudioQuality.LOSSLESS
        QualityProbeTier.FLAC_24BIT -> null
        QualityProbeTier.HIRES -> AudioQuality.HIRES
        QualityProbeTier.MASTER -> AudioQuality.QQ_MASTER
    }
    LxPlatform.KUGOU -> when (tier) {
        QualityProbeTier.STANDARD -> AudioQuality.STANDARD
        QualityProbeTier.HIGH -> AudioQuality.EXHIGH
        QualityProbeTier.LOSSLESS -> AudioQuality.LOSSLESS
        QualityProbeTier.FLAC_24BIT -> null
        QualityProbeTier.HIRES -> AudioQuality.HIRES
        QualityProbeTier.MASTER -> AudioQuality.KUGOU_VIPER_MASTER
    }
    LxPlatform.QISHUI -> when (tier) {
        QualityProbeTier.STANDARD -> AudioQuality.STANDARD
        QualityProbeTier.HIGH -> AudioQuality.EXHIGH
        QualityProbeTier.LOSSLESS -> AudioQuality.LOSSLESS
        QualityProbeTier.FLAC_24BIT -> null
        QualityProbeTier.HIRES -> AudioQuality.HIRES
        QualityProbeTier.MASTER -> null
    }
}

internal fun acceptedResolvedLevels(platform: QualityProbePlatform, tier: QualityProbeTier): Set<String> = when (platform) {
    QualityProbePlatform.NETEASE -> when (tier) {
        QualityProbeTier.STANDARD -> setOf("standard")
        QualityProbeTier.HIGH -> setOf("exhigh")
        QualityProbeTier.LOSSLESS -> setOf("lossless")
        QualityProbeTier.FLAC_24BIT -> setOf("flac24bit")
        QualityProbeTier.HIRES -> setOf("hires")
        QualityProbeTier.MASTER -> setOf("jymaster")
    }
    QualityProbePlatform.QQ_MUSIC -> when (tier) {
        QualityProbeTier.STANDARD -> setOf("standard", "m4a")
        QualityProbeTier.HIGH -> setOf("exhigh", "higher", "ogg320", "ogg192")
        QualityProbeTier.LOSSLESS -> setOf("lossless", "qq_ogg_640")
        QualityProbeTier.FLAC_24BIT -> setOf("flac24bit", "hires", "atmos2", "qq_studio")
        QualityProbeTier.HIRES -> setOf("hires")
        QualityProbeTier.MASTER -> setOf("qq_master", "master")
    }
    QualityProbePlatform.KUGOU -> when (tier) {
        QualityProbeTier.STANDARD -> setOf("standard")
        QualityProbeTier.HIGH -> setOf("exhigh")
        QualityProbeTier.LOSSLESS -> setOf("lossless")
        QualityProbeTier.FLAC_24BIT -> setOf("flac24bit")
        QualityProbeTier.HIRES -> setOf("hires")
        QualityProbeTier.MASTER -> setOf("kugou_viper_master")
    }
    QualityProbePlatform.QISHUI -> when (tier) {
        QualityProbeTier.STANDARD -> setOf("standard")
        QualityProbeTier.HIGH -> setOf("exhigh", "higher")
        QualityProbeTier.LOSSLESS -> setOf("lossless")
        QualityProbeTier.FLAC_24BIT -> setOf("flac24bit")
        QualityProbeTier.HIRES -> setOf("hires")
        QualityProbeTier.MASTER -> setOf("jymaster", "master")
    }
    QualityProbePlatform.YTMUSIC -> when (tier) {
        QualityProbeTier.STANDARD -> setOf("standard")
        QualityProbeTier.HIGH -> setOf("high")
        else -> emptySet()
    }
}

internal fun acceptedResolvedLevels(platform: LxPlatform, tier: QualityProbeTier): Set<String> =
    acceptedResolvedLevels(platform.toProbePlatform(), tier)

internal fun serverProbeLevelFor(platform: QualityProbePlatform, tier: QualityProbeTier): String? = when (platform) {
    QualityProbePlatform.NETEASE -> directAudioQualityFor(LxPlatform.NETEASE, tier)?.value
    QualityProbePlatform.QQ_MUSIC -> when (tier) {
        QualityProbeTier.STANDARD -> "standard"
        QualityProbeTier.HIGH -> "exhigh"
        QualityProbeTier.LOSSLESS -> "lossless"
        QualityProbeTier.HIRES -> "hires"
        QualityProbeTier.MASTER -> "master"
        else -> null
    }
    QualityProbePlatform.KUGOU -> when (tier) {
        QualityProbeTier.STANDARD -> "standard"
        QualityProbeTier.HIGH -> "exhigh"
        QualityProbeTier.LOSSLESS -> "lossless"
        else -> null
    }
    QualityProbePlatform.YTMUSIC -> when (tier) {
        QualityProbeTier.STANDARD -> "standard"
        QualityProbeTier.HIGH -> "high"
        else -> null
    }
    else -> null
}

internal fun evaluateResolvedSource(
    platform: QualityProbePlatform,
    tier: QualityProbeTier,
    url: String?,
    resolvedLevel: String,
    preview: Boolean = false,
): TierProbeOutcome {
    if (preview) return TierProbeOutcome.Unavailable(QualityProbeReason.PREVIEW_ONLY)
    val parsed = url?.toHttpUrlOrNull()
    if (parsed == null || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
        return TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
    }
    val normalized = resolvedLevel.trim().lowercase(Locale.ROOT)
    if (normalized.isBlank()) return TierProbeOutcome.Unavailable(QualityProbeReason.UNCONFIRMED)
    if (normalized in acceptedResolvedLevels(platform, tier)) return TierProbeOutcome.Available
    val actualLabel = AudioSource(url, resolvedLevel, 0, 0).qualityLabel
    val detail = if (actualLabel != "未知音质") "已降档($actualLabel)" else QualityProbeReason.DOWNGRADED.label
    return TierProbeOutcome.Unavailable(QualityProbeReason.DOWNGRADED, detail)
}

internal fun evaluateResolvedSource(
    platform: LxPlatform,
    tier: QualityProbeTier,
    url: String?,
    resolvedLevel: String,
    preview: Boolean = false,
): TierProbeOutcome = evaluateResolvedSource(platform.toProbePlatform(), tier, url, resolvedLevel, preview)

internal fun classifyApiException(error: ApiException): TierProbeOutcome.Unavailable = when (error.kind) {
    ErrorKind.Forbidden -> TierProbeOutcome.Unavailable(QualityProbeReason.UNAUTHORIZED)
    ErrorKind.Unauthorized, ErrorKind.NeteaseBindingRequired, ErrorKind.CurrentMusicAccountRequired ->
        TierProbeOutcome.Unavailable(QualityProbeReason.LOGIN_REQUIRED)
    ErrorKind.RateLimited, ErrorKind.NeteaseRateLimited -> TierProbeOutcome.Unavailable(QualityProbeReason.RATE_LIMITED)
    ErrorKind.Timeout -> TierProbeOutcome.Unavailable(QualityProbeReason.TIMEOUT)
    ErrorKind.AudioUnavailable, ErrorKind.NeteaseAudioUnavailable, ErrorKind.NotFound ->
        TierProbeOutcome.Unavailable(QualityProbeReason.NO_COPYRIGHT)
    else -> TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
}

internal fun classifyLxFailure(reason: LxFailureReason): TierProbeOutcome.Unavailable = when (reason) {
    LxFailureReason.COPYRIGHT -> TierProbeOutcome.Unavailable(QualityProbeReason.NO_COPYRIGHT)
    LxFailureReason.UNAUTHORIZED -> TierProbeOutcome.Unavailable(QualityProbeReason.UNAUTHORIZED)
    LxFailureReason.RATE_LIMITED -> TierProbeOutcome.Unavailable(QualityProbeReason.RATE_LIMITED)
    LxFailureReason.TIMEOUT -> TierProbeOutcome.Unavailable(QualityProbeReason.TIMEOUT)
    LxFailureReason.QUALITY_UNAVAILABLE -> TierProbeOutcome.Unavailable(QualityProbeReason.NO_COPYRIGHT)
    LxFailureReason.FAILED -> TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
}

/**
 * Production quality-probe executor wired to [AppContainer]. Never touches playback queues,
 * audio cache, source health badges, or smart-switch performance records.
 */
internal class AppAudioQualityProbeExecutor(
    private val container: AppContainer,
) : QualityProbeExecutor {
    @Volatile
    private var activeAccess: AudioSourceAccess = container.audioSettings.access()

    override suspend fun prepare(targetMode: QualityProbeTargetMode, currentSong: Song?): AudioQualityProbePlan =
        withContext(Dispatchers.IO) {
            container.audioSettings.ready.await()
            val access = container.audioSettings.access()
            activeAccess = access
            val usableSong = if (targetMode == QualityProbeTargetMode.CURRENT_SONG) eligibleProbeSong(currentSong) else null
            val targetSongLabel = usableSong?.let { song ->
                val artist = song.artists.takeIf(String::isNotBlank)?.let { " - $it" }.orEmpty()
                "${song.name}$artist"
            }

            if (targetMode == QualityProbeTargetMode.CURRENT_SONG && usableSong == null) {
                return@withContext AudioQualityProbePlan(
                    sourceIdentity = access.identity,
                    sourceLabel = sourceLabelFor(access),
                    targetMode = targetMode,
                    emptyNotice = "当前没有可检测的在线播放歌曲，请先播放歌曲或切换为固定测试歌曲",
                )
            }

            when (access.provider) {
                AudioProvider.LX -> prepareLx(access, targetMode, usableSong, targetSongLabel)
                AudioProvider.SERVER -> prepareServer(access, targetMode, usableSong, targetSongLabel)
                AudioProvider.NETEASE -> prepareDirect(access, targetMode, usableSong, targetSongLabel)
            }
        }

    private suspend fun prepareLx(
        access: AudioSourceAccess,
        targetMode: QualityProbeTargetMode,
        usableSong: Song?,
        targetSongLabel: String?,
    ): AudioQualityProbePlan {
        if (access.lxSourceId.isBlank()) {
            return AudioQualityProbePlan(
                sourceIdentity = access.identity,
                sourceLabel = "落雪音源",
                targetMode = targetMode,
                targetSongLabel = targetSongLabel,
                emptyNotice = "请先导入并选择一个落雪音源",
            )
        }
        val info = container.lxSources.inspectCapabilitiesForProbe(access.lxSourceId)
        val declaredPlatforms = LxPlatform.entries.filter { info.qualities(it).isNotEmpty() }
        val undeclaredPlatforms = (LxPlatform.entries - declaredPlatforms.toSet()).map(LxPlatform::toProbePlatform)
        if (declaredPlatforms.isEmpty()) {
            return AudioQualityProbePlan(
                sourceIdentity = access.identity,
                sourceLabel = "落雪音源 · ${info.name}",
                targetMode = targetMode,
                targetSongLabel = targetSongLabel,
                undeclaredPlatforms = undeclaredPlatforms,
                emptyNotice = "此音源未声明可用的平台播放接口",
            )
        }
        val platformPlans = declaredPlatforms.mapNotNull { platform ->
            val song = if (usableSong != null) probeSongForPlatform(usableSong, platform) else lxProbeSong(platform)
            if (song == null) return@mapNotNull null
            val declaredQualities = info.qualities(platform).toSet()
            val tiers = QualityProbeTier.entries.map { tier ->
                if (tier.lxKey in declaredQualities) {
                    TierProbePlan(tier)
                } else {
                    TierProbePlan(
                        tier = tier,
                        preSettled = QualityProbeTierResult(
                            tier = tier,
                            status = QualityProbeStatus.UNAVAILABLE,
                            reason = QualityProbeReason.NOT_DECLARED,
                        ),
                    )
                }
            }
            PlatformProbePlan(platform.toProbePlatform(), song, tiers)
        }
        val emptyNotice = if (platformPlans.isEmpty() && usableSong != null) {
            "当前落雪音源未声明「${LxPlatform.from(usableSong).label}」播放接口，可切换为固定测试歌曲"
        } else null
        return AudioQualityProbePlan(
            sourceIdentity = access.identity,
            sourceLabel = "落雪音源 · ${info.name}",
            targetMode = targetMode,
            targetSongLabel = targetSongLabel,
            maxConcurrency = 1,
            tierSpacingMs = 150L,
            platforms = platformPlans,
            undeclaredPlatforms = if (usableSong == null) undeclaredPlatforms else emptyList(),
            emptyNotice = emptyNotice,
        )
    }

    private fun prepareServer(
        access: AudioSourceAccess,
        targetMode: QualityProbeTargetMode,
        usableSong: Song?,
        targetSongLabel: String?,
    ): AudioQualityProbePlan {
        val serverSource = access.serverSource
            ?: return AudioQualityProbePlan(
                sourceIdentity = access.identity,
                sourceLabel = AudioProvider.SERVER.label,
                targetMode = targetMode,
                targetSongLabel = targetSongLabel,
                emptyNotice = "请先从当前服务器导入音源",
            )
        val supportedPlatforms = buildList {
            if (serverSource.supportsNetease()) add(QualityProbePlatform.NETEASE)
            if (serverSource.supportsQqmusic()) add(QualityProbePlatform.QQ_MUSIC)
            if (serverSource.supportsKugou()) add(QualityProbePlatform.KUGOU)
            if (serverSource.supportsYtmusic()) add(QualityProbePlatform.YTMUSIC)
        }
        val platformPlans = supportedPlatforms.mapNotNull { platform ->
            val song = when (platform) {
                QualityProbePlatform.YTMUSIC -> usableSong ?: YTMUSIC_FIXED_PROBE_SONG
                else -> {
                    val lx = platform.toLxPlatform() ?: return@mapNotNull null
                    if (usableSong != null) probeSongForPlatform(usableSong, lx) else lxProbeSong(lx)
                }
            }
            song?.let { PlatformProbePlan(platform, it, serverTierPlans(platform)) }
        }
        return AudioQualityProbePlan(
            sourceIdentity = access.identity,
            sourceLabel = "服务器音源 · ${serverSource.name}",
            targetMode = targetMode,
            targetSongLabel = targetSongLabel,
            maxConcurrency = 1,
            tierSpacingMs = 150L,
            platforms = platformPlans,
            emptyNotice = if (platformPlans.isEmpty()) "当前服务器音源${serverSource.platformSummary()}，可切换为固定测试歌曲" else null,
        )
    }

    private fun prepareDirect(
        access: AudioSourceAccess,
        targetMode: QualityProbeTargetMode,
        usableSong: Song?,
        targetSongLabel: String?,
    ): AudioQualityProbePlan {
        val platformPlans = LxPlatform.entries.mapNotNull { platform ->
            val song = if (usableSong != null) probeSongForPlatform(usableSong, platform) else lxProbeSong(platform)
            song?.let { PlatformProbePlan(platform.toProbePlatform(), it, directTierPlans(platform)) }
        }
        return AudioQualityProbePlan(
            sourceIdentity = access.identity,
            sourceLabel = AudioProvider.NETEASE.label,
            targetMode = targetMode,
            targetSongLabel = targetSongLabel,
            maxConcurrency = 2,
            tierSpacingMs = 120L,
            platforms = platformPlans,
        )
    }

    private fun serverTierPlans(platform: QualityProbePlatform): List<TierProbePlan> =
        QualityProbeTier.entries.map { tier ->
            if (serverProbeLevelFor(platform, tier) != null) {
                TierProbePlan(tier)
            } else {
                TierProbePlan(
                    tier = tier,
                    preSettled = QualityProbeTierResult(
                        tier = tier,
                        status = QualityProbeStatus.UNAVAILABLE,
                        reason = QualityProbeReason.NOT_SUPPORTED,
                    ),
                )
            }
        }

    private fun directTierPlans(platform: LxPlatform): List<TierProbePlan> =
        QualityProbeTier.entries.map { tier ->
            if (directAudioQualityFor(platform, tier) != null) {
                TierProbePlan(tier)
            } else {
                TierProbePlan(
                    tier = tier,
                    preSettled = QualityProbeTierResult(
                        tier = tier,
                        status = QualityProbeStatus.UNAVAILABLE,
                        reason = QualityProbeReason.NOT_SUPPORTED,
                    ),
                )
            }
        }

    private fun sourceLabelFor(access: AudioSourceAccess): String = when (access.provider) {
        AudioProvider.NETEASE -> AudioProvider.NETEASE.label
        AudioProvider.SERVER -> access.serverSource?.name?.let { "服务器音源 · $it" } ?: AudioProvider.SERVER.label
        AudioProvider.LX -> container.lxSources.state.value.firstOrNull { it.id == access.lxSourceId }
            ?.let { "落雪音源 · ${it.name}" } ?: AudioProvider.LX.label
    }

    override suspend fun probeTier(
        platform: QualityProbePlatform,
        song: Song,
        tier: QualityProbeTier,
        firstForPlatform: Boolean,
    ): TierProbeOutcome = withContext(Dispatchers.IO) {
        val access = activeAccess
        when (access.provider) {
            AudioProvider.LX -> {
                when (val result = container.lxSources.probeQuality(access.lxSourceId, song, tier.lxKey)) {
                    LxQualityProbeOutcome.Available -> TierProbeOutcome.Available
                    LxQualityProbeOutcome.NotDeclared -> TierProbeOutcome.Unavailable(QualityProbeReason.NOT_DECLARED)
                    is LxQualityProbeOutcome.Unavailable -> classifyLxFailure(result.reason)
                }
            }
            AudioProvider.SERVER -> {
                val level = serverProbeLevelFor(platform, tier)
                    ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.NOT_SUPPORTED)
                val serverSource = access.serverSource
                    ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
                val session = container.projectSession()
                if (session.token.isNullOrBlank()) {
                    return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.LOGIN_REQUIRED)
                }
                when (platform) {
                    QualityProbePlatform.NETEASE -> {
                        val quality = directAudioQualityFor(LxPlatform.NETEASE, tier)
                            ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.NOT_SUPPORTED)
                        val dto = container.serverAudioSources.resolve(
                            source = serverSource,
                            id = song.id,
                            quality = quality,
                            session = session,
                            refresh = true,
                            supportsDolby = false,
                        )
                        val preview = dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull
                        evaluateResolvedSource(QualityProbePlatform.NETEASE, tier, dto.url, dto.effectiveLevel, preview)
                    }
                    QualityProbePlatform.QQ_MUSIC -> {
                        val qqMid = serverQqTrackId(song)
                        val dto = if (qqMid != null) {
                            container.serverAudioSources.resolveQqmusic(
                                source = serverSource,
                                songMid = qqMid,
                                level = level,
                                session = session,
                                refresh = true,
                            )
                        } else {
                            container.serverAudioSources.resolveQqmusicMatch(
                                source = serverSource,
                                title = song.name,
                                artist = song.artists,
                                durationMs = song.durationMs,
                                level = level,
                                session = session,
                            )
                        }
                        val preview = dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull
                        evaluateResolvedSource(
                            QualityProbePlatform.QQ_MUSIC,
                            tier,
                            dto.url,
                            dto.quality.ifBlank { dto.level },
                            preview = preview,
                        )
                    }
                    QualityProbePlatform.KUGOU -> {
                        val kugouId = serverKugouTrackId(song)
                            ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.NO_COPYRIGHT)
                        val dto = try {
                            container.serverAudioSources.resolveKugou(
                                source = serverSource,
                                kugouId = kugouId,
                                level = level,
                                session = session,
                                refresh = true,
                            )
                        } catch (error: ApiException) {
                            val canEnrich = !serverKugouHasHash(song) &&
                                (song.kugou?.albumAudioId ?: 0L) > 0L &&
                                error.kind in setOf(ErrorKind.AudioUnavailable, ErrorKind.NeteaseAudioUnavailable, ErrorKind.NotFound, ErrorKind.Server)
                            if (!canEnrich) throw error
                            val detailed = withTimeoutOrNull(3_000L) { container.kugou.detail(song) } ?: throw error
                            val enrichedId = serverKugouTrackId(detailed)
                            if (!serverKugouHasHash(detailed) || enrichedId == null) throw error
                            container.serverAudioSources.resolveKugou(
                                source = serverSource,
                                kugouId = enrichedId,
                                level = level,
                                session = session,
                                refresh = true,
                            )
                        }
                        val preview = dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull
                        evaluateResolvedSource(
                            QualityProbePlatform.KUGOU,
                            tier,
                            dto.url,
                            dto.level.ifBlank { dto.quality },
                            preview = preview,
                        )
                    }
                    QualityProbePlatform.YTMUSIC -> {
                        val dto = if (song === YTMUSIC_FIXED_PROBE_SONG) {
                            container.serverAudioSources.resolveYtmusic(
                                source = serverSource,
                                videoId = YTMUSIC_FIXED_PROBE_VIDEO_ID,
                                level = level,
                                session = session,
                            )
                        } else {
                            container.serverAudioSources.resolveYtmusicMatch(
                                source = serverSource,
                                title = song.name,
                                artist = song.artists,
                                durationMs = song.durationMs,
                                level = level,
                                session = session,
                            )
                        }
                        val preview = dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull
                        evaluateResolvedSource(
                            QualityProbePlatform.YTMUSIC,
                            tier,
                            dto.url,
                            dto.quality.ifBlank { dto.level },
                            preview = preview,
                        )
                    }
                    else -> TierProbeOutcome.Unavailable(QualityProbeReason.NOT_SUPPORTED)
                }
            }
            AudioProvider.NETEASE -> {
                val lxPlatform = platform.toLxPlatform()
                    ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.NOT_SUPPORTED)
                val quality = directAudioQualityFor(lxPlatform, tier)
                    ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.NOT_SUPPORTED)
                when (lxPlatform) {
                    LxPlatform.NETEASE -> {
                        val gateway = container.nativeNetease
                            ?: return@withContext TierProbeOutcome.Unavailable(QualityProbeReason.FAILED)
                        container.neteaseSessions.ensureLoaded()
                        val session = container.audioSession()
                        val raw = gateway.request(
                            method = "GET",
                            path = "ncm/song/url",
                            query = mapOf("id" to "${song.id}", "level" to quality.value),
                            body = null,
                            expectedRevision = session.neteaseRevision,
                        )
                        val dto = ApiJson.decodeFromJsonElement<SongUrlDto>(raw)
                        val preview = dto.freeTrialInfo != null && dto.freeTrialInfo != JsonNull
                        evaluateResolvedSource(QualityProbePlatform.NETEASE, tier, dto.url, dto.level, preview)
                    }
                    LxPlatform.QQ_MUSIC -> {
                        val audio = container.qqMusic.source(song, quality)
                        evaluateResolvedSource(QualityProbePlatform.QQ_MUSIC, tier, audio.url, audio.level, audio.preview)
                    }
                    LxPlatform.KUGOU -> {
                        val audio = container.kugou.source(song, quality)
                        evaluateResolvedSource(QualityProbePlatform.KUGOU, tier, audio.url, audio.level, audio.preview)
                    }
                    LxPlatform.QISHUI -> {
                        val audio = container.qishui.source(song, quality, refresh = firstForPlatform)
                        evaluateResolvedSource(QualityProbePlatform.QISHUI, tier, audio.url, audio.level, audio.preview)
                    }
                }
            }
        }
    }
}
