package io.github.currencortex.music.data.kugou

import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouBatchFileIdTest {
    private fun kgSong(id: Long, hash: String, fileId: Int = 0) = Song(
        id = id,
        name = "Song $id",
        musicSource = MusicSource.KUGOU,
        kugou = KugouTrackRef(hash = hash, fileId = fileId),
    )

    @Test
    fun resolveKugouFileIdsResolvesByIdAndHashAndDistinguishesDuplicates() {
        val playlistSongs = listOf(
            kgSong(1L, "AAAA", fileId = 101),
            kgSong(1L, "AAAA", fileId = 102),
            kgSong(2L, "BBBB", fileId = 201),
            kgSong(3L, "CCCC", fileId = 0), // invalid fileId ignored
        )

        // First copy of song 1 already had fileId 101 directly; second copy lacks fileId and must claim 102.
        val targets = listOf(
            kgSong(1L, "aaaa", fileId = 0),
            kgSong(99L, "bbbb", fileId = 0), // matches by case-insensitive hash
            kgSong(3L, "cccc", fileId = 0), // fileId=0 cannot be claimed
        )

        val resolved = resolveKugouFileIds(playlistSongs, targets, alreadyClaimed = setOf(101))
        assertEquals(listOf(102, 201), resolved)
    }
}
