package io.github.currencortex.music.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import io.github.currencortex.music.core.config.ServerDefaults
import io.github.currencortex.music.core.media.AudioQuality
import io.github.currencortex.music.core.media.PlaybackNetworkKind
import io.github.currencortex.music.core.network.ServerUrl
import io.github.currencortex.music.core.network.CurrentMusicServer
import io.github.currencortex.music.data.song.MusicSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal val mvLevels = listOf(2160, 1080, 720, 480, 240)

data class MusicSettings(val server: String = ServerDefaults.URL,
                         val mobileQuality: AudioQuality = AudioQuality.AUTO,
                         val wirelessQuality: AudioQuality = AudioQuality.AUTO,
                         val downloadQuality: AudioQuality = AudioQuality.AUTO,
                         val restoreQueue: Boolean = true,
                         val nickname: String = "", val accountId: Long = 0,
                         val preloadAudio: Boolean = true, val preloadMetered: Boolean = false,
                         val lyricsFontSize: Float = LyricsTypography.DEFAULT_SIZE,
                         val lyricsWeight: LyricsWeight = LyricsWeight.CURRENT,
                         val lyricsOffsetMs: Long = 0,
                         val lyricsDisplay: LyricsDisplayOptions = LyricsDisplayOptions(),
                         val neteaseMainLibrary: Boolean = true,
                         val allowConcurrentPlayback: Boolean = true,
                         val transitionMode: MusicTransitionMode = MusicTransitionMode.SMART,
                         val crossfadeSeconds: Int = 5,
                         val lyricsSource: LyricsSource = LyricsSource.AUTO,
                         val lyricsFont: LyricsFont = LyricsFont.SYSTEM, val lyricsFontFile: String = "",
                         val serverMode: CurrentMusicServer = CurrentMusicServer.AUTO,
                         val customServer: String = "",
                         val listeningSource: ListeningSource = ListeningSource.LOCAL,
                         val musicPlatform: MusicPlatform = MusicPlatform.NETEASE,
                         val qqMobileQuality: AudioQuality = AudioQuality.AUTO,
                         val qqWirelessQuality: AudioQuality = AudioQuality.AUTO,
                         val qqDownloadQuality: AudioQuality = AudioQuality.AUTO,
                         val kugouMobileQuality: AudioQuality = AudioQuality.AUTO,
                         val kugouWirelessQuality: AudioQuality = AudioQuality.AUTO,
                         val kugouDownloadQuality: AudioQuality = AudioQuality.AUTO,
                         /** Mirror the current lyric line into the system media card, lockscreen and Bluetooth AVRCP title. */
                         val bluetoothLyrics: Boolean = false,
                         /** Publish timed lyrics to Lyricon (词幕) for its status-bar display. */
                         val lyriconStatusBar: Boolean = true,
                         /** Save a companion LRC beside the downloaded audio; lyrics are always embedded. */
                         val downloadLyricsFile: Boolean = false,
                         /** Save companion artwork beside the downloaded audio; artwork is always embedded. */
                         val downloadCoverFile: Boolean = false,
                         val volumeNormalizationEnabled: Boolean = false,
                         val volumeNormalizationTarget: VolumeNormalizationTarget = VolumeNormalizationTarget.STANDARD,
                         val volumeNormalizationAdaptive: Boolean = true,
                         val volumeNormalizationAlbumGain: Boolean = false,
                         val autoplayOnLaunch: Boolean = false,
                         /** Step over tracks that are 30 seconds or shorter, or that fail to play. */
                         val autoSkipShortOrFailed: Boolean = false,
                         val notificationFavoriteMode: NotificationFavoriteMode = NotificationFavoriteMode.SYNC_PLATFORM,
                         val notificationPlayerStyle: NotificationPlayerStyle = NotificationPlayerStyle.defaultFor(),
                         val playerKeepScreenOn: Boolean = false,
                         val qishuiMobileQuality: AudioQuality = AudioQuality.AUTO,
                         val qishuiWirelessQuality: AudioQuality = AudioQuality.AUTO,
                         val qishuiDownloadQuality: AudioQuality = AudioQuality.AUTO,
                         val biliMobileQuality: AudioQuality = AudioQuality.AUTO,
                         val biliWirelessQuality: AudioQuality = AudioQuality.AUTO,
                         val openCopiedSongLinks: Boolean = false,
                         val mvMobileQuality: Int = 720, val mvWirelessQuality: Int = 1080) {
    fun mvQualityFor(network: PlaybackNetworkKind) =
        if (network == PlaybackNetworkKind.WIRELESS) mvWirelessQuality else mvMobileQuality

    fun qualityFor(source: MusicSource?, network: PlaybackNetworkKind = PlaybackNetworkKind.MOBILE): AudioQuality = when (source) {
        MusicSource.QQ_MUSIC -> if (network == PlaybackNetworkKind.WIRELESS) qqWirelessQuality else qqMobileQuality
        MusicSource.KUGOU -> if (network == PlaybackNetworkKind.WIRELESS) kugouWirelessQuality else kugouMobileQuality
        MusicSource.BILIBILI -> if (network == PlaybackNetworkKind.WIRELESS) biliWirelessQuality else biliMobileQuality
        MusicSource.QISHUI -> if (network == PlaybackNetworkKind.WIRELESS) qishuiWirelessQuality else qishuiMobileQuality
        else -> if (network == PlaybackNetworkKind.WIRELESS) wirelessQuality else mobileQuality
    }

    fun downloadQualityFor(source: MusicSource?): AudioQuality = when (source) {
        MusicSource.QQ_MUSIC -> qqDownloadQuality
        MusicSource.KUGOU -> kugouDownloadQuality
        MusicSource.QISHUI -> qishuiDownloadQuality
        else -> downloadQuality
    }
}

enum class MusicPlatform(val label: String) {
    NETEASE("网易云音乐"), QQ_MUSIC("QQ 音乐"), KUGOU("酷狗音乐"), QISHUI("汽水音乐"), BILIBILI("哔哩哔哩");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: NETEASE }
}

enum class ListeningSource(val label: String) {
    LOCAL("CurrentMusicX"), NETEASE("网易云");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: LOCAL }
}

enum class NotificationFavoriteMode(val label: String) {
    SYNC_PLATFORM("同步到对应音乐平台"),
    APP_ONLY("仅收藏在软件内");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: SYNC_PLATFORM }
}

enum class NotificationPlayerStyle(val label: String) {
    SYSTEM("系统原生样式"),
    CUSTOM("自定义经典样式");
    companion object {
        fun defaultFor(manufacturer: String? = android.os.Build.MANUFACTURER): NotificationPlayerStyle {
            val vendor = manufacturer.orEmpty().trim()
            return if (vendor.equals("vivo", ignoreCase = true) || vendor.equals("iqoo", ignoreCase = true)) {
                CUSTOM
            } else {
                SYSTEM
            }
        }
        fun from(value: String?, manufacturer: String? = android.os.Build.MANUFACTURER) =
            entries.firstOrNull { it.name == value } ?: defaultFor(manufacturer)
    }
}

enum class LyricsFont(val label: String) {
    SYSTEM("系统字体"), WENKAI("霞鹜文楷"), IMPORTED("导入字体");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: SYSTEM }
}

enum class LyricsSource(val label: String) {
    AUTO("自动择优 · 逐字优先"), CURRENT_MUSIC("CurrentMusic 歌词"), NETEASE("网易云歌词"), LOCAL("本地内嵌歌词");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: AUTO }
}

enum class MusicTransitionMode { OFF, SMART, CROSSFADE;
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: SMART }
}

enum class VolumeNormalizationTarget(val targetLufs: Float, val label: String, val summary: String) {
    QUIET(-18f, "柔和 (-18 LUFS)", "ReplayGain 标准，保留更大动态范围"),
    GENTLE(-16f, "均衡 (-16 LUFS)", "接近 Apple 音量平衡，兼顾动态与响度"),
    STANDARD(-14f, "标准 (-14 LUFS)", "主流流媒体响度基准，日常聆听推荐"),
    LOUD(-11f, "响亮 (-11 LUFS)", "适合嘈杂环境或外放，内置防削波限幅");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: STANDARD }
}

enum class KaraokeScope(val label: String) {
    CURRENT("仅当前行"), ALL("拓展全部行"), ALWAYS("总是");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: ALL }
}

enum class LyricsStyle(val label: String) {
    CLASSIC("经典"), APPLE_MUSIC("Apple Music");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: CLASSIC }
}


/** How much of the lyric stage is drawn; AUTO resolves against the device before the first frame. */
enum class LyricsRenderQuality(val label: String) {
    AUTO("自动"), FULL("高清"), BALANCED("均衡"), POWER_SAVER("省电");
    companion object { fun from(value: String?) = entries.firstOrNull { it.name == value } ?: AUTO }
}

data class LyricsDisplayOptions(
    val centered: Boolean = false, val fontWeight: Int = 500,
    val blur: Boolean = true, val stagger: Boolean = true,
    val karaokeScope: KaraokeScope = KaraokeScope.ALL, val hideControls: Boolean = false,
    val translation: Boolean = true, val romanization: Boolean = false, val wordAnimation: Boolean = true,
    val perspective: Boolean = false,
    val glow: Boolean = true, val wordLift: Boolean = true,
    val smoke: Boolean = false,
    val particles: Boolean = false,
    val style: LyricsStyle = LyricsStyle.CLASSIC,
    val appleMusic: AppleMusicLyricsOptions = AppleMusicLyricsOptions(),
    val renderQuality: LyricsRenderQuality = LyricsRenderQuality.AUTO,
) {
    /** Classic stages own their layout; their saved options must not constrain Apple Music. */
    fun normalized(): LyricsDisplayOptions {
        val value = copy(appleMusic = appleMusic.normalized())
        return when {
            style == LyricsStyle.APPLE_MUSIC -> value
            particles -> value.copy(centered = true, perspective = false, smoke = false)
            smoke -> value.copy(centered = true, perspective = false)
            else -> value
        }
    }
}

enum class LyricsWeight(val label: String) {
    NORMAL("常规"), ALL("全部粗体"), CURRENT("仅当前行粗体");
    fun isBold(current: Boolean) = this == ALL || (this == CURRENT && current)
    companion object {
        fun from(value: String?) = entries.firstOrNull { it.name == value } ?: CURRENT
    }
}

object LyricsTypography {
    const val DEFAULT_SIZE = 30f
    const val MIN_SIZE = 22f
    const val MAX_SIZE = 40f
    fun normalize(value: Float) = if (value.isFinite()) value.coerceIn(MIN_SIZE, MAX_SIZE) else DEFAULT_SIZE
}
class MusicSettingsRepository(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val platform = stringPreferencesKey("music.platform")
    private val server = stringPreferencesKey("music.server")
    private val serverMode = stringPreferencesKey("music.serverMode")
    private val customServer = stringPreferencesKey("music.customServer")
    private val quality = stringPreferencesKey("music.quality")
    private val mobileQuality = stringPreferencesKey("music.quality.mobile")
    private val wirelessQuality = stringPreferencesKey("music.quality.wireless")
    private val downloadQuality = stringPreferencesKey("music.quality.download")
    private val qqQuality = stringPreferencesKey("music.qqQuality")
    private val qqMobileQuality = stringPreferencesKey("music.qqQuality.mobile")
    private val qqWirelessQuality = stringPreferencesKey("music.qqQuality.wireless")
    private val qqDownloadQuality = stringPreferencesKey("music.qqQuality.download")
    private val kugouMobileQuality = stringPreferencesKey("music.kugouQuality.mobile")
    private val kugouWirelessQuality = stringPreferencesKey("music.kugouQuality.wireless")
    private val kugouDownloadQuality = stringPreferencesKey("music.kugouQuality.download")
    private val legacyQishuiQuality = stringPreferencesKey("music.qishuiQuality")
    private val qishuiMobileQuality = stringPreferencesKey("music.qishuiMobileQuality")
    private val qishuiWirelessQuality = stringPreferencesKey("music.qishuiWirelessQuality")
    private val qishuiDownloadQuality = stringPreferencesKey("music.qishuiDownloadQuality")
    private val biliMobileQuality = stringPreferencesKey("music.biliQuality.mobile")
    private val biliWirelessQuality = stringPreferencesKey("music.biliQuality.wireless")
    private val restore = booleanPreferencesKey("music.restore")
    private val autoplayOnLaunch = booleanPreferencesKey("music.autoplayOnLaunch")
    private val autoSkipShortOrFailed = booleanPreferencesKey("music.autoSkipShortOrFailed")
    private val nickname = stringPreferencesKey("account.nickname")
    private val account = longPreferencesKey("account.id")
    private val preload = booleanPreferencesKey("music.preload")
    private val metered = booleanPreferencesKey("music.preloadMetered")
    private val lyricsSize = floatPreferencesKey("lyrics.fontSize")
    private val lyricsFont = stringPreferencesKey("lyrics.font")
    private val lyricsFontFile = stringPreferencesKey("lyrics.fontFile")
    private val lyricsWeight = stringPreferencesKey("lyrics.weight")
    private val lyricsOffset = longPreferencesKey("lyrics.offsetMs")
    private val lyricsSource = stringPreferencesKey("lyrics.source")
    private val lyricsRenderQuality = stringPreferencesKey("lyrics.renderQuality")
    private val lyricsSourceMigration = intPreferencesKey("lyrics.source.automaticMigrationVersion")
    private val bluetoothLyrics = booleanPreferencesKey("lyrics.bluetooth")
    private val lyriconStatusBar = booleanPreferencesKey("lyrics.lyricon")
    private val downloadLyricsFile = booleanPreferencesKey("download.lyricsFile")
    private val downloadCoverFile = booleanPreferencesKey("download.coverFile")
    private val centered = booleanPreferencesKey("lyrics.centered")
    private val fontWeight = intPreferencesKey("lyrics.fontWeight")
    private val blur = booleanPreferencesKey("lyrics.blur")
    private val stagger = booleanPreferencesKey("lyrics.stagger")
    private val karaokeScope = stringPreferencesKey("lyrics.karaokeScope")
    private val hideControls = booleanPreferencesKey("lyrics.hideControls")
    private val translation = booleanPreferencesKey("lyrics.translation")
    private val romanization = booleanPreferencesKey("lyrics.romanization")
    private val wordAnimation = booleanPreferencesKey("lyrics.wordAnimation")
    private val perspective = booleanPreferencesKey("lyrics.perspective")
    private val glow = booleanPreferencesKey("lyrics.glow")
    private val wordLift = booleanPreferencesKey("lyrics.wordLift")
    private val smoke = booleanPreferencesKey("lyrics.smoke")
    private val particles = booleanPreferencesKey("lyrics.particles")
    private val lyricsStyle = stringPreferencesKey("lyrics.style")
    private val appleLineSpacing = floatPreferencesKey("lyrics.appleMusic.lineSpacing")
    private val appleLineHeight = floatPreferencesKey("lyrics.appleMusic.lineHeight")
    private val appleAnimationSpeed = floatPreferencesKey("lyrics.appleMusic.animationSpeed")
    private val appleGlowIntensity = floatPreferencesKey("lyrics.appleMusic.glowIntensity")
    private val appleBlurStrength = floatPreferencesKey("lyrics.appleMusic.blurStrength")
    private val neteaseMain = booleanPreferencesKey("library.neteaseMain")
    private val listeningSource = stringPreferencesKey("listening.source")
    private val concurrentPlayback = booleanPreferencesKey("music.allowConcurrentPlayback")
    private val transition = stringPreferencesKey("music.transitionMode")
    private val crossfadeSeconds = intPreferencesKey("music.crossfadeSeconds")
    private val openCopiedSongLinks = booleanPreferencesKey("playback.openCopiedSongLinks")
    private val mvMobileQuality = intPreferencesKey("playback.mvQuality.mobile")
    private val mvWirelessQuality = intPreferencesKey("playback.mvQuality.wireless")
    private val volumeNormalizationEnabled = booleanPreferencesKey("playback.volumeNormalization")
    private val volumeNormalizationTarget = stringPreferencesKey("playback.volumeNormalizationTarget")
    private val volumeNormalizationAdaptive = booleanPreferencesKey("playback.volumeNormalizationAdaptive")
    private val volumeNormalizationAlbumGain = booleanPreferencesKey("playback.volumeNormalizationAlbumGain")
    private val notificationFavoriteMode = stringPreferencesKey("notification.favoriteMode")
    private val notificationPlayerStyle = stringPreferencesKey("notification.playerStyle")
    private val notificationPermissionPrompted = booleanPreferencesKey("notification.permissionPrompted")
    private val playerKeepScreenOn = booleanPreferencesKey("music.playerKeepScreenOn")
    init {
        scope.launch {
            try {
                store.edit { p ->
                    if ((p[lyricsSourceMigration] ?: 0) < LYRICS_SOURCE_AUTOMATIC_VERSION) {
                        p[lyricsSource] = LyricsSource.AUTO.name
                        p[lyricsSourceMigration] = LYRICS_SOURCE_AUTOMATIC_VERSION
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: java.io.IOException) {
                // The read side already uses AUTO until migration commits. A temporarily
                // unavailable disk must not crash playback; a new repository retries it.
            }
        }
    }
    private fun decodeLyricsSource(p: Preferences) =
        if ((p[lyricsSourceMigration] ?: 0) < LYRICS_SOURCE_AUTOMATIC_VERSION) LyricsSource.AUTO
        else LyricsSource.from(p[lyricsSource])
    private fun decodeAppleMusic(p: Preferences) = AppleMusicLyricsOptions(
        lineSpacing = p[appleLineSpacing] ?: AppleMusicLyricsOptions.DEFAULT_LINE_SPACING,
        lineHeight = p[appleLineHeight] ?: AppleMusicLyricsOptions.DEFAULT_LINE_HEIGHT,
        animationSpeed = p[appleAnimationSpeed] ?: AppleMusicLyricsOptions.DEFAULT_ANIMATION_SPEED,
        glowIntensity = p[appleGlowIntensity] ?: AppleMusicLyricsOptions.DEFAULT_GLOW_INTENSITY,
        blurStrength = p[appleBlurStrength] ?: AppleMusicLyricsOptions.DEFAULT_BLUR_STRENGTH,
    )
    private fun decode(p: Preferences): MusicSettings {
        val legacyQuality = AudioQuality.from(p[quality].orEmpty())
        val legacyQqQuality = p[qqQuality]?.let(AudioQuality::from) ?: when (legacyQuality) {
            AudioQuality.STANDARD -> AudioQuality.STANDARD
            AudioQuality.EXHIGH, AudioQuality.HIGHER -> AudioQuality.EXHIGH
            AudioQuality.LOSSLESS, AudioQuality.HIRES -> AudioQuality.LOSSLESS
            else -> AudioQuality.AUTO
        }
        return MusicSettings(p[server] ?: ServerDefaults.URL,
            p[mobileQuality]?.let(AudioQuality::from) ?: legacyQuality,
            p[wirelessQuality]?.let(AudioQuality::from) ?: legacyQuality,
            p[downloadQuality]?.let(AudioQuality::from) ?: legacyQuality,
        p[restore] ?: true, p[nickname].orEmpty(), p[account] ?: 0,
        p[preload] ?: true, p[metered] ?: false, LyricsTypography.normalize(p[lyricsSize] ?: LyricsTypography.DEFAULT_SIZE),
        LyricsWeight.from(p[lyricsWeight]), p[lyricsOffset] ?: 0,
        LyricsDisplayOptions(p[centered] ?: false, (p[fontWeight] ?: 500).coerceIn(400, 900),
            p[blur] ?: true, p[stagger] ?: true, KaraokeScope.from(p[karaokeScope]), p[hideControls] ?: false,
            p[translation] ?: true, p[romanization] ?: false, p[wordAnimation] ?: true,
            p[perspective] ?: false, p[glow] ?: true, p[wordLift] ?: true, p[smoke] ?: false, p[particles] ?: false,
            LyricsStyle.from(p[lyricsStyle]), decodeAppleMusic(p),
            p[lyricsRenderQuality]?.let(LyricsRenderQuality::from) ?: LyricsRenderQuality.AUTO).normalized(), p[neteaseMain] ?: true,
        p[concurrentPlayback] ?: true, MusicTransitionMode.from(p[transition]), (p[crossfadeSeconds] ?: 5).coerceIn(1, 12), decodeLyricsSource(p),
        LyricsFont.from(p[lyricsFont]), p[lyricsFontFile].orEmpty(),
        CurrentMusicServer.from(p[serverMode], p[server]),
            p[customServer] ?: p[server]?.takeIf { CurrentMusicServer.infer(it) == CurrentMusicServer.CUSTOM }.orEmpty(),
            ListeningSource.from(p[listeningSource]),
            MusicPlatform.from(p[platform]),
            p[qqMobileQuality]?.let(AudioQuality::from) ?: legacyQqQuality,
            p[qqWirelessQuality]?.let(AudioQuality::from) ?: legacyQqQuality,
            p[qqDownloadQuality]?.let(AudioQuality::from) ?: legacyQuality,
            p[kugouMobileQuality]?.let(AudioQuality::from) ?: AudioQuality.AUTO,
            p[kugouWirelessQuality]?.let(AudioQuality::from) ?: AudioQuality.AUTO,
            p[kugouDownloadQuality]?.let(AudioQuality::from) ?: AudioQuality.AUTO,
            p[bluetoothLyrics] ?: false,
            p[lyriconStatusBar] ?: true,
            p[downloadLyricsFile] ?: false,
            p[downloadCoverFile] ?: false,
            p[volumeNormalizationEnabled] ?: false,
            VolumeNormalizationTarget.from(p[volumeNormalizationTarget]),
            p[volumeNormalizationAdaptive] ?: true,
            p[volumeNormalizationAlbumGain] ?: false,
            autoplayOnLaunch = p[autoplayOnLaunch] ?: false,
            autoSkipShortOrFailed = p[autoSkipShortOrFailed] ?: false,
            notificationFavoriteMode = NotificationFavoriteMode.from(p[notificationFavoriteMode]),
            notificationPlayerStyle = NotificationPlayerStyle.from(p[notificationPlayerStyle]),
            playerKeepScreenOn = p[playerKeepScreenOn] ?: false,
            qishuiMobileQuality = (p[qishuiMobileQuality] ?: p[legacyQishuiQuality])?.let { AudioQuality.from(it).takeUnless { quality -> quality == AudioQuality.AUTO } } ?: AudioQuality.AUTO,
            qishuiWirelessQuality = (p[qishuiWirelessQuality] ?: p[legacyQishuiQuality])?.let { AudioQuality.from(it).takeUnless { quality -> quality == AudioQuality.AUTO } } ?: AudioQuality.AUTO,
            qishuiDownloadQuality = (p[qishuiDownloadQuality] ?: p[legacyQishuiQuality])?.let { AudioQuality.from(it).takeUnless { quality -> quality == AudioQuality.AUTO } } ?: AudioQuality.AUTO,
            biliMobileQuality = p[biliMobileQuality]?.let(AudioQuality::from) ?: AudioQuality.AUTO,
            biliWirelessQuality = p[biliWirelessQuality]?.let(AudioQuality::from) ?: AudioQuality.AUTO,
            openCopiedSongLinks = p[openCopiedSongLinks] ?: false,
            mvMobileQuality = (p[mvMobileQuality] ?: 720).let { if (it in mvLevels) it else 720 },
            mvWirelessQuality = (p[mvWirelessQuality] ?: 1080).let { if (it in mvLevels) it else 1080 })
    }
    // Read the persisted value directly, without the StateFlow's initial defaults.
    val concurrentPlaybackEnabled = store.data.map { it[concurrentPlayback] ?: true }.distinctUntilChanged()
    val state = store.data.map(::decode)
        .stateIn(scope, SharingStarted.Eagerly, MusicSettings())
    val serverSelection = store.data.map {
        CurrentMusicServer.from(it[serverMode], it[server]) to (it[server] ?: ServerDefaults.URL)
    }.distinctUntilChanged()
    suspend fun snapshot(): MusicSettings {
        val p = store.data.first()
        return decode(p)
    }
    suspend fun setServer(value: String) {
        val normalized = ServerUrl.normalize(value)
        store.edit {
            // Restoring the same saved account must not turn AUTO/CDN back into MAIN.
            if (it[server] != normalized) it[serverMode] = CurrentMusicServer.infer(normalized).name
            it[server] = normalized
            if (CurrentMusicServer.infer(normalized) == CurrentMusicServer.CUSTOM) it[customServer] = normalized
        }
    }
    suspend fun setServerSelection(mode: CurrentMusicServer, value: String) {
        val normalized = ServerUrl.normalize(value)
        require(mode == CurrentMusicServer.CUSTOM || CurrentMusicServer.builtIn(normalized))
        store.edit {
            it[server] = normalized
            it[serverMode] = mode.name
            if (mode == CurrentMusicServer.CUSTOM) it[customServer] = normalized
        }
    }
    suspend fun setMobileQuality(value: AudioQuality, qq: Boolean = false, kugou: Boolean = false,
        qishui: Boolean = false, bilibili: Boolean = false) {
        store.edit {
            when {
                bilibili -> it[biliMobileQuality] = value.value
                qishui -> it[qishuiMobileQuality] = value.value
                kugou -> it[kugouMobileQuality] = value.value
                qq -> it[qqMobileQuality] = value.value
                else -> it[mobileQuality] = value.value
            }
        }
    }
    suspend fun setWirelessQuality(value: AudioQuality, qq: Boolean = false, kugou: Boolean = false,
        qishui: Boolean = false, bilibili: Boolean = false) {
        store.edit {
            when {
                bilibili -> it[biliWirelessQuality] = value.value
                qishui -> it[qishuiWirelessQuality] = value.value
                kugou -> it[kugouWirelessQuality] = value.value
                qq -> it[qqWirelessQuality] = value.value
                else -> it[wirelessQuality] = value.value
            }
        }
    }
    suspend fun setDownloadQuality(value: AudioQuality, qq: Boolean = false, kugou: Boolean = false,
        qishui: Boolean = false) {
        store.edit {
            when {
                qishui -> it[qishuiDownloadQuality] = value.value
                kugou -> it[kugouDownloadQuality] = value.value
                qq -> it[qqDownloadQuality] = value.value
                else -> it[downloadQuality] = value.value
            }
        }
    }
    suspend fun setRestore(value: Boolean) { store.edit { it[restore] = value } }
    suspend fun setAutoplayOnLaunch(value: Boolean) { store.edit { it[autoplayOnLaunch] = value } }
    suspend fun setAutoSkipShortOrFailed(value: Boolean) { store.edit { it[autoSkipShortOrFailed] = value } }
    suspend fun setConcurrentPlayback(value: Boolean) { store.edit { it[concurrentPlayback] = value } }
    suspend fun setPlayerKeepScreenOn(value: Boolean) { store.edit { it[playerKeepScreenOn] = value } }
    suspend fun setTransitionMode(value: MusicTransitionMode) { store.edit { it[transition] = value.name } }
    suspend fun setCrossfadeSeconds(value: Int) { store.edit { it[crossfadeSeconds] = value.coerceIn(1, 12) } }
    suspend fun setPreload(value: Boolean) { store.edit { it[preload] = value } }
    suspend fun setPreloadMetered(value: Boolean) { store.edit { it[metered] = value } }
    suspend fun setLyricsFontSize(value: Float) { store.edit { it[lyricsSize] = LyricsTypography.normalize(value) } }
    suspend fun setLyricsFont(value: LyricsFont) { store.edit { it[lyricsFont] = value.name } }
    suspend fun setLyricsFontFile(value: String) { store.edit { it[lyricsFontFile] = value; it[lyricsFont] = LyricsFont.IMPORTED.name } }
    suspend fun setLyricsWeight(value: LyricsWeight) { store.edit { it[lyricsWeight] = value.name } }
    suspend fun setLyricsOffset(value: Long) { store.edit { it[lyricsOffset] = value.coerceIn(-60000, 60000) } }
    suspend fun setBluetoothLyrics(value: Boolean) { store.edit { it[bluetoothLyrics] = value } }
    suspend fun setLyriconStatusBar(value: Boolean) { store.edit { it[lyriconStatusBar] = value } }
    suspend fun setDownloadLyricsFile(value: Boolean) { store.edit { it[downloadLyricsFile] = value } }
    suspend fun setDownloadCoverFile(value: Boolean) { store.edit { it[downloadCoverFile] = value } }
    suspend fun setOpenCopiedSongLinks(value: Boolean) { store.edit { it[openCopiedSongLinks] = value } }
    private val mvChoices = stringSetPreferencesKey("playback.mvSources")
    suspend fun mvChoice(key: String): MusicSource? {
        val name = store.data.first()[mvChoices]?.firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
        return MusicSource.entries.find { it.name == name }
    }
    suspend fun setMvChoice(key: String, source: MusicSource?) {
        store.edit { prefs ->
            val values = prefs[mvChoices].orEmpty().filterNot { it.startsWith("$key=") }.takeLast(299)
            prefs[mvChoices] = if (source == null) values.toSet() else values.toSet() + "$key=${source.name}"
        }
    }
    suspend fun setMvMobileQuality(value: Int) { store.edit { it[mvMobileQuality] = value.also { require(it in mvLevels) } } }
    suspend fun setMvWirelessQuality(value: Int) { store.edit { it[mvWirelessQuality] = value.also { require(it in mvLevels) } } }
    suspend fun setVolumeNormalizationEnabled(value: Boolean) { store.edit { it[volumeNormalizationEnabled] = value } }
    suspend fun setVolumeNormalizationTarget(value: VolumeNormalizationTarget) { store.edit { it[volumeNormalizationTarget] = value.name } }
    suspend fun setVolumeNormalizationAdaptive(value: Boolean) { store.edit { it[volumeNormalizationAdaptive] = value } }
    suspend fun setVolumeNormalizationAlbumGain(value: Boolean) { store.edit { it[volumeNormalizationAlbumGain] = value } }
    suspend fun setLyricsSource(value: LyricsSource) {
        store.edit {
            it[lyricsSource] = value.name
            // A user choice made before startup migration runs must already be authoritative.
            it[lyricsSourceMigration] = maxOf(it[lyricsSourceMigration] ?: 0, LYRICS_SOURCE_AUTOMATIC_VERSION)
        }
    }
    suspend fun editLyricsDisplay(transform: (LyricsDisplayOptions) -> LyricsDisplayOptions) {
        store.edit { p ->
            val value = transform(decode(p).lyricsDisplay).normalized()
            p[centered] = value.centered; p[fontWeight] = value.fontWeight.coerceIn(400, 900)
            p[blur] = value.blur; p[stagger] = value.stagger; p[karaokeScope] = value.karaokeScope.name
            p[hideControls] = value.hideControls; p[translation] = value.translation
            p[romanization] = value.romanization; p[wordAnimation] = value.wordAnimation
            p[perspective] = value.perspective
            p[glow] = value.glow; p[wordLift] = value.wordLift
            p[lyricsRenderQuality] = value.renderQuality.name
            p[smoke] = value.smoke
            p[particles] = value.particles
            p[lyricsStyle] = value.style.name
            p[appleLineSpacing] = value.appleMusic.lineSpacing
            p[appleLineHeight] = value.appleMusic.lineHeight
            p[appleAnimationSpeed] = value.appleMusic.animationSpeed
            p[appleGlowIntensity] = value.appleMusic.glowIntensity
            p[appleBlurStrength] = value.appleMusic.blurStrength
        }
    }
    suspend fun setAccount(id: Long, name: String) { store.edit { it[account] = id; it[nickname] = name } }
    suspend fun setNeteaseMainLibrary(value: Boolean) { store.edit { it[neteaseMain] = value } }
    suspend fun setMusicPlatform(value: MusicPlatform) { store.edit { it[platform] = value.name } }
    suspend fun setListeningSource(value: ListeningSource) { store.edit { it[listeningSource] = value.name } }
    suspend fun setNotificationFavoriteMode(value: NotificationFavoriteMode) { store.edit { it[notificationFavoriteMode] = value.name } }
    suspend fun setNotificationPlayerStyle(value: NotificationPlayerStyle) { store.edit { it[notificationPlayerStyle] = value.name } }
    suspend fun isNotificationPermissionPrompted(): Boolean = store.data.first()[notificationPermissionPrompted] == true
    suspend fun markNotificationPermissionPrompted() { store.edit { it[notificationPermissionPrompted] = true } }
}

private const val LYRICS_SOURCE_AUTOMATIC_VERSION = 1
