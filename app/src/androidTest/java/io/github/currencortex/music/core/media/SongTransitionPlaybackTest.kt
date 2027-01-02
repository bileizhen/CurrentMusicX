package io.github.currencortex.music.core.media

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import io.github.currencortex.music.core.network.RequestSession
import io.github.currencortex.music.data.settings.MusicTransitionMode
import io.github.currencortex.music.data.song.MusicSource
import io.github.currencortex.music.data.song.Song
import kotlinx.coroutines.*
import java.net.ServerSocket
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

@androidx.annotation.OptIn(UnstableApi::class)
class SongTransitionPlaybackTest {
    // Synthetic PCM fixtures exercise the decoders without any provider credentials or music.
    private fun wav(rate: Int): ByteArray {
        val size = rate * 2 * 9
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(size)
            repeat(size / 2) { putShort((it % 31 - 15).toShort()) }
        }.array()
    }

    @Test fun localAndDelayedHttpOverlapInBothDirections() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("transition", ".wav", context.cacheDir)
        try {
            file.writeBytes(wav(44100))
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                val pcm = wav(48000)
                val requests = AtomicInteger()
                val responder = launch(Dispatchers.IO) {
                    while (isActive && !server.isClosed) {
                        val socket = try { server.accept() } catch (_: java.io.IOException) { break }
                        socket.use {
                            it.soTimeout = 2000
                            val reader = it.getInputStream().bufferedReader()
                            while (!reader.readLine().isNullOrEmpty()) Unit
                            requests.incrementAndGet()
                            delay(350)
                            val headers = "HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\n" +
                                "Content-Length: ${pcm.size}\r\nConnection: close\r\n\r\n"
                            it.getOutputStream().apply { write(headers.toByteArray()); write(pcm); flush() }
                        }
                    }
                }
                val url = Uri.parse("http://127.0.0.1:${server.localPort}/next.wav")
                withContext(Dispatchers.Main) {
                    val local = Song(7, "file", musicSource = MusicSource.LOCAL, localUri = Uri.fromFile(file).toString())
                    val remote = Song(7, "http", musicSource = MusicSource.NAVIDROME)
                    val queue = PlaybackQueue().apply { replace(listOf(local, remote), 0) }
                    fun item(song: Song) = MediaItem.Builder().setMediaId(song.id.toString())
                        .setUri(if (song == local) Uri.parse(local.localUri) else url).build()
                    fun deck() = ExoPlayer.Builder(context).build()
                    var incoming: ExoPlayer? = null
                    val promoted = mutableListOf<Song>()
                    val overlaps = mutableSetOf<Song>()
                    val engine = PlaybackTransitions(deck(), TrackEnergyProbe(), this,
                        createPlayer = { deck().also { incoming = it } },
                        offer = {
                            val next = requireNotNull(queue.previewNext())
                            TransitionOffer(queue.state.value.current!!, next, AudioRequest(next.id,
                                AudioQuality.AUTO, 0, RequestSession("http://localhost/", null), next.musicSource.name, next))
                        }, resolve = { item(it.next) }, promote = { song, _, player ->
                            assertTrue(player.isPlaying)
                            assertTrue(queue.next(automatic = true))
                            assertEquals(song, queue.state.value.current)
                            promoted += song
                        })
                    try {
                        engine.player.apply { setMediaItem(item(local)); prepare(); play() }
                        withTimeout(25000) {
                            while (promoted.size < 2 || engine.active) {
                                engine.tick(MusicTransitionMode.SMART, 5)
                                val next = incoming
                                if (next != null && next !== engine.player && next.isPlaying && next.volume > 0f &&
                                    engine.player.isPlaying && engine.player.volume > 0f) overlaps += queue.previewNext()!!
                                assertNotEquals(Player.STATE_ENDED, engine.player.playbackState)
                                delay(engine.pollDelayMs())
                            }
                        }
                        assertEquals(listOf(remote, local), promoted)
                        assertEquals(promoted.toSet(), overlaps)
                        assertEquals(1f, engine.player.volume, .001f)
                        assertTrue(requests.get() > 0)
                    } finally {
                        engine.close()
                        engine.player.release()
                        responder.cancel()
                    }
                }
            }
        } finally { file.delete() }
    }
}
