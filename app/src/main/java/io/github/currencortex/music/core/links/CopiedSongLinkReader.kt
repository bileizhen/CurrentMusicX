package io.github.currencortex.music.core.links

internal class CopiedSongLinkReader {
    private var lastInspectedClip: Long? = null

    fun retry(timestamp: Long) {
        if (lastInspectedClip == timestamp) lastInspectedClip = null
    }

    fun read(
        timestamp: Long,
        lastOpenedClip: Long,
        inspectable: Boolean,
        readText: () -> CharSequence?,
    ): String? {
        if (timestamp == lastInspectedClip || timestamp == lastOpenedClip) return null
        if (!inspectable) {
            lastInspectedClip = timestamp
            return null
        }
        val text = readText() ?: return null
        lastInspectedClip = timestamp
        return MusicWebLink.findCopiedSong(text)
    }
}
