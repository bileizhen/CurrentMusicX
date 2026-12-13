package io.github.currencortex.music.core.links

data class WebLinkRequest(
    val id: String,
    val url: String,
    val songsOnly: Boolean = false,
    val clipboardTimestamp: Long? = null,
)
