package io.github.currencortex.music.data.settings

import kotlinx.serialization.Serializable

enum class LaunchEffect(val label: String) { STILL("原景"), PUSH("推进"), PULL("拉远"), FADE("渐显") }

@Serializable
data class LaunchMedia(
    val name: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val duration: Long = 0,
    val start: Long = 0,
    val length: Long = 3000,
    val zoom: Float = 1f,
    val x: Float = .5f,
    val y: Float = .5f,
    val shade: Float = .35f,
    val effect: LaunchEffect = LaunchEffect.STILL,
    val standalone: Boolean = false,
) {
    val video get() = duration > 0
    val maxLength get() = if (video) minOf(10000L, duration - start) else 10000L

    fun normalized(): LaunchMedia {
        if (!validName.matches(name) || width !in 1..32768 || height !in 1..32768 ||
            duration !in 0..Int.MAX_VALUE.toLong() || duration in 1..499) return LaunchMedia()
        val offset = if (video) start.coerceIn(0, duration - 500) else 0L
        fun Float.safe(default: Float) = if (isFinite()) this else default
        return copy(start = offset, length = length.coerceIn(500, if (video) minOf(10000, duration - offset) else 10000),
            zoom = zoom.safe(1f).coerceIn(1f, 4f), x = x.safe(.5f).coerceIn(0f, 1f),
            y = y.safe(.5f).coerceIn(0f, 1f), shade = shade.safe(.35f).coerceIn(0f, .9f))
    }

    companion object { private val validName = Regex("[a-f0-9-]{36}\\.media") }
}
