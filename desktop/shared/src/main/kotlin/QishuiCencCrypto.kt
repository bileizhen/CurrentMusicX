// SPDX-License-Identifier: GPL-3.0-only
package io.github.currencortex.music.data.qishui

import java.util.Base64

/**
 * Decodes Qishui `spade_a` AES-128 content keys and holds short-lived URL-to-key bindings
 * in memory for streaming CENC decryption and download remuxing.
 */
object QishuiCencCrypto {
    fun decodeSpadeKey(spadeA: String): ByteArray? {
        if (spadeA.isBlank()) return null
        val data = runCatching { Base64.getDecoder().decode(spadeA.trim()) }.getOrNull() ?: return null
        if (data.size < 4) return null
        val padLen = ((data[0].toInt() and 0xFF) xor
            (data[1].toInt() and 0xFF) xor
            (data[2].toInt() and 0xFF)) - 48
        if (padLen < 0 || data.size <= padLen + 2) return null
        val raw = data.copyOfRange(1, data.size - padLen)
        val buff = ByteArray(raw.size + 2)
        buff[0] = 0xfa.toByte()
        buff[1] = 0x55.toByte()
        System.arraycopy(raw, 0, buff, 2, raw.size)
        val out = ByteArray(raw.size)
        for (i in raw.indices) {
            var v = ((raw[i].toInt() and 0xFF) xor (buff[i].toInt() and 0xFF)) -
                Integer.bitCount(i) - 0x15
            while (v < 0) v += 0xFF
            out[i] = (v and 0xFF).toByte()
        }
        if (out.size < 34) return null
        val skip = Character.digit(out[0].toInt() and 0xFF, 36)
        if (skip < 0 || skip >= out.size - 1) return null
        val hexLen = out.size - 1 - skip
        if (hexLen != 32) return null
        val hex = String(out, 1, hexLen, Charsets.US_ASCII)
        val key = ByteArray(16)
        for (i in 0 until 16) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            key[i] = ((hi shl 4) or lo).toByte()
        }
        return key
    }
}

class QishuiCencKeyRegistry(private val maxEntries: Int = 128) {
    private val lock = Any()
    private val keys = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
            size > maxEntries
    }

    fun register(url: String, key: ByteArray) {
        if (url.isBlank() || key.size != 16) return
        synchronized(lock) {
            keys[url] = key.copyOf()
        }
    }

    fun keyFor(url: String): ByteArray? = synchronized(lock) {
        keys[url]?.copyOf()
    }

    fun clear() {
        synchronized(lock) {
            keys.clear()
        }
    }
}
