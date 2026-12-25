package io.github.currencortex.music.feature.widget

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.currencortex.music.AppContainer
import io.github.currencortex.music.CurrentMusicApplication
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.qishui.mergeQishuiRecent
import io.github.currencortex.music.data.settings.MusicPlatform
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.ui.theme.CanvasTypography
import io.github.currencortex.music.ui.theme.MusicTextFormat
import io.github.currencortex.music.ui.theme.resolveCustomTypeface
import kotlinx.coroutines.*

class WidgetPlatformActivity : ComponentActivity() {
    companion object { const val PLAYLIST = "currentmusic.widget.PLAYLIST" }
    private lateinit var app: AppContainer
    private lateinit var panel: LinearLayout
    private lateinit var platform: MusicPlatform
    private var tab = 0
    private var job: Job? = null
    private var customTypefaceRegular: Typeface? = null
    private var customTypefaceMedium: Typeface? = null
    private var customTypefaceSemiBold: Typeface? = null

    private data class SheetColors(
        val surface: Int,
        val primaryText: Int,
        val secondaryText: Int,
        val accent: Int,
        val accentContainer: Int,
    )

    private lateinit var colors: SheetColors
    private val platforms = listOf(MusicPlatform.QQ_MUSIC, MusicPlatform.NETEASE, MusicPlatform.KUGOU, MusicPlatform.QISHUI, MusicPlatform.BILIBILI)
    private val icons = platforms.map { io.github.currencortex.music.ui.component.platformIcon(it) }
    private fun dp(n: Int) = (resources.displayMetrics.density * n + .5f).toInt()
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun resolveSheetColors(): SheetColors {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return if (night) {
            SheetColors(
                surface = Color.rgb(26, 28, 32),
                primaryText = Color.rgb(245, 245, 245),      // #F5F5F5 dark primary (no pure white halation)
                secondaryText = Color.argb(184, 245, 245, 245), // ~72% WCAG AA secondary
                accent = Color.rgb(106, 166, 255),
                accentContainer = Color.argb(46, 106, 166, 255),
            )
        } else {
            SheetColors(
                surface = Color.rgb(252, 253, 254),
                primaryText = Color.rgb(25, 27, 28),          // #191B1C light primary
                secondaryText = Color.rgb(92, 97, 106),       // >= 5.5:1 WCAG AA secondary
                accent = Color.rgb(30, 108, 245),
                accentContainer = 0xffeaf1ff.toInt(),
            )
        }
    }

    private fun typefaceForWeight(weight: Int): Typeface = when {
        weight >= 560 -> customTypefaceSemiBold ?: CanvasTypography.resolveTypeface(null, weight)
        weight >= 480 -> customTypefaceMedium ?: CanvasTypography.resolveTypeface(null, weight)
        else -> customTypefaceRegular ?: CanvasTypography.resolveTypeface(null, weight)
    }

    private fun label(
        value: String,
        sizeSp: Float,
        color: Int = colors.primaryText,
        weight: Int = 400,
        letterSpacingEm: Float = 0f,
        lineMultiplier: Float = 1.35f,
        tabular: Boolean = false,
    ) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = typefaceForWeight(weight)
        letterSpacing = letterSpacingEm
        includeFontPadding = false
        setLineSpacing(0f, lineMultiplier)
        fontFeatureSettings = if (tabular) "tnum, lnum, kern" else "kern"
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val current get() = app.playbackQueue.state.value.current
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        colors = resolveSheetColors()
        if (android.os.Build.VERSION.SDK_INT >= 30) setTranslucent(true)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM); window.setDimAmount(.36f); setFinishOnTouchOutside(true)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(colors.surface, 24)
            setPadding(dp(16), dp(12), dp(16), dp(20))
        }
        setContentView(panel)
        lifecycleScope.launch {
            app = (application as CurrentMusicApplication).awaitContainer(); app.ready.await()
            val customFontName = app.settings.state.value.customFont
            if (customFontName.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    customTypefaceRegular = resolveCustomTypeface(applicationContext, customFontName, weight = 400)
                    customTypefaceMedium = resolveCustomTypeface(applicationContext, customFontName, weight = 520)
                    customTypefaceSemiBold = resolveCustomTypeface(applicationContext, customFontName, weight = 600)
                }
            }
            platform = platforms.firstOrNull { it.name == current?.musicSource?.name } ?: app.musicSettings.state.value.musicPlatform
            if (intent.action == PLAYLIST) playlist() else sources()
        }
    }

    private fun header(name: String, tall: Boolean) {
        job?.cancel(); panel.removeAllViews()
        window.setLayout(-1, if (tall) (resources.displayMetrics.heightPixels * .58).toInt() else -2)
        // dialogTitle spec: 19sp SemiBold (600), -0.015em tracking, no trailing period.
        panel.addView(
            label(
                value = MusicTextFormat.stripTrailingTitlePeriod(name),
                sizeSp = 19f,
                color = colors.primaryText,
                weight = 600,
                letterSpacingEm = -0.015f,
                lineMultiplier = 1.37f,
            ).apply { gravity = Gravity.CENTER },
            -1,
            dp(48),
        )
    }

    private fun sources() {
        header("切换音源", false)
        platforms.forEachIndexed { i, p ->
            val active = p.name == current?.musicSource?.name
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(ImageView(this).apply { setImageResource(icons[i]) }, dp(38), dp(38))
            val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            // preferenceTitle (15sp W520) + preferenceSummary (13sp W400) with 3dp inner proximity gap
            titles.addView(label(p.label, 15f, colors.primaryText, weight = 520, letterSpacingEm = -0.004f))
            titles.addView(
                label(if (active) current?.name.orEmpty() else "选择此平台的歌曲", 13f, colors.secondaryText, weight = 400).apply {
                    setPadding(0, dp(3), 0, 0)
                },
            )
            row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(RadioButton(this).apply { isChecked = active; isClickable = false; isFocusable = false })
            row.setOnClickListener { platform = p; tab = 0; playlist() }
            panel.addView(row, -1, dp(60))
        }
    }

    private fun chips(options: List<String>, index: Int, choose: (Int) -> Unit) {
        val bar = LinearLayout(this)
        options.forEachIndexed { i, name ->
            // chipLabel spec: 12sp Medium (520), +0.01em tracking
            bar.addView(
                label(
                    value = name,
                    sizeSp = 12f,
                    color = if (i == index) colors.accent else colors.secondaryText,
                    weight = 520,
                    letterSpacingEm = 0.01f,
                ).apply {
                    gravity = Gravity.CENTER
                    if (i == index) background = rounded(colors.accentContainer, 16)
                    setOnClickListener { choose(i) }
                },
                LinearLayout.LayoutParams(0, dp(36), 1f),
            )
        }
        panel.addView(bar, -1, dp(42))
    }

    private fun playlist() {
        header("歌单", true)
        chips(platforms.map { it.label }, platforms.indexOf(platform)) { platform = platforms[it]; tab = 0; playlist() }
        val first = when (platform) { MusicPlatform.QQ_MUSIC -> "本周常听"; MusicPlatform.KUGOU -> "当前队列"; else -> "最近播放" }
        if (platform == MusicPlatform.BILIBILI) chips(listOf("当前队列"), 0) {}
        else chips(listOf(first, if (platform == MusicPlatform.QISHUI) "为你推荐" else "今日推荐", "我的收藏"), tab) { tab = it; playlist() }
        // buttonPrimary spec: 15sp Medium (550)
        val play = label("▶  播放全部", 15f, colors.primaryText, weight = 550).apply { isEnabled = false; alpha = .45f }
        panel.addView(play, -1, dp(44))
        val message = label("正在加载…", 13f, colors.secondaryText, weight = 400)
        panel.addView(message)
        val list = ListView(this).apply { divider = null }; panel.addView(list, -1, -1)
        val p = platform; val section = tab
        job = lifecycleScope.launch {
            val tracks = try { withContext(Dispatchers.IO) { songs(p, section).filter { it.musicSource.name == p.name } } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message.text = "未能读取歌单，请检查登录或网络 · 点此重试"; message.setOnClickListener { playlist() }; return@launch }
            if (tracks.isEmpty()) { message.text = "此列表暂无歌曲"; return@launch }
            message.visibility = View.GONE
            fun start(index: Int) {
                val player = app.playerController
                if (player.state.value.mode != PlayerMode.LOCAL || !player.state.value.canControlPlayback) {
                    Toast.makeText(this@WidgetPlatformActivity, "当前播放模式不允许替换队列", Toast.LENGTH_SHORT).show(); return
                }
                player.playList(tracks, index); finish()
            }
            play.isEnabled = true; play.alpha = 1f; play.setOnClickListener { start(0) }
            list.adapter = object : BaseAdapter() {
                override fun getCount() = tracks.size
                override fun getItem(position: Int) = tracks[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                    val row = recycled as? LinearLayout ?: LinearLayout(parent.context).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
                        // trackTitle (15sp W520, -0.005em) + trackSubtitle (12sp W400) with 2dp inner proximity gap
                        addView(label("", 15f, colors.primaryText, weight = 520, letterSpacingEm = -0.005f))
                        addView(label("", 12f, colors.secondaryText, weight = 400).apply {
                            setPadding(0, dp(2), 0, 0)
                        })
                    }
                    val song = tracks[position]
                    (row.getChildAt(0) as TextView).apply {
                        text = song.name
                        setTextColor(if (song.id == current?.id && song.musicSource == current?.musicSource) colors.accent else colors.primaryText)
                    }
                    (row.getChildAt(1) as TextView).text = song.artists
                    return row
                }
            }
            list.setOnItemClickListener { _, _, index, _ -> start(index) }
        }
    }

    private suspend fun songs(p: MusicPlatform, t: Int): List<Song> = when (p) {
        MusicPlatform.NETEASE -> when (t) {
            0 -> app.libraryRepository.recent(); 1 -> app.libraryRepository.daily().songs
            else -> app.primaryLibrary.likedPlaylist(false)?.songs ?: app.libraryRepository.likedSongs()
        }
        MusicPlatform.QQ_MUSIC -> when (t) {
            0 -> app.qqMusic.listeningRankPage().entries.map { it.song }; 1 -> app.qqMusic.daily().songs; else -> app.qqMusic.likedSongs()
        }
        MusicPlatform.KUGOU -> when (t) {
            0 -> app.playbackQueue.state.value.songs; 1 -> app.kugou.daily().songs; else -> app.kugou.likedSongs()
        }
        MusicPlatform.BILIBILI -> app.playbackQueue.state.value.songs
        MusicPlatform.QISHUI -> when (t) {
            0 -> {
                val a = app.qishui.state.value
                val local = app.qishuiRecent.loadSongs(a.effectiveUserId, limit = 200)
                val remote = if (!a.hasAccountSession) emptyList() else try { app.qishui.recent(limit = 100).songs }
                catch (e: CancellationException) { throw e } catch (e: Exception) { if (local.isEmpty()) throw e else emptyList() }
                mergeQishuiRecent(local, remote)
            }
            1 -> app.qishui.personalFm(preference = "familiar", first = true, limit = 100)
            else -> app.qishui.likedSongs()
        }
    }
}
