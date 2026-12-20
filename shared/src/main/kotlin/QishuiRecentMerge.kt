package io.github.currencortex.music.data.qishui

import io.github.currencortex.music.data.song.Song

/** Local playback wins for ordering while remote entries fill in history from other devices. */
internal fun mergeQishuiRecent(local: List<Song>, remote: List<Song>): List<Song> =
    (local + remote).distinctBy(Song::id)
