import io.github.currencortex.music.data.song.EmbyTrackRef
import io.github.currencortex.music.data.song.KugouTrackRef
import io.github.currencortex.music.data.song.MusicSource
import java.nio.file.Files

/** The playing list must survive a restart as a whole, not just the song that was playing. */
internal fun queueStoreCheck() {
    val dir = Files.createTempDirectory("queue-check").toFile()
    try {
        val file = dir.resolve("queue.json")
        val album = (1L..5L).map { CloudSong(it, "Track $it", cover = "https://example.com/$it.jpg?param=300y300") }
        val kugou = CloudSong(3, "酷狗 3", musicSource = MusicSource.KUGOU, kugou = KugouTrackRef(hash = "abc"))
        val local = CloudSong(3, "Local", cover = "/music/what?.mp3", musicSource = MusicSource.LOCAL)
        val private = CloudSong(9, "Private", musicSource = MusicSource.EMBY, emby = EmbyTrackRef("9", "server"))

        // Nothing saved yet, then a full round trip in the same order.
        check(QueueStore(file).load().isEmpty())
        QueueStore(file).save(album + kugou + private + local)
        val restored = QueueStore(file).load()
        check(restored.map { it.name } == listOf("Track 1", "Track 2", "Track 3", "Track 4", "Track 5", "酷狗 3", "Local"))
        check(restored[0].cover == "https://example.com/1.jpg" && restored[5].kugou?.hash == "abc")

        // The same numeric ID on another platform is another song; a local ID changes between starts.
        check(restored.positionOf(album[2]) == 2 && restored.positionOf(kugou) == 5)
        check(restored.positionOf(local.copy(id = 40)) == 6)
        check(restored.positionOf(CloudSong(77, "Elsewhere")) == -1)

        // The 15-second checkpoint must not rewrite an unchanged list.
        val store = QueueStore(file)
        val loaded = store.load()
        check(file.delete())
        store.save(loaded)
        check(!file.exists())
        store.save(loaded.drop(1))
        check(QueueStore(file).load().size == 6)

        // Clearing the list clears the file, and a damaged file is ignored.
        store.save(emptyList())
        check(!file.exists())
        file.writeText("[{")
        check(QueueStore(file).load().isEmpty())
        check(dir.list()!!.toList() == listOf("queue.json"))
    } finally {
        dir.deleteRecursively()
    }
    println("PASS QueueStoreCheck")
}
