package io.github.currencortex.music.feature.player

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlaybackMode
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository

@Composable internal fun PlayerSongActionsBar(vm: PlayerViewModel, onComments: () -> Unit, onQueue: () -> Unit,
    onSleep: () -> Unit, onLike: (() -> Unit)?, onEffects: (() -> Unit)? = null, onOptions: (() -> Unit)? = null,
    onBiliLogin: () -> Unit) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val actions by vm.actions.collectAsStateWithLifecycle()
    val likePreview by vm.likePreview.collectAsStateWithLifecycle()
    val statuses by vm.libraryStatuses.collectAsStateWithLifecycle()
    val platformLikes by vm.usesNeteaseLibrary.collectAsStateWithLifecycle()
    val sleep by vm.sleepTimer.state.collectAsStateWithLifecycle()
    val id = NeteaseSongActionsRepository.songId(queue.current)
    val navidrome = queue.current?.privateLibrary == true
    val qqMusic = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.QQ_MUSIC
    val kugou = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.KUGOU
    val qishui = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.QISHUI
    val bili = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.BILIBILI
    val netease = queue.current?.musicSource == io.github.currencortex.music.data.song.MusicSource.NETEASE
    val current = actions.takeIf { it.songId == if (navidrome || qqMusic || kugou || qishui || bili) queue.current?.id else id }
    PlayerFunctionBar(actionCount = 5, transportAligned = onOptions != null) {
        // Match transport: fixed 48dp end buttons, three equally weighted middle slots.
        val middleSlot = if (onOptions != null) Modifier.weight(1f) else Modifier
        val liked = likePreview?.takeIf { it.song.id == queue.current?.id && it.song.musicSource == queue.current?.musicSource &&
            it.song.privateIdentity == queue.current?.privateIdentity }?.liked
            ?: if (platformLikes || navidrome || qqMusic || kugou || qishui || netease) current?.liked == true else statuses[queue.current?.id]?.liked == true
        if (bili) {
            val revision by vm.container.biliSession.revision.collectAsStateWithLifecycle()
            val states by vm.container.bilibili.states.collectAsStateWithLifecycle()
            val video = remember(states, queue.current?.id, revision) {
                states[queue.current?.id]?.takeIf { vm.container.biliSession.isSameAuthSession(it.revision) }
            }
            val selected = video?.liked == true
            val favSuffix = if (video?.favorite == true) "，已收藏" else ""
            PlayerIconButton(PlayerIcon.LIKE, (if (selected) "取消点赞" else "点赞") + favSuffix,
                { if (vm.container.biliSession.loggedIn) vm.togglePrimaryLike() else onBiliLogin() },
                Modifier.testTag("player_like"), selected = selected, count = current?.likeCount,
                countLabel = current?.likeCountLabel, showCount = true, enabled = !actions.liking,
                onLongClick = onLike, onLongClickLabel = "选择收藏夹")
        } else PlayerIconButton(PlayerIcon.LIKE, if (liked) "取消喜欢" else "喜欢", vm::togglePrimaryLike,
            Modifier.testTag("player_like"), selected = liked, count = current?.likeCount,
            countLabel = current?.likeCountLabel,
            showCount = true, enabled = queue.current?.video == false && queue.current?.musicSource != io.github.currencortex.music.data.song.MusicSource.LOCAL &&
                ((!qqMusic && !kugou && !qishui && !netease && queue.current?.musicSource != io.github.currencortex.music.data.song.MusicSource.EMBY) ||
                    current?.liked != null), onLongClick = onLike)
        Box(middleSlot, contentAlignment = Alignment.Center) {
            PlayerIconButton(PlayerIcon.COMMENT, "评论区", onComments, Modifier.testTag("player_comments"),
                count = current?.commentCount, showCount = true, enabled = id != null || qqMusic || kugou || qishui || bili)
        }
        Box(middleSlot, contentAlignment = Alignment.Center) {
            PlayerIconButton(PlayerIcon.ALARM, "定时关闭${if (sleep.enabled) "，正在计时" else ""}", onSleep,
                Modifier.testTag("player_sleep_timer"), selected = sleep.enabled)
        }
        if (onOptions != null) {
            Box(middleSlot, contentAlignment = Alignment.Center) {
                PlayerIconButton(PlayerIcon.EFFECTS, "音效", onEffects ?: {}, Modifier.testTag("player_effects"), enabled = onEffects != null)
            }
            PlayerIconButton(PlayerIcon.MORE, "播放与歌词设置", onOptions, Modifier.testTag("lyrics_options"))
        } else {
            PlayerPlaybackModeButton(vm)
            PlayerQueueButton(vm, onQueue)
        }
    }
}

@Composable internal fun PlayerPlaybackModeButton(vm: PlayerViewModel) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val player by vm.state.collectAsStateWithLifecycle()
    val together by vm.together.state.collectAsStateWithLifecycle()
    val shared by vm.together.queue.collectAsStateWithLifecycle()
    val mode = if (together.active) shared.mode else queue.mode
    PlayerIconButton(when (mode) {
        PlaybackMode.ONE -> PlayerIcon.REPEAT_ONE
        PlaybackMode.SHUFFLE -> PlayerIcon.SHUFFLE
        PlaybackMode.HEART -> PlayerIcon.HEART_MODE
        PlaybackMode.LIST -> PlayerIcon.REPEAT
    }, mode.label, vm::cyclePlaybackMode, Modifier.testTag("player_cycle_mode"),
        selected = mode == PlaybackMode.HEART, enabled = if (together.active) !together.busy else player.mode == PlayerMode.LOCAL,
        onLongClick = if (!together.active && player.mode == PlayerMode.LOCAL &&
            NeteaseSongActionsRepository.songId(queue.current) != null) {
            { vm.setPlaybackMode(PlaybackMode.HEART) }
        } else null, onLongClickLabel = "启用心动模式")
}

@Composable internal fun PlayerQueueButton(vm: PlayerViewModel, onQueue: () -> Unit) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val together by vm.together.state.collectAsStateWithLifecycle()
    val shared by vm.together.queue.collectAsStateWithLifecycle()
    PlayerIconButton(PlayerIcon.QUEUE, if (together.active) "一起听歌单，${shared.songs.size} 首" else "播放列表，${queue.songs.size} 首", onQueue, Modifier.testTag("open_player_queue"))
}
