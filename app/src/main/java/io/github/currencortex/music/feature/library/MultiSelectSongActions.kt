// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.currencortex.music.core.media.PlayerMode
import io.github.currencortex.music.core.media.supportsRoomQueue
import io.github.currencortex.music.core.network.AppResult
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.NeteaseSongActionsRepository
import io.github.currencortex.music.data.song.Song
import io.github.currencortex.music.feature.download.QueueDownloadDialog
import io.github.currencortex.music.ui.component.LocalRoomSongRequest
import io.github.currencortex.music.ui.component.MultiSelectAction
import io.github.currencortex.music.ui.component.MultiSelectChromeEffect
import io.github.currencortex.music.ui.component.MultiSelectContainer
import io.github.currencortex.music.ui.component.MultiSelectState
import io.github.currencortex.music.ui.component.MusicDialog
import io.github.currencortex.music.ui.component.MusicDialogActions
import io.github.currencortex.music.ui.component.MusicDialogButton
import io.github.currencortex.music.ui.component.MusicIcons
import io.github.currencortex.music.ui.component.distinctSelectedTracks
import io.github.currencortex.music.ui.theme.MusicTheme
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Reusable COUI 17 multi-select host for song-list, playlist, album, artist, and search screens.
 *
 * Coordinates global MiniPlayer hiding + back handling via [MultiSelectChromeEffect], builds
 * capability-aware primary (`<= 4`) + overflow ("更多") [MultiSelectAction] lists for
 * [MultiSelectContainer], and hosts destructive-removal confirmation and [QueueDownloadDialog].
 */
@Composable
fun SongMultiSelectHost(
    selection: MultiSelectState,
    songs: List<Song>,
    rowKeys: List<String>,
    library: LibraryViewModel,
    play: (List<Song>, Int) -> Unit,
    modifier: Modifier = Modifier,
    isLikesCollection: Boolean = false,
    canRemove: Boolean = false,
    removeLabel: String = "移出歌单",
    removeConfirmTitle: String = removeLabel,
    removeConfirmMessage: (Int) -> String = { "确定将已选的 $it 首歌曲从当前歌单移出吗？" },
    onRemoveSelected: (suspend (List<IndexedValue<Song>>) -> AppResult<Unit>)? = null,
    allowLike: Boolean = true,
    allowAddToPlaylist: Boolean = true,
    allowDownload: Boolean = true,
    onAfterBatchLike: (() -> Unit)? = null,
    scrimColor: Color = COUITheme.colorScheme.background,
    content: @Composable () -> Unit,
) {
    val container = library.container
    val scope = rememberCoroutineScope()
    val batch by library.batchFavorites.collectAsStateWithLifecycle()
    val likeBusy by library.primaryLikeBusy.collectAsStateWithLifecycle()
    val playerState by container.playerController.state.collectAsStateWithLifecycle()
    val roomRequest = LocalRoomSongRequest.current

    val statuses by library.statuses.collectAsStateWithLifecycle()
    val likesUseNetease by container.primaryLibrary.likesUseNetease.collectAsStateWithLifecycle()
    val neteaseLikes by container.neteaseSongActions.likedState.collectAsStateWithLifecycle()
    val qqLikes by container.qqMusic.likedState.collectAsStateWithLifecycle()
    val kugouLikes by container.kugou.likedState.collectAsStateWithLifecycle()
    val qishuiLikes by container.qishui.likedState.collectAsStateWithLifecycle()
    val biliStates by container.bilibili.states.collectAsStateWithLifecycle()
    val navidromeLikes by container.navidrome.likes.collectAsStateWithLifecycle()
    val embyLikes by container.emby.likes.collectAsStateWithLifecycle()

    var removeConfirmOpen by remember { mutableStateOf(false) }
    var downloadSongs by remember { mutableStateOf<List<Song>?>(null) }

    val effectiveBusy = selection.busy || batch.running
    val effectiveBusyMessage = when {
        selection.busy && !selection.busyMessage.isNullOrBlank() -> selection.busyMessage
        batch.running && batch.total > 0 -> {
            val verb = batch.label.ifBlank { "处理" }
            "正在${verb} ${batch.completed} / ${batch.total} 首"
        }
        batch.running -> "正在处理…"
        else -> null
    }

    MultiSelectChromeEffect(
        active = selection.active,
        onBack = {
            if (!effectiveBusy) {
                when {
                    removeConfirmOpen -> removeConfirmOpen = false
                    downloadSongs != null -> downloadSongs = null
                    else -> selection.exit()
                }
            }
        },
    )

    val selectedEntries = remember(songs, rowKeys, selection.selectedKeys) {
        selection.selectedEntries(songs, rowKeys)
    }
    val selectedSongs = remember(selectedEntries) { selectedEntries.map { it.value } }
    val distinctSongs = remember(selectedSongs) { distinctSelectedTracks(selectedSongs) }
    val hasSelection = selectedSongs.isNotEmpty()
    val inRoom = playerState.mode == PlayerMode.ROOM || roomRequest != null
    val roomAttached = playerState.mode == PlayerMode.ROOM && container.playerController.external != null
    val roomSupportsNext = roomAttached && container.playerController.supportsEnqueueNext
    val queueCaps = remember(selectedSongs, inRoom, roomAttached, roomSupportsNext) {
        resolveMultiSelectQueueCapabilities(
            selectedSongs = selectedSongs,
            inRoom = inRoom,
            roomAttached = roomAttached,
            roomSupportsNext = roomSupportsNext,
        )
    }

    fun isSongLiked(song: Song): Boolean = when (song.musicSource) {
        MusicSource.QQ_MUSIC -> song.id in qqLikes
        MusicSource.KUGOU -> song.id in kugouLikes
        MusicSource.BILIBILI -> biliStates[song.id]
            ?.takeIf { container.biliSession.isSameAuthSession(it.revision) }
            ?.liked == true
        MusicSource.QISHUI -> song.id in qishuiLikes
        MusicSource.NETEASE -> if (likesUseNetease) {
            NeteaseSongActionsRepository.songId(song) in neteaseLikes
        } else {
            statuses[song.id]?.liked == true
        }
        MusicSource.NAVIDROME -> navidromeLikes[song.id] == true
        MusicSource.EMBY -> embyLikes[song.id] == true
        else -> statuses[song.id]?.liked == true
    }

    val likeableSelected = remember(distinctSongs) { distinctSongs.filter(::supportsBatchLike) }
    val listHasLikeable = remember(songs) { songs.any(::supportsBatchLike) }
    val showLike = allowLike && (likeableSelected.isNotEmpty() || (!hasSelection && listHasLikeable))
    val likeEnabled = hasSelection && likeableSelected.isNotEmpty() && !likeBusy

    val allSelectedLiked = likeableSelected.isNotEmpty() && likeableSelected.all(::isSongLiked)
    val someSelectedLiked = likeableSelected.any(::isSongLiked)
    val referenceSongs = distinctSongs.ifEmpty { songs }
    val isPureBili = referenceSongs.isNotEmpty() && referenceSongs.all { it.musicSource == MusicSource.BILIBILI }
    val primaryUnlike = isLikesCollection || allSelectedLiked
    val primaryLikeLabel = if (isPureBili) {
        if (primaryUnlike) "取消点赞" else "点赞"
    } else {
        if (primaryUnlike) "取消喜欢" else "喜欢"
    }
    val secondaryUnlike = showLike && !primaryUnlike && someSelectedLiked

    val playlistTargetSource = remember(distinctSongs) { singlePlaylistTargetSource(distinctSongs) }
    val listHasAddable = remember(songs) { songs.any(::supportsAddToPlaylist) }
    val showPlaylist = allowAddToPlaylist && listHasAddable
    val playlistEnabled = hasSelection && playlistTargetSource != null
    val playlistLabel = if (playlistTargetSource == MusicSource.BILIBILI || (!hasSelection && isPureBili)) {
        "收藏夹"
    } else {
        "加入歌单"
    }

    val downloadableSelected = remember(distinctSongs) { distinctSongs.filter { it.canDownload } }
    val listHasDownloadable = remember(songs) { songs.any { it.canDownload } }
    val showDownload = allowDownload && listHasDownloadable
    val downloadEnabled = hasSelection && downloadableSelected.isNotEmpty()

    val showRemove = canRemove && onRemoveSelected != null

    val playAction = MultiSelectAction(
        id = "play",
        label = "播放",
        icon = MusicIcons.Play,
        enabled = queueCaps.playEnabled,
        onClick = {
            if (!inRoom && selectedSongs.isNotEmpty()) {
                play(selectedSongs, 0)
                selection.exit()
            }
        },
    )
    val playNextPrimaryAction = MultiSelectAction(
        id = "play_next",
        label = "下一首",
        icon = MusicIcons.NextTrack,
        enabled = queueCaps.playNextEnabled,
        onClick = {
            if (inRoom) {
                if (!roomSupportsNext) {
                    container.errorNotices.show("当前房间暂不支持插播下一首")
                    return@MultiSelectAction
                }
                if (selectedSongs.any { !it.supportsRoomQueue() }) {
                    container.errorNotices.show("一起听房间仅支持网易云歌曲")
                    return@MultiSelectAction
                }
            }
            if (container.playerController.addAll(selectedSongs, next = true)) {
                container.errorNotices.showMessage("已添加 ${selectedSongs.size} 首到下一首播放")
                selection.exit()
            }
        },
    )
    val playNextOverflowAction = playNextPrimaryAction.copy(label = "下一首播放")
    val enqueueAction = MultiSelectAction(
        id = "enqueue",
        label = "加入队列",
        icon = MusicIcons.List,
        enabled = queueCaps.enqueueEnabled,
        onClick = {
            if (inRoom) {
                if (!roomAttached) {
                    container.errorNotices.show("请先退出一起听")
                    return@MultiSelectAction
                }
                if (selectedSongs.any { !it.supportsRoomQueue() }) {
                    container.errorNotices.show("一起听房间仅支持网易云歌曲")
                    return@MultiSelectAction
                }
            }
            if (container.playerController.addAll(selectedSongs, next = false)) {
                container.errorNotices.showMessage(
                    if (inRoom) "已提交 ${selectedSongs.size} 首到房间队列"
                    else "已添加 ${selectedSongs.size} 首到播放队列",
                )
                selection.exit()
            }
        },
    )
    val likeAction = MultiSelectAction(
        id = if (primaryUnlike) "unlike" else "like",
        label = primaryLikeLabel,
        icon = if (primaryUnlike) MusicIcons.HeartFilled else MusicIcons.Heart,
        enabled = likeEnabled,
        onClick = {
            library.setSelectedFavorites(likeableSelected, liked = !primaryUnlike) {
                selection.exit()
                onAfterBatchLike?.invoke()
            }
        },
    )
    val secondaryUnlikeAction = MultiSelectAction(
        id = "unlike",
        label = if (isPureBili) "取消点赞" else "取消喜欢",
        icon = MusicIcons.HeartFilled,
        enabled = likeEnabled,
        onClick = {
            library.setSelectedFavorites(likeableSelected, liked = false) {
                selection.exit()
                onAfterBatchLike?.invoke()
            }
        },
    )
    val playlistAction = MultiSelectAction(
        id = "add_playlist",
        label = playlistLabel,
        icon = MusicIcons.Add,
        enabled = playlistEnabled,
        onClick = {
            library.choosePlaylist(distinctSongs, onAdded = { selection.exit() })
        },
    )
    val removeAction = MultiSelectAction(
        id = "remove",
        label = removeLabel,
        icon = MusicIcons.Trash,
        enabled = hasSelection,
        destructive = true,
        onClick = { removeConfirmOpen = true },
    )
    val downloadAction = MultiSelectAction(
        id = "download",
        label = "下载",
        icon = MusicIcons.Download,
        enabled = downloadEnabled,
        onClick = { downloadSongs = downloadableSelected },
    )

    val (primaryActions, overflowActions) = buildMultiSelectActionGroups(
        playAction = playAction,
        playNextPrimaryAction = playNextPrimaryAction,
        playNextOverflowAction = playNextOverflowAction,
        enqueueAction = enqueueAction,
        likeAction = likeAction.takeIf { showLike },
        secondaryUnlikeAction = secondaryUnlikeAction.takeIf { secondaryUnlike },
        playlistAction = playlistAction.takeIf { showPlaylist },
        removeAction = removeAction.takeIf { showRemove },
        downloadAction = downloadAction.takeIf { showDownload },
    )

    MultiSelectContainer(
        active = selection.active,
        actions = primaryActions,
        modifier = modifier,
        overflowActions = overflowActions,
        busy = effectiveBusy,
        busyMessage = effectiveBusyMessage,
        scrimColor = scrimColor,
        content = content,
    )

    if (removeConfirmOpen && onRemoveSelected != null) {
        val snapshotEntries = selectedEntries
        val count = snapshotEntries.size
        MusicDialog(
            title = removeConfirmTitle,
            onDismiss = { if (!effectiveBusy) removeConfirmOpen = false },
        ) {
            Text(
                text = removeConfirmMessage(count),
                style = MusicTheme.typography.bodySecondary,
                color = COUITheme.colorScheme.labelSecondaryVariant,
            )
            MusicDialogActions {
                MusicDialogButton(
                    text = "取消",
                    onClick = { removeConfirmOpen = false },
                    modifier = Modifier.weight(1f).testTag("multi_select_remove_cancel"),
                    enabled = !effectiveBusy,
                )
                MusicDialogButton(
                    text = removeLabel,
                    onClick = {
                        if (effectiveBusy || snapshotEntries.isEmpty()) return@MusicDialogButton
                        removeConfirmOpen = false
                        selection.setBusy(true, "正在${removeLabel}…")
                        scope.launch {
                            try {
                                when (val result = onRemoveSelected(snapshotEntries)) {
                                    is AppResult.Success -> selection.exit()
                                    is AppResult.Failure -> {
                                        selection.setBusy(false)
                                        container.errorNotices.show(result.message)
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                selection.setBusy(false)
                                throw cancelled
                            } catch (error: Exception) {
                                selection.setBusy(false)
                                container.errorNotices.show(error.message ?: "${removeLabel}失败，请重试")
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("multi_select_remove_confirm"),
                    enabled = !effectiveBusy && count > 0,
                    destructive = true,
                )
            }
        }
    }

    QueueDownloadDialog(
        container = container,
        songs = downloadSongs.orEmpty(),
        show = downloadSongs != null,
        onDismiss = { downloadSongs = null },
    )
}

internal fun buildMultiSelectActionGroups(
    playAction: MultiSelectAction,
    playNextPrimaryAction: MultiSelectAction,
    playNextOverflowAction: MultiSelectAction,
    enqueueAction: MultiSelectAction,
    likeAction: MultiSelectAction?,
    secondaryUnlikeAction: MultiSelectAction?,
    playlistAction: MultiSelectAction?,
    removeAction: MultiSelectAction?,
    downloadAction: MultiSelectAction?,
): Pair<List<MultiSelectAction>, List<MultiSelectAction>> {
    val primary = mutableListOf(playAction)
    val overflow = mutableListOf<MultiSelectAction>()

    if (likeAction == null && playlistAction == null && removeAction == null && downloadAction == null) {
        primary += playNextPrimaryAction
        primary += enqueueAction
        return primary to emptyList()
    }

    var enqueueInOverflow = false
    if (removeAction != null) {
        likeAction?.let { primary += it }
        playlistAction?.let { primary += it }
        if (primary.size < 3) {
            primary += enqueueAction
        } else {
            enqueueInOverflow = true
        }
        primary += removeAction
    } else {
        primary += enqueueAction
        likeAction?.let { primary += it }
        playlistAction?.let { primary += it }
    }

    val secondary = mutableListOf<MultiSelectAction>()
    secondary += playNextOverflowAction
    if (enqueueInOverflow) secondary += enqueueAction
    secondaryUnlikeAction?.let { secondary += it }
    downloadAction?.let { secondary += it }

    if (primary.size + secondary.size <= 4) {
        primary += secondary.map { if (it.id == "play_next") playNextPrimaryAction else it }
    } else {
        if (primary.size < 4 && downloadAction != null) {
            secondary.remove(downloadAction)
            primary += downloadAction
        }
        overflow += secondary
    }

    return primary to overflow
}

internal data class MultiSelectQueueCapabilities(
    val playEnabled: Boolean,
    val playNextEnabled: Boolean,
    val enqueueEnabled: Boolean,
)

internal fun resolveMultiSelectQueueCapabilities(
    selectedSongs: List<Song>,
    inRoom: Boolean,
    roomAttached: Boolean,
    roomSupportsNext: Boolean,
): MultiSelectQueueCapabilities {
    if (selectedSongs.isEmpty()) {
        return MultiSelectQueueCapabilities(
            playEnabled = false,
            playNextEnabled = false,
            enqueueEnabled = false,
        )
    }
    if (!inRoom) {
        return MultiSelectQueueCapabilities(
            playEnabled = true,
            playNextEnabled = true,
            enqueueEnabled = true,
        )
    }
    val allRoomEligible = selectedSongs.all { it.supportsRoomQueue() }
    return MultiSelectQueueCapabilities(
        playEnabled = false,
        playNextEnabled = roomAttached && roomSupportsNext && allRoomEligible,
        enqueueEnabled = roomAttached && allRoomEligible,
    )
}
