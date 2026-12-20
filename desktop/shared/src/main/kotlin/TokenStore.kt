package io.github.currencortex.music.core.security
interface TokenStore {
    fun read(): String?
    fun write(token: String)
    fun clear()
}
