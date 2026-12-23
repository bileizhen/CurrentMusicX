package io.github.currencortex.music.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class PosterArtworkTest {
    @Test fun posterExpandsKnownThumbnails() {
        val covers = mapOf(
            "http://p1.music.126.net/a.jpg?param=160y160" to "https://p1.music.126.net/a.jpg?param=1620y1620",
            "https://imge.kugou.com/soft/collection/480/a.jpg" to "https://imge.kugou.com/soft/collection/0/a.jpg",
            "https://y.gtimg.cn/music/photo_new/T002R500x500M000abc.jpg" to
                "https://y.gtimg.cn/music/photo_new/T002R000x000M000abc.jpg",
            "https://p3-luna.douyinpic.com/img/a~tplv-b829550vbb-resize:720:720.webp" to
                "https://p3-luna.douyinpic.com/img/a~tplv-b829550vbb-image.image",
            "https://i0.hdslb.com/bfs/archive/a.jpg@480w.webp" to "https://i0.hdslb.com/bfs/archive/a.jpg",
        )
        for ((thumbnail, original) in covers) assertEquals(original, posterArtworkUrl(thumbnail, 1620))
    }

    @Test fun signedAndUnrecognizedCoversStayIntact() {
        for (url in listOf("content://media/480/a", "https://example.com/soft/collection/480/a.jpg",
            "https://imge.kugou.com/soft/collection/480/a.jpg?sign=abc",
            "https://p1.music.126.net/a.jpg?token=abc&param=160y160",
            "https://i0.hdslb.com/bfs/archive/a.jpg@480w.webp?expires=123")) {
            assertEquals(url, posterArtworkUrl(url, 1620))
        }
    }
}
