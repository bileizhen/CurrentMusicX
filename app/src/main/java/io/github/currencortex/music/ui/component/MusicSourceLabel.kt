package io.github.currencortex.music.ui.component

import androidx.annotation.StringRes
import io.github.currencortex.music.R
import io.github.currencortex.music.data.song.MusicSource

@StringRes
internal fun musicSourceLabelRes(source: MusicSource?): Int? = when (source) {
    MusicSource.NETEASE -> R.string.widget_source_netease
    MusicSource.QQ_MUSIC -> R.string.widget_source_qq
    MusicSource.KUGOU -> R.string.widget_source_kugou
    MusicSource.QISHUI -> R.string.widget_source_qishui
    MusicSource.BILIBILI -> R.string.widget_source_bilibili
    MusicSource.NAVIDROME -> R.string.widget_source_navidrome
    MusicSource.EMBY -> R.string.widget_source_emby
    MusicSource.LOCAL -> R.string.widget_source_local
    MusicSource.APPLE_MUSIC -> R.string.widget_source_apple
    MusicSource.SPOTIFY -> R.string.widget_source_spotify
    MusicSource.SERVICE, null -> null
}
