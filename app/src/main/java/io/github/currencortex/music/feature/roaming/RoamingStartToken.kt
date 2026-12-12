package io.github.currencortex.music.feature.roaming

/**
 * Guards a recommendation fetch before it reaches the player.
 *
 * Starting a station fetches songs first; by the time the result arrives another entry may have
 * taken over. Each start carries a token and only the latest token may apply its songs.
 */
internal class RoamingStartToken {
    private var current = 0L

    fun begin(): Long = ++current

    fun invalidate() { ++current }

    fun isCurrent(token: Long): Boolean = token == current
}
